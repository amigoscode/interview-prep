package com.interview.transaction.messaging;

public enum EventType {
  TRANSACTION_AUTHORIZED,
  TRANSACTION_CAPTURED,
  REFUND_CREATED,
  TRANSACTION_VOIDED
}
