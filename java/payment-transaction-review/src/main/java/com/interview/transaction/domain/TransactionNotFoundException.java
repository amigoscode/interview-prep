package com.interview.transaction.domain;

/** No transaction with this id belongs to the caller. Deliberately the same answer for "not theirs". */
public class TransactionNotFoundException extends RuntimeException {

  public TransactionNotFoundException(long id) {
    super("Transaction " + id + " not found");
  }
}
