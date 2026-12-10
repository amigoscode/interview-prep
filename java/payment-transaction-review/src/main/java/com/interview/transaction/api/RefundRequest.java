package com.interview.transaction.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** {@code amount} is in minor units of the transaction's currency. */
public record RefundRequest(@NotNull @Positive Long amount, @Size(max = 255) String reason) {
}
