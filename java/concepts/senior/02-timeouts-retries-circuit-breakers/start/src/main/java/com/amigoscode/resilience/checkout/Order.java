package com.amigoscode.resilience.checkout;

/** An order. {@code status} is PAID only when the provider took the payment. */
public record Order(long id, String sku, long amountCents, String status, String paymentId) {
}
