package com.amigoscode.outbox.outbox;

import java.util.UUID;

/** One row of the outbox table, as the relay reads it. */
public record OutboxMessage(long id, UUID eventId, String aggregateId, String type, String payload) {
}
