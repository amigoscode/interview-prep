package com.amigoscode.kafkaretries.order;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.common.errors.SerializationException;
import org.apache.kafka.common.serialization.Serializer;

/**
 * Writes an {@link OrderEvent} as text. A {@code byte[]} is written unchanged: that is how the
 * dead letter publisher sends the original bytes of a record nobody could read, and how the demo
 * sends a poison event.
 */
public class OrderEventSerializer implements Serializer<Object> {

    @Override
    public byte[] serialize(String topic, Object data) {
        return switch (data) {
            case null -> null;
            case OrderEvent event -> event.toValue().getBytes(StandardCharsets.UTF_8);
            case byte[] bytes -> bytes;
            case String text -> text.getBytes(StandardCharsets.UTF_8);
            default -> throw new SerializationException("Cannot write a " + data.getClass().getName());
        };
    }
}
