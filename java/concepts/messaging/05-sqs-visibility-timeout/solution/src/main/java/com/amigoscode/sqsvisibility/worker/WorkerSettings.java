package com.amigoscode.sqsvisibility.worker;

/**
 * How a worker asks SQS for messages.
 *
 * @param maxMessages     MaxNumberOfMessages: up to how many messages one ReceiveMessage may return (1 to 10)
 * @param waitTimeSeconds WaitTimeSeconds: how long an empty queue may keep the receive waiting
 *                        for a message (0 = short polling, 1 to 20 = long polling)
 */
public record WorkerSettings(int maxMessages, int waitTimeSeconds) {

    /** What every worker uses unless told otherwise. */
    public static WorkerSettings defaults() {
        return new WorkerSettings(10, 20);
    }

    public WorkerSettings withWaitTimeSeconds(int seconds) {
        return new WorkerSettings(maxMessages, seconds);
    }

    public WorkerSettings withMaxMessages(int max) {
        return new WorkerSettings(max, waitTimeSeconds);
    }
}
