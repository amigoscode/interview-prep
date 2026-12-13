package com.amigoscode.kafkaordering.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkaordering.lag.ConsumerLag;
import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.order.OrderEventPublisher;
import com.amigoscode.kafkaordering.order.OrderTopic;
import com.amigoscode.kafkaordering.shipping.OrderTracker;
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
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;

/**
 * Base class for the *IT tests. They run the real application against a real Kafka broker (the
 * official apache/kafka image, KRaft mode) started by Testcontainers. Docker must be running. One
 * broker is shared by every test class.
 *
 * Every test uses order ids of its own, so events left over from another test never get counted.
 */
@SpringBootTest(properties = {"spring.main.banner-mode=off", "shipping.handling-ms=0", "notifications.email-ms=0"})
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

    public static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");

    static {
        KAFKA.start();
    }

    @DynamicPropertySource
    static void kafka(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        @Primary
        ControllableWarehouse controllableWarehouse() {
            return new ControllableWarehouse();
        }

        @Bean
        @Primary
        ControllableEmailGateway controllableEmailGateway() {
            return new ControllableEmailGateway();
        }
    }

    /** Where one published event landed. */
    public record Placement(String orderId, EventType type, String key, int partition, long offset) {
    }

    @Autowired
    protected OrderEventPublisher publisher;

    @Autowired
    protected OrderTracker tracker;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    @Autowired
    protected ProducerFactory<String, String> producerFactory;

    @Autowired
    protected KafkaListenerEndpointRegistry registry;

    @Autowired
    protected ControllableWarehouse warehouse;

    @Autowired
    protected ControllableEmailGateway emails;

    protected Admin admin;

    @BeforeEach
    void setUp() {
        warehouse.reset();
        emails.reset();
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
    }

    @AfterEach
    void letEveryoneGo() {
        warehouse.release();
        emails.reset();
        admin.close();
    }

    /** {@code count} order ids that no other test uses, for example t2-3f9a1c-007. */
    protected static List<String> newOrderIds(String prefix, int count) {
        String run = UUID.randomUUID().toString().substring(0, 6);
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add(String.format("%s-%s-%03d", prefix, run, i));
        }
        return ids;
    }

    protected static final List<EventType> SHIPPED_ORDER = List.of(EventType.CREATED, EventType.PAID, EventType.SHIPPED);

    /** Publishes CREATED, PAID, SHIPPED for each order, one order after the other, and says where each event went. */
    protected List<Placement> publishAll(List<String> orderIds, boolean withKey) {
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        for (String orderId : orderIds) {
            for (EventType type : SHIPPED_ORDER) {
                OrderEvent event = new OrderEvent(orderId, type);
                sends.add(withKey ? publisher.publish(event) : publisher.publishWithoutKey(event));
            }
        }
        return sends.stream().map(IntegrationTest::placement).toList();
    }

    protected static Placement placement(CompletableFuture<SendResult<String, String>> send) {
        try {
            SendResult<String, String> result = send.get(30, TimeUnit.SECONDS);
            OrderEvent event = OrderEvent.parse(result.getProducerRecord().value());
            return new Placement(event.orderId(), event.type(), result.getProducerRecord().key(),
                    result.getRecordMetadata().partition(), result.getRecordMetadata().offset());
        } catch (Exception e) {
            throw new IllegalStateException("Could not publish: " + e.getMessage(), e);
        }
    }

    /** Waits until the shipping consumer has received {@code count} events of these orders. */
    protected void awaitShippingReceived(List<String> orderIds, int count) {
        await().atMost(Duration.ofSeconds(30))
                .until(() -> tracker.receivedCount(orderIds) >= count);
    }

    protected int partitionsOf(String topic) {
        try {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    protected int orderPartitions() {
        return partitionsOf(OrderTopic.NAME);
    }

    protected void createTopic(String topic, int partitions) {
        try {
            admin.createTopics(List.of(new NewTopic(topic, partitions, (short) 1))).all().get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    protected ConsumerLag.PartitionLag lag(String group, int partition) {
        return ConsumerLag.of(admin, group, OrderTopic.NAME).get(partition);
    }
}
