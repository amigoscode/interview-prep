package com.amigoscode.sqsvisibility.sqs;

/**
 * What SQS reports about a queue (GetQueueAttributes). On real SQS these numbers are approximate
 * and can lag by a minute; ElasticMQ, a single process, reports them exactly.
 *
 * @param visible           ApproximateNumberOfMessages: waiting to be received
 * @param notVisible        ApproximateNumberOfMessagesNotVisible: received, not deleted yet ("in flight")
 * @param delayed           ApproximateNumberOfMessagesDelayed: sent with a delay that has not passed yet
 * @param visibilityTimeout VisibilityTimeout, in seconds
 * @param waitTimeSeconds   ReceiveMessageWaitTimeSeconds: the queue's default long polling wait
 */
public record QueueStats(int visible, int notVisible, int delayed, int visibilityTimeout, int waitTimeSeconds) {

    /** Nothing waiting, nothing in flight, nothing delayed: every message has been deleted. */
    public boolean isEmpty() {
        return visible == 0 && notVisible == 0 && delayed == 0;
    }
}
