package com.interview.transaction.domain;

/**
 * Stored by name (see V3), so adding or reordering values never changes the meaning of a stored row.
 */
public enum TransactionStatus {
  AUTHORIZED,
  CAPTURED,
  PARTIALLY_REFUNDED,
  REFUNDED,
  VOIDED,
  FAILED,
  SETTLED
}
