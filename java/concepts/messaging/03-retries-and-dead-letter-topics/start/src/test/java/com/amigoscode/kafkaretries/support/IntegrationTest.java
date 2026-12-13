package com.amigoscode.kafkaretries.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaretries.email.SimulatedEmailGateway;
import com.amigoscode.kafkaretries.fulfilment.FulfilmentListener;
import com.amigoscode.kafkaretries.fulfilment.FulfilmentLog;
import com.amigoscode.kafkaretries.fulfilment.SimulatedWarehouse;
import com.amigoscode.kafkaretries.lag.ConsumerLag;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderEventPublisher;
import com.amigoscode.kafkaretries.order.OrderTopics;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.serialization.ByteArrayDeserializer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListener;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for the *IT tests that run the real application against a real Kafka broker (the
 * official apache/kafka image, KRaft mode) started by Testcontainers. Docker must be running. One
 * broker is shared by every test class.
 *
 * Every test uses order ids of its own, so events left over from another test never get counted.
 * Back-offs are a few milliseconds: the tests count attempts, they never measure time.
 */
@SpringBootTest(properties = {"spring.main.banner-mode=off",
        "fulfilment.retry.backoff-ms=20", "emails.retry-delay-ms=20"})
public abstract class IntegrationTest {

    public static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @Autowired
    protected OrderEventPublisher publisher;

    @Autowired
    protected KafkaTemplate<String, Object> kafka;

    @Autowired
    protected FulfilmentLog fulfilment;

    @Autowired
    protected SimulatedWarehouse warehouse;

    @Autowired
    protected SimulatedEmailGateway emails;

    @Autowired
    protected KafkaListenerEndpointRegistry registry;

    @Autowired
    protected FulfilmentListener fulfilmentListener;

    @Autowired
    protected ConcurrentKafkaListenerContainerFactory<String, OrderEvent> kafkaListenerContainerFactory;

    protected Admin admin;

    private final List<MessageListenerContainer> started = new ArrayList<>();

    @BeforeEach
    void setUp() {
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
    }

    @AfterEach
    void tearDown() {
        // A container stuck on a record nobody can read spins until it is stopped.
        started.forEach(MessageListenerContainer::stop);
        started.clear();
        admin.close();
    }

    /** A topic of its own, so a record nobody can read never blocks the orders topic for other tests. */
    protected String newTopic(String prefix, int partitions) {
        String topic = prefix + "-" + UUID.randomUUID().toString().substring(0, 6);
        createTopic(topic, partitions);
        return topic;
    }

    /**
     * A topic of its own with one partition, and its dead letter topic next to it ("-dlt"): the
     * application's error handler may send a dead letter there once Task 3 is done.
     */
    protected String newTopicWithDeadLetters(String prefix) {
        String topic = newTopic(prefix, 1);
        createTopic(topic + "-dlt", 1);
        return topic;
    }

    /**
     * Reads a topic of its own with the application's settings: the container factory Spring Boot
     * built from application.properties (deserializer, error handler) and the real FulfilmentListener.
     */
    protected MessageListenerContainer startFulfilment(String topic) {
        ConcurrentMessageListenerContainer<String, OrderEvent> container = kafkaListenerContainerFactory.createContainer(topic);
        container.getContainerProperties().setGroupId(topic + "-fulfilment");
        container.setupMessageListener((MessageListener<String, OrderEvent>) fulfilmentListener::on);
        return start(container);
    }

    /** Starts a container and stops it after the test. */
    protected MessageListenerContainer start(MessageListenerContainer container) {
        started.add(container);
        container.start();
        return container;
    }

    /** Sends a record to a partition of any topic and waits for the broker to confirm it. */
    protected Placement send(String topic, int partition, String key, Object value) {
        return placement(kafka.send(topic, partition, key, value));
    }

    /** JSON from a producer that changed its format: OrderEventDeserializer cannot read it. */
    protected static byte[] malformed(String orderId) {
        return ("{\"orderId\":\"" + orderId + "\",\"sku\":\"SKU-7\",\"qty\":1}").getBytes(StandardCharsets.UTF_8);
    }

    /** {@code count} order ids that no other test uses, for example t3-3f9a1c-007. */
    protected static List<String> newOrderIds(String prefix, int count) {
        String run = UUID.randomUUID().toString().substring(0, 6);
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add(String.format("%s-%s-%03d", prefix, run, i));
        }
        return ids;
    }

    /** Where one published record landed. */
    public record Placement(String key, int partition, long offset) {
    }

    /** Sends a record to one partition of orders and waits for the broker to confirm it. */
    protected Placement send(int partition, String key, Object value) {
        return placement(kafka.send(OrderTopics.ORDERS, partition, key, value));
    }

    protected Placement sendPlaced(int partition, String orderId) {
        return send(partition, orderId, OrderEvent.placed(orderId, "SKU-7", 1));
    }

    protected Placement sendPlaced(String topic, int partition, String orderId) {
        return send(topic, partition, orderId, OrderEvent.placed(orderId, "SKU-7", 1));
    }

    protected static Placement placement(CompletableFuture<SendResult<String, Object>> send) {
        try {
            SendResult<String, Object> result = send.get(30, TimeUnit.SECONDS);
            return new Placement(result.getProducerRecord().key(), result.getRecordMetadata().partition(),
                    result.getRecordMetadata().offset());
        } catch (Exception e) {
            throw new IllegalStateException("Could not publish: " + e.getMessage(), e);
        }
    }

    /** Waits until fulfilment has finished {@code count} events of these orders. */
    protected void awaitFulfilled(List<String> orderIds, int count) {
        await(count + " event(s) of " + orderIds + " fulfilled").atMost(Duration.ofSeconds(30))
                .until(() -> fulfilment.doneCount(orderIds) >= count);
    }

    /** Lag of a consumer group on one partition. {@code committed()} is null until the group commits there. */
    protected ConsumerLag.PartitionLag lag(String group, String topic, int partition) {
        return ConsumerLag.of(admin, group, topic).get(partition);
    }

    protected ConsumerLag.PartitionLag fulfilmentLag(int partition) {
        return lag(FulfilmentListener.GROUP, OrderTopics.ORDERS, partition);
    }

    protected boolean topicExists(String topic) {
        try {
            return admin.listTopics().names().get().contains(topic);
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    protected int partitionsOf(String topic) {
        try {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    protected void createTopic(String topic, int partitions) {
        try {
            admin.createTopics(List.of(new NewTopic(topic, partitions, (short) 1))).all().get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Every record in a topic right now whose key is one of these, read without joining a consumer group. */
    protected List<ConsumerRecord<String, byte[]>> readTopic(String topic, List<String> keys) {
        List<ConsumerRecord<String, byte[]>> found = new ArrayList<>();
        if (!topicExists(topic)) {
            return found;
        }
        Map<String, Object> config = Map.of(
                ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers(),
                ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class,
                ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, ByteArrayDeserializer.class);
        try (KafkaConsumer<String, byte[]> consumer = new KafkaConsumer<>(config)) {
            List<TopicPartition> partitions = consumer.partitionsFor(topic).stream()
                    .map(p -> new TopicPartition(topic, p.partition())).toList();
            consumer.assign(partitions);
            consumer.seekToBeginning(partitions);
            Map<TopicPartition, Long> ends = consumer.endOffsets(partitions);
            while (partitions.stream().anyMatch(tp -> consumer.position(tp) < ends.get(tp))) {
                for (ConsumerRecord<String, byte[]> record : consumer.poll(Duration.ofMillis(200))) {
                    if (keys.contains(record.key())) {
                        found.add(record);
                    }
                }
            }
        }
        return found;
    }

    /** Waits until a topic holds {@code count} records with these keys, and returns them. */
    protected List<ConsumerRecord<String, byte[]>> awaitInTopic(String topic, List<String> keys, int count) {
        await(count + " record(s) with key " + keys + " in " + topic).atMost(Duration.ofSeconds(20))
                .until(() -> readTopic(topic, keys).size() >= count);
        return readTopic(topic, keys);
    }

    protected static String header(ConsumerRecord<String, byte[]> record, String name) {
        var header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
