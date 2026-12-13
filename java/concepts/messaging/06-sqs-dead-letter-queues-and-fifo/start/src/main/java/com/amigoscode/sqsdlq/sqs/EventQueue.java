package com.amigoscode.sqsdlq.sqs;

/**
 * The queue the account events go to, and its dead-letter queue. Every SQS call names a queue by its
 * URL; a redrive policy and a message move task name it by its ARN.
 *
 * @param name                     for example account-events, or account-events.fifo
 * @param url                      the queue URL
 * @param arn                      the queue ARN, for example arn:aws:sqs:elasticmq:000000000000:account-events
 * @param deadLetterName           the dead-letter queue's name, for example account-events-dlq
 * @param deadLetterUrl            the dead-letter queue's URL
 * @param deadLetterArn            the dead-letter queue's ARN
 * @param type                     STANDARD or FIFO
 * @param visibilityTimeoutSeconds how long a received message stays hidden from everyone else
 */
public record EventQueue(String name, String url, String arn,
                         String deadLetterName, String deadLetterUrl, String deadLetterArn,
                         QueueType type, int visibilityTimeoutSeconds) {

    public boolean fifo() {
        return type == QueueType.FIFO;
    }

    /** The dead-letter queue seen as a queue of its own, for sending to it or peeking into it. */
    public EventQueue deadLetterQueue() {
        return new EventQueue(deadLetterName, deadLetterUrl, deadLetterArn, null, null, null, type, visibilityTimeoutSeconds);
    }
}
