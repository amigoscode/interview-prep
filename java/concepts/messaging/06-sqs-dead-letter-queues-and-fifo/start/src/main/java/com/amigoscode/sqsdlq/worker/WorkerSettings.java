package com.amigoscode.sqsdlq.worker;

import com.amigoscode.sqsdlq.sqs.EventQueue;

/**
 * How a worker asks SQS for messages.
 *
 * @param maxMessages     MaxNumberOfMessages: up to how many messages one ReceiveMessage may return (1 to 10)
 * @param waitTimeSeconds WaitTimeSeconds: how long an empty queue may keep the receive waiting (0 to 20)
 */
public record WorkerSettings(int maxMessages, int waitTimeSeconds) {

    /** What a worker uses for this queue: long polling, and up to 10 messages per receive. */
    public static WorkerSettings forQueue(EventQueue queue) {
        return new WorkerSettings(10, 20);
    }

    public WorkerSettings withWaitTimeSeconds(int seconds) {
        return new WorkerSettings(maxMessages, seconds);
    }

    public WorkerSettings withMaxMessages(int max) {
        return new WorkerSettings(max, waitTimeSeconds);
    }
}
