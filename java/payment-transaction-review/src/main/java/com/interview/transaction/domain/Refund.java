package com.interview.transaction.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/**
 * One refund of a transaction. The idempotency key is unique per merchant (V3), so a retried refund
 * finds the first one instead of refunding twice.
 */
@Entity
@Table(name = "refunds")
public class Refund {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Column(nullable = false, updatable = false)
  private Long transactionId;

  @Column(nullable = false, updatable = false)
  private String merchantId;

  @Column(nullable = false, updatable = false)
  private long amount;

  @Column(updatable = false)
  private String reason;

  @Column(updatable = false)
  private String idempotencyKey;

  @Column(nullable = false, updatable = false)
  private Instant createdAt;

  protected Refund() {
    // for JPA
  }

  public static Refund of(Transaction transaction, long amount, String reason, String idempotencyKey, Instant now) {
    Refund refund = new Refund();
    refund.transactionId = transaction.getId();
    refund.merchantId = transaction.getMerchantId();
    refund.amount = amount;
    refund.reason = reason;
    refund.idempotencyKey = idempotencyKey;
    refund.createdAt = now;
    return refund;
  }

  /** True when a retry with the same key asks for the same refund. */
  public boolean sameRequestAs(long otherTransactionId, long otherAmount) {
    return transactionId == otherTransactionId && amount == otherAmount;
  }

  public Long getId() { return id; }
  public Long getTransactionId() { return transactionId; }
  public String getMerchantId() { return merchantId; }
  public long getAmount() { return amount; }
  public String getReason() { return reason; }
  public String getIdempotencyKey() { return idempotencyKey; }
  public Instant getCreatedAt() { return createdAt; }
}
