package com.interview.transaction.messaging;

import java.time.Instant;
import java.util.UUID;

/**
 * What goes on the transaction-events topic. Consumers deduplicate on {@code eventId}; {@code
 * schemaVersion} lets the shape change without breaking them. {@code amount} is what this event moved
 * (the refund amount for REFUND_CREATED), in minor units. No card data, ever.
 */
public record TransactionEvent(
    UUID eventId,
    EventType type,
    int schemaVersion,
    long transactionId,
    String merchantId,
    String reference,
    String status,
    long amount,
    String currency,
    Instant occurredAt) {

  public static final int SCHEMA_VERSION = 1;
}
