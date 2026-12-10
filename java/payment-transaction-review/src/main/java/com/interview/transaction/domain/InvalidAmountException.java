package com.interview.transaction.domain;

/** The amount breaks a money rule: not positive, above what was authorised, captured or left (422). */
public class InvalidAmountException extends RuntimeException {

  public InvalidAmountException(String message) {
    super(message);
  }
}
