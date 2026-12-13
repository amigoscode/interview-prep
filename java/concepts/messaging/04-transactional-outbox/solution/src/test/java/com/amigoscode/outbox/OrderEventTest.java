package com.amigoscode.outbox;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.order.OrderTopic;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("baseline")
class OrderEventTest {

    @Test
    @DisplayName("OrderEvent: the value is the order id and the event type, and it parses back to the same event")
    void valueRoundTrip() {
        OrderEvent event = OrderEvent.cancelled("order-0042");

        assertThat(event.toValue()).isEqualTo("order-0042:OrderCancelled");
        assertThat(OrderEvent.parse(event.toValue())).isEqualTo(event);
        assertThat(OrderEvent.parse("order-0007:OrderPlaced").type()).isEqualTo(EventType.PLACED);
    }

    @Test
    @DisplayName("OrderEvent: the Kafka record has the order id as key and the event id in the event-id header")
    void recordCarriesKeyAndEventId() {
        ProducerRecord<String, String> record = OrderEvent.placed("order-0042").toRecord("3f9a1c2e-0000-4000-8000-000000000042");

        assertThat(record.topic()).isEqualTo(OrderTopic.NAME);
        assertThat(record.key()).isEqualTo("order-0042");
        assertThat(OrderEvent.eventId(record.headers())).isEqualTo("3f9a1c2e-0000-4000-8000-000000000042");
    }
}
