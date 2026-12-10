package com.interview.transaction.api;

import com.interview.transaction.domain.Transaction;
import com.interview.transaction.domain.TransactionStatus;
import java.time.Instant;

/** What a merchant gets back. Amounts in minor units; the card only as its last four digits. */
public record TransactionResponse(
    Long id,
    String merchantId,
    String reference,
    long amount,
    long fee,
    String currency,
    long capturedAmount,
    long refundedAmount,
    long settledAmount,
    TransactionStatus status,
    String cardLast4,
    Instant createdAt) {

  public static TransactionResponse from(Transaction t) {
    return new TransactionResponse(t.getId(), t.getMerchantId(), t.getReference(), t.getAmount(), t.getFee(),
        t.getCurrency(), t.getCapturedAmount(), t.getRefundedAmount(), t.getSettledAmount(), t.getStatus(),
        t.getCardLast4(), t.getCreatedAt());
  }
}
