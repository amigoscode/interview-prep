package com.amigoscode.sqsvisibility.worker;

import com.amigoscode.sqsvisibility.job.InvoiceEmailJob;
import com.amigoscode.sqsvisibility.job.JobDelivery;
import com.amigoscode.sqsvisibility.job.Outcome;
import com.amigoscode.sqsvisibility.job.WorkerCrashedException;
import com.amigoscode.sqsvisibility.sqs.JobQueue;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry;
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchRequestEntry;
import software.amazon.awssdk.services.sqs.model.DeleteMessageBatchResponse;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.MessageSystemAttributeName;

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

    /** Receives up to maxMessages messages, runs their jobs, deletes the ones that succeeded. */
    public int pollOnce() {
        List<Message> messages = sqs.receiveMessage(b -> b
                .queueUrl(queue.url())
                .maxNumberOfMessages(settings.maxMessages())
                .waitTimeSeconds(settings.waitTimeSeconds())
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)).messages();
        stats.received(messages.size());
        if (messages.isEmpty()) {
            return 0;
        }

        List<Message> succeeded = new ArrayList<>();
        try (VisibilityHeartbeat heartbeat =
                     VisibilityHeartbeat.start(sqs, queue.url(), queue.visibilityTimeoutSeconds(), messages)) {
            for (Message message : messages) {
                if (process(message)) {
                    succeeded.add(message);
                } else {
                    heartbeat.stop(message);
                }
            }
        }
        deleteAll(succeeded);
        return messages.size();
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

    /** Deletes the messages whose jobs succeeded, up to 10 in one DeleteMessageBatch call. */
    private void deleteAll(List<Message> messages) {
        if (messages.isEmpty()) {
            return;
        }
        List<DeleteMessageBatchRequestEntry> entries = new ArrayList<>();
        for (int i = 0; i < messages.size(); i++) {
            entries.add(DeleteMessageBatchRequestEntry.builder()
                    .id(String.valueOf(i))
                    .receiptHandle(messages.get(i).receiptHandle())
                    .build());
        }
        DeleteMessageBatchResponse response = sqs.deleteMessageBatch(b -> b.queueUrl(queue.url()).entries(entries));
        // A batch call can half succeed: HTTP 200, with the entries that failed listed in failed().
        stats.deleted.addAndGet(response.successful().size());
        log.debug("{} deleted {} message(s) in one DeleteMessageBatch call", name, response.successful().size());
        for (BatchResultErrorEntry failure : response.failed()) {
            stats.deleteFailures.incrementAndGet();
            Message message = messages.get(Integer.parseInt(failure.id()));
            log.info("{} could not delete {}: {}", name, message.body(), failure.code());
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
