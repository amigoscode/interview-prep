package com.amigoscode.kafkaretries.demo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Connection settings and small helpers shared by the demo and inspect tools. */
final class Kafka {

    /** Same default as application.properties. */
    static final String BOOTSTRAP = env("KAFKA_BOOTSTRAP_SERVERS", "localhost:9203");

    private Kafka() {
    }

    static Admin admin() {
        return Admin.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP,
                AdminClientConfig.CLIENT_ID_CONFIG, "inspect",
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000,
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 10000));
    }

    /** Returns false, after printing what to do, when Kafka is not reachable. */
    static boolean isUp() {
        Admin admin = admin();
        try {
            admin.describeCluster().clusterId().get(8, TimeUnit.SECONDS);
            return true;
        } catch (Exception e) {
            System.out.println();
            System.out.println("Cannot reach Kafka at " + BOOTSTRAP);
            System.out.println("Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            System.out.println("(" + e.getClass().getSimpleName() + ")");
            return false;
        } finally {
            admin.close(Duration.ofSeconds(1));
        }
    }

    /**
     * The Kafka client logs every connection attempt and every config it reads, and Spring Kafka
     * logs every failed record at ERROR with a full stack trace (a record nobody can read: thousands
     * a second). Keep the output of the tools readable: the demo counts the failures instead.
     */
    static void quietLogging() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.WARN);
            context.getLogger("org.apache.kafka").setLevel(Level.OFF);
            context.getLogger("org.springframework.kafka").setLevel(Level.OFF);
        }
    }

    /** Every record of a topic from the given offsets (all partitions from 0 when null) up to the end, as raw bytes. */
    static List<ConsumerRecord<String, byte[]>> read(String topic, Map<TopicPartition, Long> from) {
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP,
                ConsumerConfig.CLIENT_ID_CONFIG, "inspect",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        List<ConsumerRecord<String, byte[]>> records = new ArrayList<>();
        try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            if (from != null) {
                from.forEach((tp, offset) -> {
                    if (partitions.contains(tp)) {
                        consumer.seek(tp, offset);
                    }
                });
            }
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp)) && System.nanoTime() < deadline) {
                consumer.poll(Duration.ofMillis(200)).forEach(records::add);
            }
        }
        return records;
    }

    /** End offset of every partition of a topic: where the next record will be written. Empty if the topic does not exist. */
    static Map<TopicPartition, Long> endOffsets(Admin admin, String topic) throws Exception {
        Map<TopicPartition, Long> ends = new java.util.TreeMap<>(java.util.Comparator.comparingInt(TopicPartition::partition));
        if (!admin.listTopics().names().get().contains(topic)) {
            return ends;
        }
        Map<TopicPartition, OffsetSpec> latest = new java.util.HashMap<>();
        admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions()
                .forEach(p -> latest.put(new TopicPartition(topic, p.partition()), OffsetSpec.latest()));
        admin.listOffsets(latest).all().get().forEach((tp, info) -> ends.put(tp, info.offset()));
        return ends;
    }

    /** The value of a record as text, shortened to {@code max} characters. */
    static String text(byte[] value, int max) {
        if (value == null) {
            return "null";
        }
        String text = new String(value, StandardCharsets.UTF_8);
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    static String number(long n) {
        return String.format(java.util.Locale.ROOT, "%,d", n);
    }

    /** Prints rows as a plain text table. The first row is the header. */
    static void printTable(List<String[]> rows) {
        if (rows.size() <= 1) {
            return;
        }
        int[] widths = new int[rows.get(0).length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder("  ");
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
    }

    static List<String[]> table(String... header) {
        List<String[]> rows = new ArrayList<>();
        rows.add(header);
        return rows;
    }

    static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
