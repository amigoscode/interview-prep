package com.amigoscode.sqsdlq.sqs;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.services.sqs.SqsClient;
import software.amazon.awssdk.services.sqs.model.QueueAttributeName;

/** Creates the account events queue and its dead-letter queue, and reads their attributes. */
@Component
public class Queues {

    /** How many times SQS hands out a message before it moves it to the dead-letter queue. */
    public static final int MAX_RECEIVE_COUNT = 3;

    /** ./demo makes new queues with this prefix on every run, for example account-events-20261211-091500. */
    public static final String DEMO_QUEUE_PREFIX = "account-events-";

    private static final String FIFO_SUFFIX = ".fifo";
    private static final DateTimeFormatter RUN_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private final SqsClient sqs;

    public Queues(SqsClient sqs) {
        this.sqs = sqs;
    }

    /**
     * Creates the queue {@code name} and its dead-letter queue {@code name-dlq}. Messages that have
     * been received MAX_RECEIVE_COUNT times without being deleted are moved to the dead-letter queue.
     * A FIFO queue's name must end in .fifo, and its dead-letter queue must be a FIFO queue too.
     */
    public EventQueue create(String name, QueueType type, int visibilityTimeoutSeconds) {
        boolean fifo = type == QueueType.FIFO;
        String suffix = fifo ? FIFO_SUFFIX : "";

        // The dead-letter queue first: the source queue's redrive policy names it by its ARN.
        Map<QueueAttributeName, String> deadLetterAttributes = new HashMap<>();
        deadLetterAttributes.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(visibilityTimeoutSeconds));
        if (fifo) {
            deadLetterAttributes.put(QueueAttributeName.FIFO_QUEUE, "true");
        }
        String deadLetterName = name + "-dlq" + suffix;
        String deadLetterUrl = createQueue(deadLetterName, deadLetterAttributes);
        String deadLetterArn = arn(deadLetterUrl);

        Map<QueueAttributeName, String> attributes = new HashMap<>();
        attributes.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(visibilityTimeoutSeconds));
        // The redrive policy: after MAX_RECEIVE_COUNT receives, the next receive moves the message
        // to the dead-letter queue instead of handing it out again.
        attributes.put(QueueAttributeName.REDRIVE_POLICY,
                "{\"deadLetterTargetArn\":\"" + deadLetterArn + "\",\"maxReceiveCount\":\"" + MAX_RECEIVE_COUNT + "\"}");
        if (fifo) {
            attributes.put(QueueAttributeName.FIFO_QUEUE, "true");
        }
        String url = createQueue(name + suffix, attributes);
        return new EventQueue(name + suffix, url, arn(url), deadLetterName, deadLetterUrl, deadLetterArn,
                type, visibilityTimeoutSeconds);
    }

    /**
     * Deletes the queues of earlier demo runs and creates new ones. New queues every run, because a
     * worker that was stopped in the middle of a long poll leaves that receive waiting on the server
     * for up to 20 seconds, and it would take the next run's first messages.
     */
    public EventQueue newDemoQueue(QueueType type, int visibilityTimeoutSeconds) {
        for (String url : sqs.listQueues(b -> b.queueNamePrefix(DEMO_QUEUE_PREFIX)).queueUrls()) {
            sqs.deleteQueue(b -> b.queueUrl(url));
        }
        return create(DEMO_QUEUE_PREFIX + LocalDateTime.now().format(RUN_STAMP), type, visibilityTimeoutSeconds);
    }

    public QueueStats stats(String url) {
        Map<QueueAttributeName, String> a = sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE,
                QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED)).attributes();
        return new QueueStats(
                number(a, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES),
                number(a, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_NOT_VISIBLE),
                number(a, QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES_DELAYED));
    }

    /** Every attribute SQS reports for the queue, as SQS names them. */
    public Map<String, String> attributes(String url) {
        return sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.ALL)).attributesAsStrings();
    }

    public static String nameOf(String url) {
        return url.substring(url.lastIndexOf('/') + 1);
    }

    private String createQueue(String name, Map<QueueAttributeName, String> attributes) {
        return sqs.createQueue(b -> b.queueName(name).attributes(attributes)).queueUrl();
    }

    private String arn(String url) {
        return sqs.getQueueAttributes(b -> b.queueUrl(url).attributeNames(QueueAttributeName.QUEUE_ARN))
                .attributes().get(QueueAttributeName.QUEUE_ARN);
    }

    private static int number(Map<QueueAttributeName, String> attributes, QueueAttributeName name) {
        String value = attributes.get(name);
        return value == null ? 0 : Integer.parseInt(value);
    }
}
