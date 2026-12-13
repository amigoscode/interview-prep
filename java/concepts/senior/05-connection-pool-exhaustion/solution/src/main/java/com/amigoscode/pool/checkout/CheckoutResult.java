package com.amigoscode.pool.checkout;

public record CheckoutResult(long orderId, String status, String paymentId, long totalCents) {
}
