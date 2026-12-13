package com.amigoscode.kafkaretries;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaretries.lag.ConsumerLag.PartitionLag;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderEventDeserializer;
import com.amigoscode.kafkaretries.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.core.DefaultKafkaConsumerFactory;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.kafka.listener.MessageListener;

/**
 * What Spring Kafka 4 does when you configure nothing: a plain listener container with the
 * OrderEventDeserializer, no ErrorHandlingDeserializer and no error handler of your own (so the
 * container uses a new DefaultErrorHandler()). Each test reads a topic of its own with one partition.
 *
 * These tests do not use the application's settings, so they pass before and after your fixes: they
 * document the defaults.
 */
@Tag("task1")
class SpringKafkaDefaultsIT extends IntegrationTest {

    private static final int GOOD_BEHIND = 5;

    private final List<String> fulfilled = new CopyOnWriteArrayList<>();

    @Test
    @DisplayName("Defaults: a record the deserializer cannot read fails in poll() again and again: 1,000 failures and its offset is still not committed")
    void unreadableRecordLoops() {
        String topic = newTopic("t1-loop", 1);
        send(topic, 0, "poison", malformed("poison"));
        long failuresBefore = OrderEventDeserializer.failures();

        startDefaults(topic, record -> fulfilled.add(record.key()));

        await().atMost(Duration.ofSeconds(30)).until(() -> OrderEventDeserializer.failures() - failuresBefore >= 1000);
        assertThat(lag(topic).committed()).as("committed offset of the group (null: it never got past the first record)").isNull();
    }

    @Test
    @DisplayName("Defaults: the 5 good events behind it on the same partition are never processed: lag stays at 6")
    void goodEventsBehindItWait() {
        String topic = newTopic("t1-behind", 1);
        List<String> ids = newOrderIds("t1b", GOOD_BEHIND);
        long failuresBefore = OrderEventDeserializer.failures();
        send(topic, 0, "poison", malformed("poison"));
        ids.forEach(id -> sendPlaced(topic, 0, id));

        startDefaults(topic, record -> fulfilled.add(record.key()));

        await().atMost(Duration.ofSeconds(30)).until(() -> OrderEventDeserializer.failures() - failuresBefore >= 1000);
        assertThat(fulfilled).as("good events processed").isEmpty();
        assertThat(lag(topic).lag()).as("lag (end offset - committed offset)").isEqualTo(1 + GOOD_BEHIND);
    }

    @Test
    @DisplayName("Defaults: an event that fails in the listener is tried 10 times: DefaultErrorHandler with FixedBackOff(0, 9)")
    void listenerFailureTriedTenTimes() {
        String topic = newTopic("t1-ten", 1);
        AtomicInteger attempts = new AtomicInteger();
        sendPlaced(topic, 0, "bad");
        sendPlaced(topic, 0, "next");

        startDefaults(topic, record -> {
            if (record.key().equals("bad")) {
                attempts.incrementAndGet();
                throw new IllegalStateException("fails every time");
            }
            fulfilled.add(record.key());
        });

        await().atMost(Duration.ofSeconds(30)).until(() -> fulfilled.contains("next"));
        assertThat(attempts.get()).as("attempts at the failing event").isEqualTo(10);
    }

    @Test
    @DisplayName("Defaults: after the 10th attempt the event is skipped and its offset committed: it is gone, only an ERROR log line is left")
    void listenerFailureSkipped() {
        String topic = newTopic("t1-skip", 1);
        long bad = sendPlaced(topic, 0, "bad").offset();

        startDefaults(topic, record -> {
            throw new IllegalStateException("fails every time");
        });

        await().atMost(Duration.ofSeconds(30)).until(() -> lag(topic).committed() != null && lag(topic).lag() == 0);
        assertThat(lag(topic).committed()).as("committed offset: past the failed event").isEqualTo(bad + 1);
    }

    private void startDefaults(String topic, MessageListener<String, OrderEvent> listener) {
        ContainerProperties properties = new ContainerProperties(topic);
        properties.setGroupId(topic + "-group");
        properties.setMessageListener(listener);
        DefaultKafkaConsumerFactory<String, OrderEvent> consumers = new DefaultKafkaConsumerFactory<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest"),
                new StringDeserializer(), new OrderEventDeserializer());
        // No setCommonErrorHandler(...): the container falls back to new DefaultErrorHandler().
        start(new KafkaMessageListenerContainer<>(consumers, properties));
    }

    private PartitionLag lag(String topic) {
        return lag(topic + "-group", topic, 0);
    }
}
