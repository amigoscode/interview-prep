package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.kafkaretries.fulfilment.InvalidOrderException;
import com.amigoscode.kafkaretries.fulfilment.OrderValidator;
import com.amigoscode.kafkaretries.order.MalformedOrderException;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderEventDeserializer;
import com.amigoscode.kafkaretries.order.OrderEventSerializer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests: no Spring, no Kafka. The serializer, the deserializer and the validator on their own. */
@Tag("baseline")
class OrderEventsTest {

    private final OrderEventSerializer serializer = new OrderEventSerializer();
    private final OrderEventDeserializer deserializer = new OrderEventDeserializer();
    private final OrderValidator validator = new OrderValidator();

    @Test
    @DisplayName("Format: an order event written by the serializer is read back unchanged")
    void roundTrip() {
        OrderEvent event = OrderEvent.placed("order-0042", "SKU-7", 2);

        byte[] bytes = serializer.serialize("orders", event);

        assertThat(new String(bytes, StandardCharsets.UTF_8)).isEqualTo("order-0042;PLACED;SKU-7;2");
        assertThat(deserializer.deserialize("orders", bytes)).isEqualTo(event);
    }

    @Test
    @DisplayName("Format: JSON from a producer that changed its format throws MalformedOrderException")
    void json() {
        byte[] json = "{\"orderId\":\"order-0042\",\"sku\":\"SKU-7\",\"qty\":2}".getBytes(StandardCharsets.UTF_8);

        assertThatThrownBy(() -> deserializer.deserialize("orders", json))
                .isInstanceOf(MalformedOrderException.class)
                .hasMessageContaining("Not an order event");
    }

    @Test
    @DisplayName("Rules: quantity 0 throws InvalidOrderException, quantity 1 passes")
    void quantity() {
        assertThatThrownBy(() -> validator.validate(OrderEvent.placed("order-0042", "SKU-7", 0)))
                .isInstanceOf(InvalidOrderException.class);
        assertThatCode(() -> validator.validate(OrderEvent.placed("order-0042", "SKU-7", 1))).doesNotThrowAnyException();
    }
}
