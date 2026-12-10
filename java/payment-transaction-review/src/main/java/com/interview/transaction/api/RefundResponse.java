package com.interview.transaction.api;

import com.interview.transaction.domain.Refund;
import java.time.Instant;

public record RefundResponse(Long id, Long transactionId, long amount, String reason, Instant createdAt) {

  public static RefundResponse from(Refund r) {
    return new RefundResponse(r.getId(), r.getTransactionId(), r.getAmount(), r.getReason(), r.getCreatedAt());
  }
}
