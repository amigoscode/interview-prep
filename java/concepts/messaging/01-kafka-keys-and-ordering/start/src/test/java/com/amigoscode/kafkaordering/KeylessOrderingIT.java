package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.shipping.OrderTracker.OrderView;
import com.amigoscode.kafkaordering.support.IntegrationTest;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringSerializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Documents the bug. These pass in start/ and in solution/: publishWithoutKey stays broken for ever. */
@Tag("task1")
class KeylessOrderingIT extends IntegrationTest {

    @Test
    @DisplayName("No key: the 3 events of one order land on 3 different partitions")
    void eventsOfOneOrderSpreadOut() {
        List<Placement> placements = publishAll(newOrderIds("t1a", 1), false);

        assertThat(placements).extracting(Placement::key).as("keys").containsOnlyNulls();
        assertThat(placements).extracting(Placement::partition).as("partitions of CREATED, PAID, SHIPPED")
                .doesNotHaveDuplicates();
    }

    @Test
    @DisplayName("No key: when the consumer of PAID's partition is slow, shipping applies SHIPPED before PAID")
    void shippedOvertakesPaid() {
        String orderId = newOrderIds("t1b", 1).getFirst();
        List<Placement> placements = publishAll(List.of(orderId), false);
        int paidPartition = placements.get(1).partition();
        warehouse.holdPartition(paidPartition);

        // The consumers of the other two partitions carry on; PAID waits.
        await().atMost(Duration.ofSeconds(30)).until(() -> tracker.order(orderId)
                .map(order -> order.types().contains(EventType.SHIPPED)).orElse(false));
        warehouse.release();
        awaitShippingReceived(List.of(orderId), 3);

        OrderView order = tracker.order(orderId).orElseThrow();
        assertThat(order.inOrder()).as("events of " + orderId + " arrived in order").isFalse();
        assertThat(order.firstViolation().label()).isEqualTo("SHIPPED before PAID");
    }

    @Test
    @DisplayName("Kafka's own default partitioner is sticky: 30 small keyless records sent together all land on one partition")
    void defaultPartitionerSticksToOnePartition() throws Exception {
        String topic = "sticky-" + newOrderIds("t1c", 1).getFirst();
        createTopic(topic, 3);
        Set<Integer> partitions = new HashSet<>();
        // A plain producer with Kafka's defaults: no partitioner.class.
        Map<String, Object> config = Map.of(
                ProducerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class,
                ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        try (KafkaProducer<String, String> producer = new KafkaProducer<>(config)) {
            for (int i = 1; i <= 30; i++) {
                partitions.add(producer.send(new ProducerRecord<>(topic, "order-" + i + ":CREATED")).get().partition());
            }
        }

        assertThat(partitions).as("partitions used by 30 keyless records").hasSize(1);
    }
}
