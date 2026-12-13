package com.amigoscode.sqsvisibility.job;

/**
 * One delivery of a job to a worker: what the worker got from one ReceiveMessage.
 *
 * @param jobId        the message body, for example INV-0007
 * @param worker       the worker that received it, for example worker-2
 * @param receiveCount ApproximateReceiveCount: 1 the first time, 2 when it came back once, ...
 */
public record JobDelivery(String jobId, String worker, int receiveCount) {
}
