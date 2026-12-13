package com.amigoscode.sqsdlq.worker;

import com.amigoscode.sqsdlq.sqs.EventQueue;

/**
 * How a worker asks SQS for messages.
 *
 * @param maxMessages     MaxNumberOfMessages: up to how many messages one ReceiveMessage may return (1 to 10)
 * @param waitTimeSeconds WaitTimeSeconds: how long an empty queue may keep the receive waiting (0 to 20)
 */
public record WorkerSettings(int maxMessages, int waitTimeSeconds) {

    /**
     * What a worker uses for this queue. Long polling for both. On a standard queue, batches of 10.
     *
     * <p>On a FIFO queue, one message at a time. A batch can hold several messages of the same group.
     * If the first fails, handling the next one breaks the order; skipping it is no better, because it
     * was received all the same: its receive count climbs with the failing one, and it follows it into
     * the dead-letter queue. With one message per receive, the rest of the group stays in the queue,
     * unreceived, until the head of the group is deleted or dead-lettered.
     */
    public static WorkerSettings forQueue(EventQueue queue) {
        return queue.fifo() ? new WorkerSettings(1, 20) : new WorkerSettings(10, 20);
    }

    public WorkerSettings withWaitTimeSeconds(int seconds) {
        return new WorkerSettings(maxMessages, seconds);
    }

    public WorkerSettings withMaxMessages(int max) {
        return new WorkerSettings(max, waitTimeSeconds);
    }
}
