package com.interview.transaction.messaging;

/** A settlement message that can never succeed, however often it is retried. Goes to the dead letter topic. */
public class SettlementRejectedException extends RuntimeException {

  public SettlementRejectedException(String message, Throwable cause) {
    super(message, cause);
  }
}
