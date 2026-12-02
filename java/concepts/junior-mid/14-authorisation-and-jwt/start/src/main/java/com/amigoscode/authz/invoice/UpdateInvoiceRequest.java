package com.amigoscode.authz.invoice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/** PUT /invoices/{id}: the two fields a merchant may change. */
public record UpdateInvoiceRequest(@NotBlank String customer, @Positive long amountCents) {
}
