package com.amigoscode.kafkaretries.dlt;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.springframework.kafka.core.ConsumerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Sends dead letters back to the topic they came from, once the bug that put them there is fixed.
 *
 * <p>It reads the dead letter topic as consumer group "dlt-replay" and commits after every record it
 * has re-published, so a second run starts where the first one stopped and replays nothing twice.
 * The lag of "dlt-replay" on the dead letter topic is therefore the number of dead letters still
 * waiting: the number to alert on.
 */
@Component
public class DeadLetterReplayer {

    public static final String GROUP = "dlt-replay";
    /** Added to every replayed record: which dead letter it came from. */
    public static final String REPLAYED_FROM = "replayed-from";

    private final ConsumerFactory<?, ?> consumers;
    private final KafkaTemplate<String, Object> kafka;

    public DeadLetterReplayer(ConsumerFactory<?, ?> consumers, KafkaTemplate<String, Object> kafka) {
        this.consumers = consumers;
        this.kafka = kafka;
    }

    /** Re-publishes the dead letters of {@code deadLetterTopic} to {@code targetTopic}. Returns how many. */
    public int replay(String deadLetterTopic, String targetTopic) {
        Properties raw = new Properties();
        raw.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        raw.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        raw.put(ConsumerConfig.ENABLE_AUTO_COMMIT_CONFIG, false);
        int replayed = 0;
        try (@SuppressWarnings("unchecked")
             Consumer<String, byte[]> consumer = (Consumer<String, byte[]>) consumers.createConsumer(GROUP, "replay", null, raw)) {
            List<TopicPartition> partitions = consumer.partitionsFor(deadLetterTopic).stream()
                    .map(p -> new TopicPartition(deadLetterTopic, p.partition())).toList();
            consumer.assign(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            // Start where the last replay stopped. Never replayed before: from the beginning.
            Map<TopicPartition, OffsetAndMetadata> committed = consumer.committed(new HashSet<>(partitions));
            for (TopicPartition partition : partitions) {
                OffsetAndMetadata offset = committed.get(partition);
                if (offset == null) {
                    consumer.seekToBeginning(List.of(partition));
                } else {
                    consumer.seek(partition, offset.offset());
                }
            }
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp))) {
                for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(500))) {
                    TopicPartition partition = new TopicPartition(record.topic(), record.partition());
                    if (record.offset() >= ends.get(partition)) {
                        continue; // arrived after we started: the next replay gets it
                    }
                    send(record, targetTopic);
                    // Commit only after the send is acknowledged. A crash in between replays this
                    // one record again, so the consumer of targetTopic must be idempotent.
                    consumer.commitSync(Map.of(partition, new OffsetAndMetadata(record.offset() + 1)));
                    replayed++;
                }
            }
        }
        return replayed;
    }

    private void send(ConsumerRecord<String, byte[]> record, String targetTopic) {
        ProducerRecord<String, Object> out = new ProducerRecord<>(targetTopic, record.key(), record.value());
        for (Header header : record.headers()) {
            // The kafka_dlt-* headers describe the old failure. The replayed record starts clean.
            if (!header.key().startsWith("kafka_dlt-")) {
                out.headers().add(header);
            }
        }
        out.headers().add(REPLAYED_FROM, (record.topic() + "-" + record.partition() + "@" + record.offset())
                .getBytes(StandardCharsets.UTF_8));
        try {
            kafka.send(out).get(30, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Could not replay " + record.topic() + "-" + record.partition()
                    + "@" + record.offset() + ": " + e.getMessage(), e);
        }
    }
}
