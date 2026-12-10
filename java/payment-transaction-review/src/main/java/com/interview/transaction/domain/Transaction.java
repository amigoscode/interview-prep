package com.interview.transaction.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;

/**
 * A card transaction. Money is in minor units of {@link #getCurrency()}. Every state change goes
 * through a method here that checks the rule, so the rules live in one place and a service cannot
 * forget one. {@link #version} makes two concurrent changes to the same row fail instead of both
 * winning.
 */
@Entity
@Table(name = "transactions")
public class Transaction {

  private static final Set<TransactionStatus> REFUNDABLE =
      EnumSet.of(TransactionStatus.CAPTURED, TransactionStatus.PARTIALLY_REFUNDED, TransactionStatus.SETTLED);
  private static final Set<TransactionStatus> SETTLEABLE =
      EnumSet.of(TransactionStatus.CAPTURED, TransactionStatus.PARTIALLY_REFUNDED, TransactionStatus.REFUNDED);

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private Long id;

  @Version
  private long version;

  @Column(nullable = false, updatable = false)
  private String merchantId;

  @Column(nullable = false, updatable = false)
  private String reference;

  @Column(nullable = false, updatable = false)
  private long amount;

  @Column(nullable = false, updatable = false)
  private long fee;

  @Column(nullable = false, updatable = false, length = 3)
  private String currency;

  private long capturedAmount;
  private long refundedAmount;
  private long settledAmount;

  @Enumerated(EnumType.STRING)
  @Column(nullable = false, length = 32)
  private TransactionStatus status;

  /** The vault's token for the card. The card number and CVV are never stored here. */
  @Column(updatable = false)
  private String cardToken;

  @Column(name = "card_last4", length = 4, updatable = false)
  private String cardLast4;

  @Column(nullable = false, updatable = false)
  private Instant createdAt;

  protected Transaction() {
    // for JPA
  }

  public static Transaction authorize(String merchantId, String reference, long amount, String currency,
      long fee, String cardToken, String cardLast4, Instant now) {
    if (amount <= 0) {
      throw new InvalidAmountException("Amount must be greater than zero");
    }
    Transaction transaction = new Transaction();
    transaction.merchantId = merchantId;
    transaction.reference = reference;
    transaction.amount = amount;
    transaction.fee = fee;
    transaction.currency = currency;
    transaction.cardToken = cardToken;
    transaction.cardLast4 = cardLast4;
    transaction.status = TransactionStatus.AUTHORIZED;
    transaction.createdAt = now;
    return transaction;
  }

  /** Captures {@code requested}, or the whole authorisation when it is null. Only once. */
  public void capture(Long requested) {
    requireStatus("captured", EnumSet.of(TransactionStatus.AUTHORIZED));
    long toCapture = requested == null ? amount : requested;
    if (toCapture <= 0) {
      throw new InvalidAmountException("Capture amount must be greater than zero");
    }
    if (toCapture > amount) {
      throw new InvalidAmountException("Capture amount " + toCapture + " exceeds the authorised amount " + amount);
    }
    capturedAmount = toCapture;
    status = TransactionStatus.CAPTURED;
  }

  /** Refunds part or all of what is left. A partial refund leaves the transaction PARTIALLY_REFUNDED. */
  public void refund(long refundAmount) {
    if (refundAmount <= 0) {
      throw new InvalidAmountException("Refund amount must be greater than zero");
    }
    requireStatus("refunded", REFUNDABLE);
    long refundable = capturedAmount - refundedAmount;
    if (refundAmount > refundable) {
      throw new InvalidAmountException("Refund " + refundAmount + " exceeds the " + refundable + " left to refund");
    }
    refundedAmount += refundAmount;
    status = refundedAmount == capturedAmount ? TransactionStatus.REFUNDED : TransactionStatus.PARTIALLY_REFUNDED;
  }

  /** Releases an authorisation. Money that was captured is refunded, never voided. */
  public void voidAuthorization() {
    requireStatus("voided", EnumSet.of(TransactionStatus.AUTHORIZED));
    status = TransactionStatus.VOIDED;
  }

  /**
   * Records the acquirer's settlement. Sets the amount instead of adding to it, so a redelivered message
   * changes nothing.
   *
   * @return false when this exact settlement was already recorded
   */
  public boolean settle(long settled) {
    if (settled <= 0) {
      throw new InvalidAmountException("Settlement amount must be greater than zero");
    }
    if (settledAmount != 0) {
      if (settledAmount == settled) {
        return false;
      }
      throw new InvalidTransactionStateException(
          "Transaction " + id + " is already settled for " + settledAmount + ", not " + settled);
    }
    requireStatus("settled", SETTLEABLE);
    if (settled > capturedAmount) {
      throw new InvalidAmountException("Settlement " + settled + " exceeds the captured amount " + capturedAmount);
    }
    settledAmount = settled;
    if (status == TransactionStatus.CAPTURED) {
      status = TransactionStatus.SETTLED;
    }
    return true;
  }

  private void requireStatus(String action, Set<TransactionStatus> allowed) {
    if (!allowed.contains(status)) {
      throw new InvalidTransactionStateException("Transaction " + id + " is " + status + " and cannot be " + action);
    }
  }

  public Long getId() { return id; }
  public long getVersion() { return version; }
  public String getMerchantId() { return merchantId; }
  public String getReference() { return reference; }
  public long getAmount() { return amount; }
  public long getFee() { return fee; }
  public String getCurrency() { return currency; }
  public long getCapturedAmount() { return capturedAmount; }
  public long getRefundedAmount() { return refundedAmount; }
  public long getSettledAmount() { return settledAmount; }
  public TransactionStatus getStatus() { return status; }
  public String getCardToken() { return cardToken; }
  public String getCardLast4() { return cardLast4; }
  public Instant getCreatedAt() { return createdAt; }

  @Override
  public String toString() {
    // ids and state only: this ends up in logs
    return "Transaction{id=" + id + ", merchantId=" + merchantId + ", reference=" + reference
        + ", status=" + status + "}";
  }
}
