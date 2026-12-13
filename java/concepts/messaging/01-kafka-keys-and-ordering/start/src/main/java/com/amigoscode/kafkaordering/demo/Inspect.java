package com.amigoscode.kafkaordering.demo;

import com.amigoscode.kafkaordering.lag.ConsumerLag;
import com.amigoscode.kafkaordering.order.OrderTopic;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.DescribeClusterResult;
import org.apache.kafka.clients.admin.GroupListing;
import org.apache.kafka.clients.admin.ListGroupsOptions;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.admin.ProducerState;
import org.apache.kafka.clients.admin.TopicDescription;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.internals.BuiltInPartitioner;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.StringDeserializer;

/**
 * Shows what the broker knows right now, through the AdminClient: topics, partitions and their
 * leaders and offsets, consumer groups with their members and assigned partitions, the lag of every
 * group, and the idempotent producers writing to the orders topic. Run it with ./inspect (or
 * .\inspect on Windows), ideally in a second terminal while ./demo --pause is running.
 */
public final class Inspect {

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        String order = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--watch")) {
                watch = true;
            } else if (args[i].equals("--order") && i + 1 < args.length) {
                order = args[++i];
            } else {
                System.out.println("Usage: ./inspect [--watch] [--order <order id>]     (Windows: .\\inspect ...)");
                System.out.println();
                System.out.println("  --watch          refresh every 2 seconds for one minute (Ctrl+C to stop)");
                System.out.println("  --order <id>     also find every event of one order in the orders topic, for example order-0042");
                return;
            }
        }
        Kafka.quietLogging();
        if (!Kafka.isUp()) {
            return;
        }
        try (Admin admin = Kafka.admin()) {
            int rounds = watch ? 30 : 1;
            for (int round = 0; round < rounds; round++) {
                snapshot(admin);
                if (round < rounds - 1) {
                    Thread.sleep(2000);
                }
            }
            if (order != null) {
                findOrder(admin, order);
            }
        }
    }

    private static void snapshot(Admin admin) throws Exception {
        DescribeClusterResult cluster = admin.describeCluster();
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                + "  Kafka at " + Kafka.BOOTSTRAP + "  cluster " + cluster.clusterId().get()
                + "  brokers: " + cluster.nodes().get().size() + " ====");

        Set<String> topics = new TreeSet<>(admin.listTopics().names().get());
        Map<String, TopicDescription> descriptions = topics.isEmpty() ? Map.of() : admin.describeTopics(topics).allTopicNames().get();
        printTopics(admin, descriptions);

        List<String> groups = admin.listGroups(ListGroupsOptions.forConsumerGroups()).all().get().stream()
                .map(GroupListing::groupId).sorted().toList();
        Map<String, ConsumerGroupDescription> groupDescriptions =
                groups.isEmpty() ? Map.of() : new TreeMap<>(admin.describeConsumerGroups(groups).all().get());
        printGroups(groupDescriptions);
        printLag(admin, groupDescriptions.keySet(), descriptions.keySet());
        if (descriptions.containsKey(OrderTopic.NAME)) {
            printProducers(admin, descriptions.get(OrderTopic.NAME));
        }
    }

    private static void printTopics(Admin admin, Map<String, TopicDescription> descriptions) throws Exception {
        System.out.println();
        System.out.println("TOPICS AND PARTITIONS (end offset = where the next record will be written)");
        if (descriptions.isEmpty()) {
            System.out.println("  none yet. Run ./demo first.");
            return;
        }
        Map<TopicPartition, OffsetSpec> earliest = new HashMap<>();
        Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
        descriptions.values().forEach(t -> t.partitions().forEach(p -> {
            earliest.put(new TopicPartition(t.name(), p.partition()), OffsetSpec.earliest());
            latest.put(new TopicPartition(t.name(), p.partition()), OffsetSpec.latest());
        }));
        var starts = admin.listOffsets(earliest).all().get();
        var ends = admin.listOffsets(latest).all().get();

        List<String[]> rows = Kafka.table("topic", "partition", "leader", "replicas", "first offset", "end offset", "records");
        for (TopicDescription topic : new TreeMap<>(descriptions).values()) {
            topic.partitions().stream().sorted(Comparator.comparingInt(p -> p.partition())).forEach(p -> {
                TopicPartition tp = new TopicPartition(topic.name(), p.partition());
                long start = starts.get(tp).offset();
                long end = ends.get(tp).offset();
                rows.add(new String[] {topic.name(), String.valueOf(p.partition()),
                        p.leader() == null ? "none" : "broker " + p.leader().id(),
                        String.valueOf(p.replicas().size()), String.valueOf(start), String.valueOf(end), String.valueOf(end - start)});
            });
        }
        Kafka.printTable(rows);
    }

    private static void printGroups(Map<String, ConsumerGroupDescription> groups) {
        System.out.println();
        System.out.println("CONSUMER GROUPS");
        if (groups.isEmpty()) {
            System.out.println("  none yet. A group appears when its first consumer joins or commits an offset.");
            return;
        }
        List<String[]> rows = Kafka.table("group", "state", "members", "assignor");
        groups.values().forEach(g -> rows.add(new String[] {g.groupId(), String.valueOf(g.groupState()),
                String.valueOf(g.members().size()), g.partitionAssignor() == null || g.partitionAssignor().isEmpty() ? "-" : g.partitionAssignor()}));
        Kafka.printTable(rows);

        System.out.println();
        System.out.println("MEMBERS AND THEIR PARTITIONS (each partition belongs to one member of a group)");
        List<String[]> members = Kafka.table("group", "member (client id)", "host", "partitions");
        for (ConsumerGroupDescription group : groups.values()) {
            group.members().stream().sorted(Comparator.comparing(MemberDescription::clientId)).forEach(m -> {
                Set<TopicPartition> assigned = m.assignment().topicPartitions();
                String partitions = assigned.isEmpty() ? "none (idle)" : assigned.stream()
                        .sorted(Comparator.comparing(TopicPartition::topic).thenComparingInt(TopicPartition::partition))
                        .map(TopicPartition::toString).collect(Collectors.joining(", "));
                members.add(new String[] {group.groupId(), m.clientId(), m.host(), partitions});
            });
        }
        if (members.size() == 1) {
            System.out.println("  none. No consumer is running. Start ./demo --pause in another terminal to see them.");
        } else {
            Kafka.printTable(members);
        }
    }

    private static void printLag(Admin admin, Collection<String> groups, Set<String> topics) throws Exception {
        System.out.println();
        System.out.println("LAG (end offset - committed offset = records the group has not processed yet)");
        List<String[]> rows = Kafka.table("group", "partition", "committed offset", "end offset", "lag");
        for (String group : groups) {
            Set<String> groupTopics = new TreeSet<>();
            admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get().keySet()
                    .forEach(tp -> groupTopics.add(tp.topic()));
            for (String topic : groupTopics) {
                if (!topics.contains(topic)) {
                    continue;
                }
                long total = 0;
                for (ConsumerLag.PartitionLag lag : ConsumerLag.of(admin, group, topic)) {
                    rows.add(new String[] {group, lag.partition().toString(),
                            lag.committed() == null ? "-" : String.valueOf(lag.committed()),
                            String.valueOf(lag.end()), String.valueOf(lag.lag())});
                    total += lag.lag();
                }
                rows.add(new String[] {group, topic + " total", "", "", String.valueOf(total)});
            }
        }
        if (rows.size() == 1) {
            System.out.println("  no committed offsets yet.");
        } else {
            Kafka.printTable(rows);
        }
    }

    private static void printProducers(Admin admin, TopicDescription topic) throws Exception {
        System.out.println();
        System.out.println("IDEMPOTENT PRODUCERS WRITING TO " + topic.name() + " (the broker tracks each one by producer id)");
        List<TopicPartition> partitions = topic.partitions().stream()
                .map(p -> new TopicPartition(topic.name(), p.partition())).toList();
        var result = admin.describeProducers(partitions);
        List<String[]> rows = Kafka.table("partition", "producer id", "epoch", "last sequence");
        for (TopicPartition partition : partitions) {
            for (ProducerState state : result.partitionResult(partition).get().activeProducers()) {
                rows.add(new String[] {partition.toString(), String.valueOf(state.producerId()),
                        String.valueOf(state.producerEpoch()), String.valueOf(state.lastSequence())});
            }
        }
        if (rows.size() == 1) {
            System.out.println("  none. A producer with enable.idempotence=false has no producer id, so it does not show up here.");
        } else {
            Kafka.printTable(rows);
        }
    }

    /** Reads the whole orders topic (without joining a consumer group) and prints every event of one order. */
    private static void findOrder(Admin admin, String orderId) throws Exception {
        TopicDescription topic = admin.describeTopics(List.of(OrderTopic.NAME)).allTopicNames().get().get(OrderTopic.NAME);
        List<TopicPartition> partitions = topic.partitions().stream()
                .map(p -> new TopicPartition(OrderTopic.NAME, p.partition())).toList();
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, Kafka.BOOTSTRAP,
                ConsumerConfig.CLIENT_ID_CONFIG, "inspect",
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class);
        List<String[]> rows = Kafka.table("time", "partition", "offset", "key", "value");
        try (KafkaConsumer<String, String> consumer = new KafkaConsumer<>(config)) {
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            long deadline = System.nanoTime() + Duration.ofSeconds(30).toNanos();
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp)) && System.nanoTime() < deadline) {
                for (ConsumerRecord<String, String> record : consumer.poll(Duration.ofMillis(500))) {
                    if (orderId.equals(record.key()) || record.value().startsWith(orderId + ":")) {
                        found.add(record);
                    }
                }
            }
            DateTimeFormatter time = DateTimeFormatter.ofPattern("HH:mm:ss.SSS");
            found.stream().sorted(Comparator.comparingLong((ConsumerRecord<String, String> r) -> r.timestamp())
                            .thenComparingInt(ConsumerRecord::partition).thenComparingLong(ConsumerRecord::offset))
                    .forEach(r -> rows.add(new String[] {
                            LocalTime.ofInstant(java.time.Instant.ofEpochMilli(r.timestamp()), java.time.ZoneId.systemDefault()).format(time),
                            String.valueOf(r.partition()), String.valueOf(r.offset()),
                            r.key() == null ? "null" : r.key(), r.value()}));
        }
        System.out.println();
        System.out.println("EVENTS OF " + orderId + " IN " + OrderTopic.NAME + " (every ./demo run publishes it again; time tells the runs apart)");
        if (rows.size() == 1) {
            System.out.println("  none found.");
        } else {
            Kafka.printTable(rows);
        }
        int byKey = BuiltInPartitioner.partitionForKey(orderId.getBytes(StandardCharsets.UTF_8), partitions.size());
        System.out.println();
        System.out.println("  A record with key \"" + orderId + "\" goes to partition " + byKey
                + ": murmur2(key) % " + partitions.size() + " partitions.");
    }

    private Inspect() {
    }
}
