package com.amigoscode.sqsdlq.worker;

import com.amigoscode.sqsdlq.account.AccountEventHandler;
import com.amigoscode.sqsdlq.account.Delivery;
import com.amigoscode.sqsdlq.account.EventJson;
import com.amigoscode.sqsdlq.sqs.EventQueue;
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
 * receive, handle, delete. A message whose handling throws is not deleted: SQS hands it out again
 * when its visibility timeout runs out.
 */
public final class EventWorker {

    private static final Logger log = LoggerFactory.getLogger(EventWorker.class);

    private final String name;
    private final SqsClient sqs;
    private final EventQueue queue;
    private final AccountEventHandler handler;
    private final WorkerSettings settings;
    private final WorkerStats stats = new WorkerStats();

    public EventWorker(String name, SqsClient sqs, EventQueue queue, AccountEventHandler handler, WorkerSettings settings) {
        this.name = name;
        this.sqs = sqs;
        this.queue = queue;
        this.handler = handler;
        this.settings = settings;
    }

    /** Receives up to maxMessages messages, handles them in order, deletes the ones that succeeded. */
    public int pollOnce() {
        List<Message> messages = sqs.receiveMessage(b -> b
                .queueUrl(queue.url())
                .maxNumberOfMessages(settings.maxMessages())
                .waitTimeSeconds(settings.waitTimeSeconds())
                .messageSystemAttributeNames(MessageSystemAttributeName.APPROXIMATE_RECEIVE_COUNT)).messages();
        stats.received(messages.size());
        List<Message> succeeded = new ArrayList<>();
        for (Message message : messages) {
            if (handle(message)) {
                succeeded.add(message);
            }
        }
        deleteAll(succeeded);
        return messages.size();
    }

    /** Returns true if the message was handled (applied, declined or skipped), false if it threw. */
    private boolean handle(Message message) {
        Delivery delivery = new Delivery(message.messageId(), message.body(), name, receiveCount(message));
        try {
            handler.handle(delivery);
            return true;
        } catch (RuntimeException e) {
            stats.failures.incrementAndGet();
            log.info("{} FAILED {} (receive count {}): {}", name, EventJson.label(message.body()),
                    delivery.receiveCount(), e.getClass().getSimpleName());
            return false;
        }
    }

    /** Deletes the messages that were handled, up to 10 in one DeleteMessageBatch call. */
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
        stats.deleted.addAndGet(response.successful().size());
        // A batch call can half succeed: HTTP 200, with the entries that failed listed in failed().
        for (BatchResultErrorEntry failure : response.failed()) {
            Message message = messages.get(Integer.parseInt(failure.id()));
            log.info("{} could not delete {}: {}", name, EventJson.label(message.body()), failure.code());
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
