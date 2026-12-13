package com.amigoscode.sqsdlq.account;

/** How one attempt at a message ended. Stored in event_attempt.outcome. */
public enum Outcome {
    /** The balance changed. */
    APPLIED,
    /** A withdrawal larger than the balance: refused. A business answer, not a failure: the message is deleted. */
    DECLINED,
    /** The event had already been handled by an earlier delivery, so nothing changed. */
    SKIPPED_DUPLICATE,
    /** Something threw. The message is not deleted, so SQS hands it out again after the visibility timeout. */
    FAILED
}
