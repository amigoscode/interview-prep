package com.interview.transaction.api;

/** The body to return, and whether it is a replay of an earlier request rather than a new resource. */
public record IdempotentResult<T>(T body, boolean replayed) {
}
