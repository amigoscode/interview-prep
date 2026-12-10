package com.foodtakeway;

import com.fasterxml.jackson.databind.JsonNode;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 12: Integrate Kafka. Placing an order publishes a JSON event carrying its id; finishing the
 * processing publishes a second one. Topic and field names are yours: the test reads every topic.
 */
class Task12KafkaEventsTest extends IntegrationTest {

    @Autowired
    Environment environment;

    KafkaRecorder kafka;

    @BeforeEach
    void startRecording() {
        kafka = new KafkaRecorder(environment.getRequiredProperty("spring.kafka.bootstrap-servers"));
    }

    @AfterEach
    void stopRecording() throws InterruptedException {
        kafka.close();
    }

    @Test
    void placingAnOrderPublishesAJsonEventCarryingItsId() {
        String orderId = placeOrderAndGetId("task12@example.com", "20.0");

        assertThat(poll(Duration.ofSeconds(15), () -> !kafka.mentioning(orderId).isEmpty()))
                .as("an event mentioning %s was published", orderId).isTrue();
        kafka.mentioning(orderId).forEach(Task12KafkaEventsTest::assertJsonObject);
    }

    @Test
    void processingAnOrderPublishesASecondEvent() {
        String orderId = placeOrderAndGetId("task12@example.com", "120.0");
        awaitProcessed(orderId);

        assertThat(poll(Duration.ofSeconds(15), () -> kafka.mentioning(orderId).size() >= 2))
                .as("two events mentioning %s (placed, processed), got: %s", orderId, kafka.mentioning(orderId))
                .isTrue();
        kafka.mentioning(orderId).forEach(Task12KafkaEventsTest::assertJsonObject);
    }

    private static void assertJsonObject(ConsumerRecord<String, String> record) {
        try {
            JsonNode value = JSON.readTree(record.value());
            assertThat(value.isObject()).as("event on %s is a JSON object: %s", record.topic(), record.value()).isTrue();
        } catch (IOException e) {
            throw new AssertionError("event on " + record.topic() + " is not JSON: " + record.value(), e);
        }
    }
}
