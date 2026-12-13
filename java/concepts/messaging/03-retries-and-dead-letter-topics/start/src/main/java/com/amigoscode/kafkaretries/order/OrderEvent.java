package com.amigoscode.kafkaretries.order;

/**
 * One event in the life of an order. On the topic its value is plain text, for example
 * {@code order-0042;PLACED;SKU-7;2}, so you can read it in ./inspect without a JSON library in the way.
 */
public record OrderEvent(String orderId, EventType type, String sku, int quantity) {

    public static OrderEvent placed(String orderId, String sku, int quantity) {
        return new OrderEvent(orderId, EventType.PLACED, sku, quantity);
    }

    public static OrderEvent cancelled(String orderId) {
        return new OrderEvent(orderId, EventType.CANCELLED, "-", 0);
    }

    public String toValue() {
        return orderId + ";" + type + ";" + sku + ";" + quantity;
    }
}
