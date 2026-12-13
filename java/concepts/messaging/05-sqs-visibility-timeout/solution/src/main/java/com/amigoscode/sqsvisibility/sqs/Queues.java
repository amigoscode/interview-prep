package com.amigoscode.sqsvisibility.sqs;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Comparator;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** Creates queues, sends jobs and reads queue attributes. The producer side, and the admin side. */
@Component
public class Queues {

    /** ./demo makes a new queue with this prefix on every run, for example invoice-emails-20261211-091500. */
    public static final String DEMO_QUEUE_PREFIX = "invoice-emails-";

    private static final DateTimeFormatter RUN_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final SqsClient sqs;

    public Queues(SqsClient sqs) {
        this.sqs = sqs;
    }

    /** Creates a queue with this visibility timeout. */
    public JobQueue create(String name, int visibilityTimeoutSeconds) {
        String url = sqs.createQueue(b -> b.queueName(name).attributes(Map.of(
                QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(visibilityTimeoutSeconds)))).queueUrl();
        return new JobQueue(name, url, visibilityTimeoutSeconds);
    }

    /**
     * Deletes the queues of earlier demo runs and creates a new one. A new queue every run, because
     * a worker that was stopped in the middle of a long poll leaves that receive waiting on the
     * server for up to 20 seconds, and it would take the next run's first messages.
     */
    public JobQueue newDemoQueue(int visibilityTimeoutSeconds) {
        for (String url : sqs.listQueues(b -> b.queueNamePrefix(DEMO_QUEUE_PREFIX)).queueUrls()) {
            sqs.deleteQueue(b -> b.queueUrl(url));
        }
        return create(DEMO_QUEUE_PREFIX + LocalDateTime.now().format(RUN_STAMP), visibilityTimeoutSeconds);
    }

    /** The queue of the latest demo run, or null if ./demo has not run yet. */
    public JobQueue latestDemoQueue() {
        return sqs.listQueues(b -> b.queueNamePrefix(DEMO_QUEUE_PREFIX)).queueUrls().stream()
                .max(Comparator.naturalOrder())
                .map(url -> new JobQueue(url.substring(url.lastIndexOf('/') + 1), url, stats(url).visibilityTimeout()))
                .orElse(null);
    }

    /** Puts one job on the queue. The message body is the job id, for example INV-0007. */
    public void send(JobQueue queue, String jobId) {
        sqs.sendMessage(b -> b.queueUrl(queue.url()).messageBody(jobId));
    }

    public QueueStats stats(JobQueue queue) {
        return stats(queue.url());
    }

    private QueueStats stats(String url) {
        Map<QueueAttributeName, String> a = sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED,
                QueueAttributeName.VISIBILITY_TIMEOUT,
                QueueAttributeName.RECEIVE_MESSAGE_WAIT_TIME_SECONDS)).attributes();
        return new QueueStats(
                number(a, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES),
                number(a, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE),
                number(a, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED),
                number(a, QueueAttributeName.VISIBILITY_TIMEOUT),
                number(a, QueueAttributeName.RECEIVE_MESSAGE_WAIT_TIME_SECONDS));
    }

    private static int number(Map<QueueAttributeName, String> attributes, QueueAttributeName name) {
        String value = attributes.get(name);
        return value == null ? 0 : Integer.parseInt(value);
    }
}
