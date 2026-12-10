package com.interview.transaction.domain;

/** The transaction is in a state that does not allow this operation (409). */
public class InvalidTransactionStateException extends RuntimeException {

  public InvalidTransactionStateException(String message) {
    super(message);
  }
}
