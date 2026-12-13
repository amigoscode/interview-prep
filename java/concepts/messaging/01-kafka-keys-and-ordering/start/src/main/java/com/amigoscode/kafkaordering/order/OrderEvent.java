package com.amigoscode.kafkaordering.order;

/**
 * One event in the life of an order. On the topic its value is plain text, for example
 * {@code order-0042:PAID}, so you can read it in ./inspect without a JSON library in the way.
 */
public record OrderEvent(String orderId, EventType type) {

    public String toValue() {
        return orderId + ":" + type;
    }

    public static OrderEvent parse(String value) {
        int colon = value.lastIndexOf(':');
        if (colon < 1) {
            throw new IllegalArgumentException("Not an order event: " + value);
        }
        return new OrderEvent(value.substring(0, colon), EventType.valueOf(value.substring(colon + 1)));
    }
}
