package com.amigoscode.kafkaordering.order;

/** What happened to an order. Every order starts with CREATED, then is either PAID and SHIPPED, or CANCELLED. */
public enum EventType {
    CREATED,
    PAID,
    SHIPPED,
    CANCELLED
}
