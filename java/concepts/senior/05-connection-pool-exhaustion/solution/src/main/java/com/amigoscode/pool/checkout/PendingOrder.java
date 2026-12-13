package com.amigoscode.pool.checkout;

import java.util.UUID;

/** An order whose stock is reserved and whose payment is not confirmed yet. */
public record PendingOrder(long id, long cartId, long totalCents, UUID idempotencyKey) {
}
