package com.amigoscode.sqsvisibility.worker;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.Message;
import software.amazon.awssdk.services.sqs.model.SqsException;

/**
 * While a worker is busy with its messages, this pushes their visibility timeout forward with
 * ChangeMessageVisibility, again and again, so SQS never hands them to another worker.
 *
 * <p>Every third of the visibility timeout it sets the timeout back to the full value, counted
 * from now. Stop extending a message when its job crashes, so it comes back for a retry. Close
 * the heartbeat when the jobs are finished, just before deleting their messages.
 */
public final class VisibilityHeartbeat implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(VisibilityHeartbeat.class);

    private final SqsClient sqs;
    private final String queueUrl;
    private final int visibilityTimeoutSeconds;
    private final Map<String, Message> beingWorkedOn = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("heartbeat").factory());

    private VisibilityHeartbeat(SqsClient sqs, String queueUrl, int visibilityTimeoutSeconds, List<Message> messages) {
        this.sqs = sqs;
        this.queueUrl = queueUrl;
        this.visibilityTimeoutSeconds = visibilityTimeoutSeconds;
        messages.forEach(message -> beingWorkedOn.put(message.messageId(), message));
    }

    public static VisibilityHeartbeat start(SqsClient sqs, String queueUrl, int visibilityTimeoutSeconds,
                                            List<Message> messages) {
        VisibilityHeartbeat heartbeat = new VisibilityHeartbeat(sqs, queueUrl, visibilityTimeoutSeconds, messages);
        long everyMillis = Math.max(200, visibilityTimeoutSeconds * 1000L / 3);
        heartbeat.timer.scheduleWithFixedDelay(heartbeat::beat, everyMillis, everyMillis, TimeUnit.MILLISECONDS);
        return heartbeat;
    }

    /** Stop extending this message: its job crashed, so let it come back after the visibility timeout. */
    public void stop(Message message) {
        beingWorkedOn.remove(message.messageId());
    }

    private void beat() {
        for (Message message : beingWorkedOn.values()) {
            try {
                sqs.changeMessageVisibility(b -> b
                        .queueUrl(queueUrl)
                        .receiptHandle(message.receiptHandle())
                        .visibilityTimeout(visibilityTimeoutSeconds));
            } catch (SqsException e) {
                // Too late: the timeout had already run out and someone else received it.
                log.info("could not extend {}: {}", message.body(), e.awsErrorDetails().errorCode());
                beingWorkedOn.remove(message.messageId());
            } catch (RuntimeException e) {
                log.info("could not extend {}: {}", message.body(), e.getMessage());
            }
        }
    }

    @Override
    public void close() {
        timer.shutdown(); // no more beats; one that is running finishes first
        try {
            timer.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
