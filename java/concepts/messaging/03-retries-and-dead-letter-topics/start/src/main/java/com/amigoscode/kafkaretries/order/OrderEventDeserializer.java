package com.amigoscode.kafkaretries.order;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicLong;
import org.apache.kafka.common.serialization.Deserializer;

/**
 * Reads the text written by {@link OrderEventSerializer} back into an {@link OrderEvent}. Anything
 * else (JSON from a producer that changed its format, an empty value, random bytes) throws
 * {@link MalformedOrderException}.
 *
 * <p>The Kafka consumer calls this inside {@code poll()}, before Spring sees the record.
 */
public class OrderEventDeserializer implements Deserializer<OrderEvent> {

    /** How often any instance failed to read a record. The demo prints it; nothing else uses it. */
    private static final AtomicLong FAILURES = new AtomicLong();

    public static long failures() {
        return FAILURES.get();
    }

    @Override
    public OrderEvent deserialize(String topic, byte[] data) {
        if (data == null) {
            return null;
        }
        String text = new String(data, StandardCharsets.UTF_8);
        try {
            String[] parts = text.split(";", -1);
            if (parts.length != 4 || parts[0].isBlank()) {
                throw new IllegalArgumentException("expected orderId;type;sku;quantity");
            }
            return new OrderEvent(parts[0], EventType.valueOf(parts[1]), parts[2], Integer.parseInt(parts[3]));
        } catch (IllegalArgumentException e) {
            FAILURES.incrementAndGet();
            throw new MalformedOrderException("Not an order event: " + abbreviate(text) + " (" + e.getMessage() + ")");
        }
    }

    private static String abbreviate(String text) {
        return text.length() <= 60 ? text : text.substring(0, 57) + "...";
    }
}
