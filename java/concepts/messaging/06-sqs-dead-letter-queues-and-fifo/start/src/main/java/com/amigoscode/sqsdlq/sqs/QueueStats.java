package com.amigoscode.sqsdlq.sqs;

/**
 * How many messages SQS reports in a queue (GetQueueAttributes). On real SQS these numbers are
 * approximate and can lag by a minute; ElasticMQ, a single process, reports them exactly.
 *
 * @param visible    ApproximateNumberOfMessages: waiting to be received
 * @param notVisible ApproximateNumberOfMessagesNotVisible: received, not deleted yet ("in flight")
 * @param delayed    ApproximateNumberOfMessagesDelayed: sent with a delay that has not passed yet
 */
public record QueueStats(int visible, int notVisible, int delayed) {

    public int total() {
        return visible + notVisible + delayed;
    }

    public boolean isEmpty() {
        return total() == 0;
    }
}
