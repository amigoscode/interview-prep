package com.amigoscode.sqsvisibility.sqs;

/**
 * One SQS queue of invoice e-mail jobs.
 *
 * @param name                     the queue name, for example invoice-emails
 * @param url                      the queue URL: every SQS call names its queue by URL
 * @param visibilityTimeoutSeconds how long a received message stays hidden from everyone else
 */
public record JobQueue(String name, String url, int visibilityTimeoutSeconds) {
}
