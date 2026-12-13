package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaordering.order.KeylessSpreadPartitioner;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.apache.kafka.common.Cluster;
import org.apache.kafka.common.Node;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.utils.Utils;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests: no Spring, no Kafka broker. The partitioner the producer uses, on its own. */
@Tag("baseline")
class KeylessSpreadPartitionerTest {

    private static final String TOPIC = "orders";
    private static final Node BROKER = new Node(1, "localhost", 9092);
    private static final Cluster THREE_PARTITIONS = new Cluster("test", List.of(BROKER), List.of(
            new PartitionInfo(TOPIC, 0, BROKER, new Node[] {BROKER}, new Node[] {BROKER}),
            new PartitionInfo(TOPIC, 1, BROKER, new Node[] {BROKER}, new Node[] {BROKER}),
            new PartitionInfo(TOPIC, 2, BROKER, new Node[] {BROKER}, new Node[] {BROKER})), Set.of(), Set.of());

    private final KeylessSpreadPartitioner partitioner = new KeylessSpreadPartitioner();

    @Test
    @DisplayName("Partitioner: a record with a key goes where Kafka's default partitioner sends it, murmur2(key) % partitions")
    void keyedRecordsUseTheKeyHash() {
        for (int i = 1; i <= 50; i++) {
            String key = String.format("order-%04d", i);
            byte[] keyBytes = key.getBytes(StandardCharsets.UTF_8);
            int expected = Utils.toPositive(Utils.murmur2(keyBytes)) % 3;

            int first = partitioner.partition(TOPIC, key, keyBytes, "v", null, THREE_PARTITIONS);
            int second = partitioner.partition(TOPIC, key, keyBytes, "v", null, THREE_PARTITIONS);

            assertThat(first).as("partition of " + key).isEqualTo(expected);
            assertThat(second).as("partition of " + key + " the second time").isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("Partitioner: records without a key go round robin, so three in a row land on three different partitions")
    void keylessRecordsGoRoundRobin() {
        Set<Integer> partitions = new HashSet<>();
        for (int i = 0; i < 3; i++) {
            partitions.add(partitioner.partition(TOPIC, null, null, "v", null, THREE_PARTITIONS));
        }

        assertThat(partitions).containsExactlyInAnyOrder(0, 1, 2);
    }
}
