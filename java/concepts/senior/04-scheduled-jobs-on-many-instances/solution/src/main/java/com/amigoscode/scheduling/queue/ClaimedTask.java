package com.amigoscode.scheduling.queue;

/**
 * A reminder_task row this instance has claimed. {@code attempts} is the value it had right after this
 * claim: if anybody claims the row again, it goes up, and this copy is out of date.
 */
public record ClaimedTask(long id, long invoiceId, long customerId, int attempts) {
}
