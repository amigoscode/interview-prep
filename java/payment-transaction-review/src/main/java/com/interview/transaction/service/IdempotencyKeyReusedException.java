package com.interview.transaction.service;

/** The same idempotency key (or create reference) was sent before with a different request (409). */
public class IdempotencyKeyReusedException extends RuntimeException {

  public IdempotencyKeyReusedException(String message) {
    super(message);
  }
}
