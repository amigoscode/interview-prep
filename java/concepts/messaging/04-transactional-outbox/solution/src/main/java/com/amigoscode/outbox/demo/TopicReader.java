package com.amigoscode.outbox.demo;

import com.amigoscode.outbox.order.OrderEvent;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * Reads a whole topic from the beginning, without joining a consumer group, so it moves nobody's
 * offsets. Used by ./demo, ./inspect and the tests to count what is really on the topic.
 */
public final class TopicReader {

    /** One record as it is on the topic. eventId is null when the record has no event-id header. */
    public record Seen(int partition, long offset, String key, String value, String eventId) {

        public OrderEvent event() {
            return OrderEvent.parse(value);
        }
    }

    private TopicReader() {
    }

    /**
     * Every record up to the end of each partition, in partition and offset order.
     *
     * @param isolation "read_committed" stops at the last stable offset and hides records of aborted
     *                  Kafka transactions; "read_uncommitted" (the Kafka default) shows them.
     */
    public static List<Seen> readAll(String bootstrap, String topic, String isolation) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, bootstrap,
                ConsumerConfig.CLIENT_ID_CONFIG, "topic-reader",
                ConsumerConfig.ISOLATION_LEVEL_CONFIG, isolation,
                ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false,
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<Seen> seen = new ArrayList<>();
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic, Duration.ofSeconds(10)).stream()
                    .map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            // With read_committed this is the last stable offset: nothing after an open transaction.
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp))) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException("Could not read " + topic + " to its end within 30 seconds");
                }
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(200))) {
                    seen.add(new Seen(record.partition(), record.offset(), record.key(), record.value(),
                            OrderEvent.eventId(record.headers())));
                }
            }
        }
        seen.sort((a, b) -> a.partition() != b.partition() ? Integer.compare(a.partition(), b.partition())
                : Long.compare(a.offset(), b.offset()));
        return seen;
    }
}
