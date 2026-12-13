package com.amigoscode.outbox.order;

import java.nio.charset.StandardCharsets;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.header.Header;

/**
 * An event about one order, as it travels on the orders topic. The value is plain text, for example
 * {@code order-0042:OrderPlaced}, so you can read it in ./inspect without a schema.
 *
 * <p>The event id does not travel in the value. It travels in the {@value #EVENT_ID} header, next
 * to it, and consumers use it to recognise an event they have already handled.
 */
public record OrderEvent(String orderId, EventType type) {

    /** The name of the Kafka header that carries the event id. */
    public static final String EVENT_ID = "event-id";

    public static OrderEvent placed(String orderId) {
        return new OrderEvent(orderId, EventType.PLACED);
    }

    public static OrderEvent cancelled(String orderId) {
        return new OrderEvent(orderId, EventType.CANCELLED);
    }

    public String toValue() {
        return orderId + ":" + type.label();
    }

    public static OrderEvent parse(String value) {
        int colon = value.lastIndexOf(':');
        if (colon < 1) {
            throw new IllegalArgumentException("Not an order event: " + value);
        }
        return new OrderEvent(value.substring(0, colon), EventType.fromLabel(value.substring(colon + 1)));
    }

    /**
     * The Kafka record for this event: the order id is the key, so every event of one order goes to
     * the same partition (see 01-kafka-keys-and-ordering), and the event id is a header.
     */
    public ProducerRecord<String, String> toRecord(String eventId) {
        ProducerRecord<String, String> record = new ProducerRecord<>(OrderTopic.NAME, orderId, toValue());
        record.headers().add(EVENT_ID, eventId.getBytes(StandardCharsets.UTF_8));
        return record;
    }

    /** The event id from the header of a record, or null if it has none. */
    public static String eventId(Iterable<Header> headers) {
        String id = null;
        for (Header header : headers) {
            if (header.key().equals(EVENT_ID)) {
                id = new String(header.value(), StandardCharsets.UTF_8);
            }
        }
        return id;
    }
}
