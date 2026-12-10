package com.foodtakeway;

import com.foodtakeway.order.events.OrderPlacedEvent;
import com.foodtakeway.order.events.OrderTopics;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.kafka.core.KafkaTemplate;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 12, failures: an event that can never be processed is parked on the dead-letter topic. */
class Task12DeadLetterTest extends IntegrationTest {

    @Autowired
    Environment environment;

    @Autowired
    KafkaTemplate<String, Object> kafkaTemplate;

    @Test
    void eventForAnUnknownOrderGoesToTheDeadLetterTopic() throws Exception {
        try (KafkaRecorder kafka = new KafkaRecorder(environment.getRequiredProperty("spring.kafka.bootstrap-servers"))) {
            kafkaTemplate.send(OrderTopics.ORDER_PLACED, "ORD-ghost",
                    new OrderPlacedEvent("ORD-ghost", BigDecimal.TEN, Instant.now()));

            assertThat(poll(Duration.ofSeconds(30), () -> kafka.onTopic(OrderTopics.ORDER_PLACED_DLT).stream()
                    .anyMatch(record -> record.value().contains("ORD-ghost"))))
                    .as("ORD-ghost on %s", OrderTopics.ORDER_PLACED_DLT).isTrue();
        }
    }

    @Test
    void anEventThatIsNotJsonGoesToTheDeadLetterTopicInsteadOfBlockingThePartition() throws Exception {
        try (KafkaRecorder kafka = new KafkaRecorder(environment.getRequiredProperty("spring.kafka.bootstrap-servers"))) {
            try (var producer = new KafkaProducer<String, String>(Map.of(
                    ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, environment.getRequiredProperty("spring.kafka.bootstrap-servers"),
                    ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                    ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class))) {
                producer.send(new ProducerRecord<>(OrderTopics.ORDER_PLACED, "ORD-garbage", "not json at all")).get();
            }
            String orderId = placeOrderAndGetId("task12-dlt@example.com", "10.0");

            assertThat(poll(Duration.ofSeconds(30), () -> !kafka.onTopic(OrderTopics.ORDER_PLACED_DLT).isEmpty()))
                    .as("the bad record reached %s", OrderTopics.ORDER_PLACED_DLT).isTrue();
            assertThat(awaitProcessed(orderId).path("status").asText()).isEqualTo("PROCESSED");
        }
    }
}
