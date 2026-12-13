package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkadelivery.support.IntegrationTest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The Kafka client on its own, without Spring: what does enable.auto.commit=true commit? The
 * position, which moves as soon as poll() returns records, whether your code has handled them or not.
 */
@Tag("task1")
class AutoCommitIT extends IntegrationTest {

    @Test
    @DisplayName("Auto commit: a consumer with enable.auto.commit=true that handles 3 of the 10 records it fetched commits all 10 when it closes")
    void autoCommitCommitsThePosition() throws Exception {
        String topic = "auto-commit-" + UUID.randomUUID().toString().substring(0, 6);
        createTopic(topic, 1);
        for (int i = 0; i < 10; i++) {
            kafka.send(topic, "wallet-1", "record-" + i).get();
        }
        String group = topic + "-group";
        TopicPartition partition = new TopicPartition(topic, 0);

        List<ConsumerRecord<String, String>> fetched = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.GROUP_ID_CONFIG, group,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, true,
                ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class))) {
            consumer.subscribe(List.of(topic));
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (fetched.size() < 10 && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(200)).forEach(fetched::add);
            }
            // "Handle" the first 3, then stop: close() is what a graceful shutdown or a crash that
            // closes the consumer does.
        }

        Map<TopicPartition, OffsetAndMetadata> committed = admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();
        assertThat(fetched).as("records fetched by poll()").hasSize(10);
        assertThat(committed.get(partition)).as("committed offset of " + partition).isNotNull();
        assertThat(committed.get(partition).offset()).as("committed offset of " + partition + " after handling 3 records")
                .isEqualTo(10);
    }
}
