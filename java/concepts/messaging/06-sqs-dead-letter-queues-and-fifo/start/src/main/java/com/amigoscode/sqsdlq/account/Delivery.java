package com.amigoscode.sqsdlq.account;

/**
 * One delivery of a message to a worker: what the worker got from one ReceiveMessage.
 *
 * @param messageId    the SQS message id. The same on every receive of the message
 * @param body         the message body, normally an account event as JSON
 * @param worker       the worker that received it, for example worker-2
 * @param receiveCount ApproximateReceiveCount: 1 the first time, 2 when it came back once, ...
 */
public record Delivery(String messageId, String body, String worker, int receiveCount) {
}
