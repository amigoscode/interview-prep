package com.amigoscode.kafkaretries.demo;

import com.amigoscode.kafkaretries.dlt.DeadLetterReplayer;
import com.amigoscode.kafkaretries.lag.ConsumerLag;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.clients.admin.GroupListing;
import org.apache.kafka.clients.admin.ListGroupsOptions;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.springframework.kafka.support.KafkaHeaders;

/**
 * Shows what the broker knows right now, through the AdminClient: every topic with its end offsets,
 * every consumer group with its committed offsets and lag, the dead letters in every *-dlt topic with
 * their headers decoded, and the retry topics. Run it with ./inspect (or .\inspect on Windows),
 * ideally in a second terminal while ./demo --pause is running.
 */
public final class Inspect {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        int last = 5;
        boolean headers = false;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--watch" -> watch = true;
                case "--headers" -> headers = true;
                case "--last" -> {
                    if (i + 1 < args.length && args[i + 1].matches("\\d{1,4}")) {
                        last = Integer.parseInt(args[++i]);
                    } else {
                        usage();
                        return;
                    }
                }
                default -> {
                    usage();
                    return;
                }
            }
        }
        Kafka.quietLogging();
        if (!Kafka.isUp()) {
            return;
        }
        try (Admin admin = Kafka.admin()) {
            int rounds = watch ? 30 : 1;
            for (int round = 0; round < rounds; round++) {
                snapshot(admin, watch ? 0 : last, headers);
                if (round < rounds - 1) {
                    Thread.sleep(2000);
                }
            }
        }
    }

    private static void usage() {
        System.out.println("Usage: ./inspect [--watch] [--last <n>] [--headers]     (Windows: .\\inspect ...)");
        System.out.println();
        System.out.println("  --watch       refresh every 2 seconds for one minute (Ctrl+C to stop); dead letters are not listed");
        System.out.println("  --last <n>    how many of the newest dead letters to list per dead letter topic (default: 5)");
        System.out.println("  --headers     also print every header of the newest dead letter, exactly as stored");
    }

    private static void snapshot(Admin admin, int last, boolean headers) throws Exception {
        DescribeClusterResult cluster = admin.describeCluster();
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(TIME) + "  Kafka at " + Kafka.BOOTSTRAP
                + "  cluster " + cluster.clusterId().get() + " ====");

        Set<String> topics = new TreeSet<>(admin.listTopics().names().get());
        Map<String, Map<TopicPartition, Long>> ends = new TreeMap<>();
        for (String topic : topics) {
            ends.put(topic, Kafka.endOffsets(admin, topic));
        }
        printTopics(ends);

        List<String> groups = admin.listGroups(ListGroupsOptions.forConsumerGroups()).all().get().stream()
                .map(GroupListing::groupId).sorted().toList();
        Map<String, ConsumerGroupDescription> descriptions =
                groups.isEmpty() ? Map.of() : new TreeMap<>(admin.describeConsumerGroups(groups).all().get());
        printLag(admin, descriptions, topics);

        List<String> deadLetterTopics = topics.stream().filter(t -> t.endsWith("-dlt")).toList();
        printDeadLetterSummary(admin, deadLetterTopics, ends);
        if (last > 0) {
            for (String topic : deadLetterTopics) {
                printDeadLetters(topic, last, headers);
            }
        }
        printRetryTopics(topics, ends);
    }

    private static void printTopics(Map<String, Map<TopicPartition, Long>> ends) {
        System.out.println();
        System.out.println("TOPICS (end offset = where the next record will be written = records written so far)");
        if (ends.isEmpty()) {
            System.out.println("  none yet. Run ./demo first.");
            return;
        }
        List<String[]> rows = Kafka.table("topic", "partitions", "end offset of each partition", "records");
        ends.forEach((topic, partitions) -> rows.add(new String[] {topic, String.valueOf(partitions.size()),
                partitions.values().toString(), String.valueOf(partitions.values().stream().mapToLong(Long::longValue).sum())}));
        Kafka.printTable(rows);
    }

    private static void printLag(Admin admin, Map<String, ConsumerGroupDescription> groups, Set<String> topics) throws Exception {
        System.out.println();
        System.out.println("CONSUMER GROUPS AND LAG (lag = end offset - committed offset = records the group has not finished)");
        List<String[]> rows = Kafka.table("group", "state", "members", "partition", "committed offset", "end offset", "lag");
        for (ConsumerGroupDescription group : groups.values()) {
            Set<String> groupTopics = new TreeSet<>();
            admin.listConsumerGroupOffsets(group.groupId()).partitionsToOffsetAndMetadata().get().keySet()
                    .forEach(tp -> groupTopics.add(tp.topic()));
            for (String topic : groupTopics) {
                if (!topics.contains(topic)) {
                    continue;
                }
                for (ConsumerLag.PartitionLag lag : ConsumerLag.of(admin, group.groupId(), topic)) {
                    rows.add(new String[] {group.groupId(), String.valueOf(group.groupState()), String.valueOf(group.members().size()),
                            lag.partition().toString(), lag.committed() == null ? "-" : String.valueOf(lag.committed()),
                            String.valueOf(lag.end()), String.valueOf(lag.lag())});
                }
            }
        }
        if (rows.size() == 1) {
            System.out.println("  no committed offsets yet.");
        } else {
            Kafka.printTable(rows);
        }
    }

    private static void printDeadLetterSummary(Admin admin, List<String> deadLetterTopics,
                                               Map<String, Map<TopicPartition, Long>> ends) {
        System.out.println();
        System.out.println("DEAD LETTER TOPICS (alert when \"waiting\" grows: every one is an event nobody handled)");
        if (deadLetterTopics.isEmpty()) {
            System.out.println("  none. Nothing writes dead letters yet.");
            return;
        }
        List<String[]> rows = Kafka.table("topic", "dead letters", "replayed", "waiting (lag of " + DeadLetterReplayer.GROUP + ")");
        for (String topic : deadLetterTopics) {
            long total = ends.get(topic).values().stream().mapToLong(Long::longValue).sum();
            // Read a moment after "total": a topic that is still growing can be ahead of it.
            long waiting = Math.min(total, ConsumerLag.total(ConsumerLag.of(admin, DeadLetterReplayer.GROUP, topic)));
            rows.add(new String[] {topic, String.valueOf(total), String.valueOf(total - waiting), String.valueOf(waiting)});
        }
        Kafka.printTable(rows);
    }

    /** The newest dead letters of one topic, with the kafka_dlt-* headers decoded. */
    private static void printDeadLetters(String topic, int last, boolean headers) {
        List<ConsumerRecord<String, byte[]>> records = new ArrayList<>(Kafka.read(topic, null));
        records.sort(Comparator.comparingLong((ConsumerRecord<String, byte[]> r) -> r.timestamp())
                .thenComparingInt(ConsumerRecord::partition).thenComparingLong(ConsumerRecord::offset));
        System.out.println();
        System.out.println("NEWEST DEAD LETTERS IN " + topic + " (" + Math.min(last, records.size()) + " of " + records.size() + ")");
        if (records.isEmpty()) {
            System.out.println("  none.");
            return;
        }
        for (ConsumerRecord<String, byte[]> r : records.subList(Math.max(0, records.size() - last), records.size())) {
            System.out.println("  " + r.topic() + "-" + r.partition() + "@" + r.offset() + "  key " + r.key()
                    + "  came from " + text(r, KafkaHeaders.DLT_ORIGINAL_TOPIC) + "-" + intHeader(r, KafkaHeaders.DLT_ORIGINAL_PARTITION)
                    + "@" + longHeader(r, KafkaHeaders.DLT_ORIGINAL_OFFSET)
                    + "  group " + text(r, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)
                    + "  failed at " + time(r.timestamp()));
            System.out.println("      value:     " + Kafka.text(r.value(), 70));
            System.out.println("      exception: " + simpleName(text(r, KafkaHeaders.DLT_EXCEPTION_FQCN))
                    + " caused by " + simpleName(text(r, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN)));
            System.out.println("      message:   " + message(text(r, KafkaHeaders.DLT_EXCEPTION_MESSAGE)));
            String root = rootCause(text(r, KafkaHeaders.DLT_EXCEPTION_STACKTRACE));
            if (root != null && text(r, KafkaHeaders.DLT_EXCEPTION_FQCN).endsWith("DeserializationException")) {
                // For a record nobody could read, the real reason is only in the stack trace header.
                System.out.println("      root cause (from the stack trace header): " + message(root));
            }
        }
        if (headers) {
            ConsumerRecord<String, byte[]> newest = records.getLast();
            System.out.println();
            System.out.println("  EVERY HEADER OF " + newest.topic() + "-" + newest.partition() + "@" + newest.offset() + ", AS STORED");
            List<String[]> rows = Kafka.table("header", "bytes", "value");
            for (Header h : newest.headers()) {
                rows.add(new String[] {h.key(), String.valueOf(h.value() == null ? 0 : h.value().length), decode(h)});
            }
            Kafka.printTable(rows);
        }
    }

    private static void printRetryTopics(Collection<String> topics, Map<String, Map<TopicPartition, Long>> ends) {
        System.out.println();
        System.out.println("RETRY TOPICS (created by @RetryableTopic; a record waits here until its next attempt is due)");
        List<String[]> rows = Kafka.table("topic", "partitions", "records ever written");
        topics.stream().filter(t -> t.contains("-retry")).forEach(t -> rows.add(new String[] {t,
                String.valueOf(ends.get(t).size()), String.valueOf(ends.get(t).values().stream().mapToLong(Long::longValue).sum())}));
        if (rows.size() == 1) {
            System.out.println("  none.");
        } else {
            Kafka.printTable(rows);
        }
    }

    // ------------------------------------------------------------------ header decoding

    private static String decode(Header h) {
        if (h.value() == null) {
            return "null";
        }
        return switch (h.key()) {
            case KafkaHeaders.DLT_ORIGINAL_PARTITION, KafkaHeaders.ORIGINAL_PARTITION, "retry_topic-attempts" ->
                    h.value().length == 4 ? ByteBuffer.wrap(h.value()).getInt() + "  (4-byte int)" : "?";
            case KafkaHeaders.DLT_ORIGINAL_OFFSET, KafkaHeaders.ORIGINAL_OFFSET ->
                    h.value().length == 8 ? ByteBuffer.wrap(h.value()).getLong() + "  (8-byte long)" : "?";
            case KafkaHeaders.DLT_ORIGINAL_TIMESTAMP, KafkaHeaders.ORIGINAL_TIMESTAMP ->
                    h.value().length == 8 ? ByteBuffer.wrap(h.value()).getLong() + "  (8-byte long, epoch ms)" : "?";
            case KafkaHeaders.DLT_EXCEPTION_STACKTRACE, KafkaHeaders.EXCEPTION_STACKTRACE -> "a stack trace, " + h.value().length + " bytes";
            case "retry_topic-original-timestamp", "retry_topic-backoff-timestamp" -> "binary, " + h.value().length + " bytes";
            default -> Kafka.text(h.value(), 90).replaceAll("\\s+", " ");
        };
    }

    /**
     * A dead letter written by DeadLetterPublishingRecoverer for a DefaultErrorHandler has
     * kafka_dlt-* headers. One written by @RetryableTopic has kafka_original-* and kafka_exception-*
     * headers instead. Look for both.
     */
    private static Header find(ConsumerRecord<String, byte[]> r, String header) {
        Header h = r.headers().lastHeader(header);
        if (h == null && header.startsWith("kafka_dlt-")) {
            h = r.headers().lastHeader("kafka_" + header.substring("kafka_dlt-".length()));
        }
        return h;
    }

    private static String text(ConsumerRecord<String, byte[]> r, String header) {
        Header h = find(r, header);
        return h == null || h.value() == null ? "?" : new String(h.value(), StandardCharsets.UTF_8);
    }

    private static String intHeader(ConsumerRecord<String, byte[]> r, String header) {
        Header h = find(r, header);
        return h == null || h.value() == null || h.value().length != 4 ? "?" : String.valueOf(ByteBuffer.wrap(h.value()).getInt());
    }

    private static String longHeader(ConsumerRecord<String, byte[]> r, String header) {
        Header h = find(r, header);
        return h == null || h.value() == null || h.value().length != 8 ? "?" : String.valueOf(ByteBuffer.wrap(h.value()).getLong());
    }

    private static String simpleName(String className) {
        return className.substring(className.lastIndexOf('.') + 1);
    }

    /** Spring puts "Listener method '...' threw exception; " in front of the real message. */
    private static String message(String message) {
        int cut = message.indexOf("threw exception; ");
        String shown = cut < 0 ? message : message.substring(cut + "threw exception; ".length());
        return shown.length() <= 100 ? shown : shown.substring(0, 97) + "...";
    }

    /** The last "Caused by:" line of a stack trace, without the package names. */
    private static String rootCause(String stackTrace) {
        String root = null;
        for (String line : stackTrace.lines().toList()) {
            if (line.startsWith("Caused by: ")) {
                root = line.substring("Caused by: ".length());
            }
        }
        if (root == null) {
            return null;
        }
        int colon = root.indexOf(':');
        String className = colon < 0 ? root : root.substring(0, colon);
        return simpleName(className) + (colon < 0 ? "" : root.substring(colon));
    }

    private static String time(long epochMillis) {
        return LocalTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneId.systemDefault()).format(TIME);
    }

    private Inspect() {
    }
}
