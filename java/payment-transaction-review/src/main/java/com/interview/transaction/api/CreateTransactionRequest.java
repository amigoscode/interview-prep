package com.interview.transaction.api;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * What a merchant may send. No id, no merchant (that comes from the token), no status, no fee.
 * {@code amount} is in minor units of {@code currency}: 2550 is 25.50 EUR.
 */
public record CreateTransactionRequest(
    @NotBlank @Size(max = 64) String reference,
    @NotNull @Positive Long amount,
    @NotBlank @Pattern(regexp = "[A-Z]{3}", message = "must be an ISO 4217 code such as EUR") String currency,
    @NotBlank @Pattern(regexp = "\\d{12,19}", message = "must be 12 to 19 digits") String cardNumber,
    @NotBlank @Size(max = 128) String cardHolder,
    @NotBlank @Pattern(regexp = "\\d{3,4}", message = "must be 3 or 4 digits") String cvv) {

  /** Never print card data, even by accident in a log line or an exception message. */
  @Override
  public String toString() {
    return "CreateTransactionRequest[reference=" + reference + ", amount=" + amount + ", currency=" + currency + "]";
  }
}
