package com.interview.transaction.service;

/** A request that passed bean validation but is still malformed, such as an unknown currency (400). */
public class InvalidRequestException extends RuntimeException {

  public InvalidRequestException(String message) {
    super(message);
  }
}
