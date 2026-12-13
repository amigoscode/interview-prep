package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Unit test: no Spring, no Kafka. Reads application.properties the way you would during a review,
 * and lets the Kafka client fill in its own defaults for anything that is not set there.
 */
@Tag("task5")
class BatchFitsPollIntervalTest {

    @Test
    @DisplayName("Poll interval: a full batch (max.poll.records x the fraud check time) takes at most half of max.poll.interval.ms")
    void fullBatchFitsWithRoomToSpare() throws Exception {
        Properties app = new Properties();
        try (InputStream in = getClass().getResourceAsStream("/application.properties")) {
            app.load(in);
        }
        Map<String, Object> consumer = new HashMap<>();
        consumer.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, "localhost:9202");
        consumer.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        consumer.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        if (app.containsKey("spring.kafka.consumer.max-poll-records")) {
            consumer.put(ConsumerConfig.MAX_POLL_RECORDS_CONFIG, app.getProperty("spring.kafka.consumer.max-poll-records").trim());
        }
        app.stringPropertyNames().stream().filter(k -> k.startsWith("spring.kafka.consumer.properties."))
                .forEach(k -> consumer.put(k.substring("spring.kafka.consumer.properties.".length()), app.getProperty(k).trim()));
        ConsumerConfig config = new ConsumerConfig(consumer);

        int maxPollRecords = config.getInt(ConsumerConfig.MAX_POLL_RECORDS_CONFIG);
        int maxPollIntervalMs = config.getInt(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG);
        long fraudCheckMs = Long.parseLong(app.getProperty("wallet.fraud-check-ms").trim());
        long fullBatchMs = maxPollRecords * fraudCheckMs;

        assertThat(fullBatchMs).as("a full batch: max.poll.records " + maxPollRecords + " x wallet.fraud-check-ms " + fraudCheckMs
                + " = " + fullBatchMs + " ms, compared with half of max.poll.interval.ms " + maxPollIntervalMs)
                .isLessThanOrEqualTo(maxPollIntervalMs / 2);
    }
}
