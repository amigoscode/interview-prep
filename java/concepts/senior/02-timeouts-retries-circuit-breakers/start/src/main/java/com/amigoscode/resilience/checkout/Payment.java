package com.amigoscode.resilience.checkout;

/** What the provider answers when it took a payment. */
public record Payment(String paymentId, long amountCents, String status) {
}
