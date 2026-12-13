package com.amigoscode.observability.orders;

/** What a client sends to POST /api/orders. {@code card} is a payment token, such as tok_visa. */
public record OrderRequest(String userId, String sku, int quantity, String card) {
}
