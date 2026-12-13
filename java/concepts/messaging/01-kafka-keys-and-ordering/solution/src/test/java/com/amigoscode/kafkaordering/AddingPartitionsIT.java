package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.internals.BuiltInPartitioner;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Documents a trap. These pass from the start. Each test uses a topic of its own, starts it with 3
 * partitions and grows it to 6. A new producer is used after the change, because a running producer
 * only notices new partitions when it refreshes its metadata (metadata.max.age.ms, 5 minutes).
 */
@Tag("task5")
class AddingPartitionsIT extends IntegrationTest {

    @Test
    @DisplayName("Adding partitions: going from 3 to 6 partitions sends about half of 100 order ids to a different partition")
    void keysMove() throws Exception {
        String topic = "resize-" + newOrderIds("t5e", 1).getFirst();
        createTopic(topic, 3);
        List<String> orderIds = newOrderIds("t5e", 100);

        Map<String, Integer> before = new HashMap<>();
        try (KafkaProducer<String, String> producer = newProducer()) {
            for (String orderId : orderIds) {
                before.put(orderId, send(producer, topic, orderId, EventType.PAID));
            }
        }
        growTo(topic, 6);
        Map<String, Integer> after = new HashMap<>();
        try (KafkaProducer<String, String> producer = newProducer()) {
            for (String orderId : orderIds) {
                after.put(orderId, send(producer, topic, orderId, EventType.SHIPPED));
            }
        }

        long moved = orderIds.stream().filter(id -> !before.get(id).equals(after.get(id))).count();
        long predicted = orderIds.stream().filter(id -> partition(id, 3) != partition(id, 6)).count();
        assertThat(moved).as("order ids that now go to a different partition").isEqualTo(predicted).isBetween(25L, 75L);
    }

    @Test
    @DisplayName("Adding partitions: an order in flight while partitions are added ends up with events on two partitions")
    void orderInFlightIsSplit() throws Exception {
        String topic = "resize-" + newOrderIds("t5f", 1).getFirst();
        createTopic(topic, 3);
        String orderId = newOrderIds("t5f", 200).stream().filter(id -> partition(id, 3) != partition(id, 6)).findFirst().orElseThrow();

        int created;
        int paid;
        try (KafkaProducer<String, String> producer = newProducer()) {
            created = send(producer, topic, orderId, EventType.CREATED);
            paid = send(producer, topic, orderId, EventType.PAID);
        }
        growTo(topic, 6);
        int shipped;
        try (KafkaProducer<String, String> producer = newProducer()) {
            shipped = send(producer, topic, orderId, EventType.SHIPPED);
        }

        assertThat(paid).as("PAID went to the same partition as CREATED").isEqualTo(created);
        assertThat(shipped).as("partition of SHIPPED, compared with PAID's partition " + paid).isNotEqualTo(paid);
    }

    private KafkaProducer<String, String> newProducer() {
        return new KafkaProducer<>(producerFactory.getConfigurationProperties());
    }

    private static int send(KafkaProducer<String, String> producer, String topic, String orderId, EventType type) throws Exception {
        return producer.send(new ProducerRecord<>(topic, orderId, new OrderEvent(orderId, type).toValue())).get().partition();
    }

    private void growTo(String topic, int partitions) throws Exception {
        admin.createPartitions(Map.of(topic, NewPartitions.increaseTo(partitions))).all().get();
    }

    private static int partition(String key, int partitions) {
        return BuiltInPartitioner.partitionForKey(key.getBytes(StandardCharsets.UTF_8), partitions);
    }
}
