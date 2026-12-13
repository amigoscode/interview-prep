package com.amigoscode.sqsvisibility.worker;

import com.amigoscode.sqsvisibility.job.InvoiceEmailJob;
import com.amigoscode.sqsvisibility.job.JobDelivery;
import com.amigoscode.sqsvisibility.job.Outcome;
import com.amigoscode.sqsvisibility.job.WorkerCrashedException;
import com.amigoscode.sqsvisibility.sqs.JobQueue;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;
import software.amazon.awssdk.services.sqs.model.ReceiptHandleIsInvalidException;

/**
 * One worker instance. In production each would be its own process; here each runs on its own
 * thread, and they all poll the same queue. One call to {@link #pollOnce()} is one round of
 * receive, process, delete.
 */
public final class InvoiceWorker {

    private static final Logger log = LoggerFactory.getLogger(InvoiceWorker.class);

    private final String name;
    private final SqsClient sqs;
    private final JobQueue queue;
    private final InvoiceEmailJob job;
    private final WorkerSettings settings;
    private final WorkerStats stats = new WorkerStats();

    public InvoiceWorker(String name, SqsClient sqs, JobQueue queue, InvoiceEmailJob job, WorkerSettings settings) {
        this.name = name;
        this.sqs = sqs;
        this.queue = queue;
        this.job = job;
        this.settings = settings;
    }

    /** Receives up to maxMessages messages and handles them one by one. */
    public int pollOnce() {
        List<Message> messages = sqs.receiveMessage(b -> b
                .queueUrl(queue.url())
                .maxNumberOfMessages(settings.maxMessages())
                .waitTimeSeconds(settings.waitTimeSeconds())
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)).messages();
        stats.received(messages.size());
        for (Message message : messages) {
            handle(message);
        }
        return messages.size();
    }

    private void handle(Message message) {
        // Take the job off the queue so no other worker picks it up, then do it.
        delete(message);
        process(message);
    }

    /** Runs the job. Returns true if it succeeded, false if the worker crashed half way. */
    private boolean process(Message message) {
        JobDelivery delivery = new JobDelivery(message.body(), name, receiveCount(message));
        if (delivery.receiveCount() > 1) {
            log.info("{} received {} again (receive count {})", name, delivery.jobId(), delivery.receiveCount());
        } else {
            log.debug("{} starts {}", name, delivery.jobId());
        }
        try {
            Outcome outcome = job.run(delivery);
            if (outcome == Outcome.SENT) {
                stats.sent.incrementAndGet();
            } else {
                stats.skipped.incrementAndGet();
                log.info("{} skipped {}: it was already done", name, delivery.jobId());
            }
            return true;
        } catch (WorkerCrashedException crash) {
            stats.crashes.incrementAndGet();
            log.info("{} CRASHED while working on {}", name, delivery.jobId());
            return false;
        }
    }

    /** Deletes one message with DeleteMessage. */
    private void delete(Message message) {
        try {
            sqs.deleteMessage(b -> b.queueUrl(queue.url()).receiptHandle(message.receiptHandle()));
            stats.deleted.incrementAndGet();
            log.debug("{} deleted {}", name, message.body());
        } catch (ReceiptHandleIsInvalidException e) {
            // ElasticMQ refuses a receipt handle from an earlier receive. Real SQS may accept it and not delete.
            stats.deleteFailures.incrementAndGet();
            log.info("{} could not delete {}: ReceiptHandleIsInvalid", name, message.body());
        }
    }

    private static int receiveCount(Message message) {
        String count = message.attributes().get(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT);
        return count == null ? 1 : Integer.parseInt(count);
    }

    public String name() {
        return name;
    }

    public WorkerStats stats() {
        return stats;
    }
}
