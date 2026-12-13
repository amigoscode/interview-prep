package com.amigoscode.sqsdlq.sqs;

/** The two kinds of SQS queue. */
public enum QueueType {
    /** Nearly unlimited throughput. At-least-once delivery, best-effort ordering: no order is promised. */
    STANDARD,
    /** First in, first out within a message group, with deduplication on the send side. Limited throughput. */
    FIFO
}
