package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaretries.order.OrderEventDeserializer;
import com.amigoscode.kafkaretries.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.support.serializer.ErrorHandlingDeserializer;

/**
 * The application's own consumer settings, on a topic of its own: one malformed record, then 5 good
 * events on the same partition.
 */
@Tag("task2")
class ErrorHandlingDeserializerIT extends IntegrationTest {

    private static final int GOOD_BEHIND = 5;

    @Autowired
    private ConsumerFactory<?, ?> consumerFactory;

    @Test
    @DisplayName("ErrorHandlingDeserializer: the application reads values through it, and it delegates to OrderEventDeserializer")
    void configured() {
        Map<String, Object> config = consumerFactory.getConfigurationProperties();

        assertThat(String.valueOf(config.get(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG)))
                .as(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG).contains(ErrorHandlingDeserializer.class.getName());
        assertThat(String.valueOf(config.get(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS)))
                .as(ErrorHandlingDeserializer.VALUE_DESERIALIZER_CLASS).contains(OrderEventDeserializer.class.getName());
    }

    @Test
    @DisplayName("ErrorHandlingDeserializer: a malformed record no longer stops its partition: the 5 good events behind it are fulfilled")
    void partitionMovesOn() {
        String topic = newTopicWithDeadLetters("t2-moves-on");
        List<String> ids = newOrderIds("t2a", GOOD_BEHIND);
        send(topic, 0, "poison", malformed("poison"));
        ids.forEach(id -> sendPlaced(topic, 0, id));

        startFulfilment(topic);

        await("the 5 good events behind the malformed record fulfilled").atMost(Duration.ofSeconds(15))
                .until(() -> fulfilment.doneCount(ids) == GOOD_BEHIND);
        assertThat(fulfilment.doneFor(ids)).extracting(d -> d.orderId()).as("fulfilled, in order").containsExactlyElementsOf(ids);
    }

    @Test
    @DisplayName("ErrorHandlingDeserializer: the malformed record is read once, not in a loop: OrderEventDeserializer fails exactly 1 time")
    void readOnce() {
        String topic = newTopicWithDeadLetters("t2-once");
        List<String> ids = newOrderIds("t2b", 1);
        long failuresBefore = OrderEventDeserializer.failures();
        send(topic, 0, "poison", malformed("poison"));
        sendPlaced(topic, 0, ids.getFirst());

        startFulfilment(topic);

        await().atMost(Duration.ofSeconds(15)).until(() -> fulfilment.doneCount(ids) == 1
                || OrderEventDeserializer.failures() - failuresBefore > 100);
        assertThat(OrderEventDeserializer.failures() - failuresBefore).as("times OrderEventDeserializer failed").isEqualTo(1);
    }
}
