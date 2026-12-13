package com.amigoscode.outbox.order;

/** One customer buys {@code quantity} of one product. */
public record Order(String id, String sku, int quantity) {
}
