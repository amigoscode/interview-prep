package com.amigoscode.authz.invoice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/**
 * POST /invoices: only what the client is allowed to choose. No id (the database picks it), no
 * merchantId (it comes from the token), no status (a new invoice is always a DRAFT). Whatever else
 * the client puts in the JSON is ignored, because there is no field for it to land in.
 */
public record CreateInvoiceRequest(@NotBlank String number, @NotBlank String customer, @Positive long amountCents) {
}
