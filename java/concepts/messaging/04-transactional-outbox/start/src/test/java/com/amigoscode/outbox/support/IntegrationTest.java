package com.amigoscode.outbox.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.outbox.billing.BillingListener;
import com.amigoscode.outbox.demo.TopicReader;
import com.amigoscode.outbox.demo.TopicReader.Seen;
import com.amigoscode.outbox.fault.CrashSwitch;
import com.amigoscode.outbox.fault.KafkaOutage;
import com.amigoscode.outbox.naive.AfterCommitOrderService;
import com.amigoscode.outbox.naive.DualWriteOrderService;
import com.amigoscode.outbox.naive.KafkaTransactionOrderService;
import com.amigoscode.outbox.order.Order;
import com.amigoscode.outbox.order.OrderService;
import com.amigoscode.outbox.order.OrderTopic;
import com.amigoscode.outbox.outbox.Outbox;
import com.amigoscode.outbox.outbox.OutboxCleanup;
import com.amigoscode.outbox.outbox.OutboxRelay;
import com.amigoscode.outbox.outbox.OutboxRelays;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They run the real application against a real Kafka broker (the
 * official apache/kafka image, KRaft mode) and a real Postgres, both started by Testcontainers.
 * Docker must be running. One broker and one database are shared by every test class.
 *
 * <p>The background relay does not run here: every test calls {@link OutboxRelay#publishBatch()}
 * itself, so it decides exactly when a row is published. The outbox is emptied before each test,
 * and every test uses order ids and a product of its own, so leftovers of another test never count.
 * The producer gives up on a record after 2 seconds, so the tests where Kafka is down fail fast.
 */
@SpringBootTest(properties = {
        "spring.main.banner-mode=off",
        "outbox.relay.auto-startup=false",
        "spring.kafka.producer.properties.max.block.ms=1000",
        "spring.kafka.producer.properties.delivery.timeout.ms=2000",
        "spring.kafka.producer.properties.request.timeout.ms=1000"})
public abstract class IntegrationTest {

    public static final KafkaContainer KAFKA = new KafkaContainer("apache/kafka:4.1.1");
    public static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        Startables.deepStart(KAFKA, POSTGRES).join();
    }

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        registry.add("spring.kafka.bootstrap-servers", KAFKA::getBootstrapServers);
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    protected OrderService orderService;

    @Autowired
    protected DualWriteOrderService dualWrite;

    @Autowired
    protected AfterCommitOrderService afterCommit;

    @Autowired
    protected KafkaTransactionOrderService kafkaTransaction;

    @Autowired
    protected Outbox outbox;

    @Autowired
    protected OutboxRelays relays;

    @Autowired
    protected OutboxCleanup cleanup;

    @Autowired
    protected CrashSwitch crashes;

    @Autowired
    protected BillingListener billing;

    @Autowired
    protected KafkaOutage outage;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactionManager;

    protected TransactionTemplate tx;
    protected Admin admin;
    /** The product this test sells. It starts with 100 in stock. */
    protected String sku;

    @BeforeEach
    void freshStart() {
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
        tx = new TransactionTemplate(transactionManager);
        crashes.reset();
        jdbc.update("delete from outbox");
        sku = "sku-" + UUID.randomUUID().toString().substring(0, 8);
        jdbc.update("insert into stock (sku, available) values (?, 100)", sku);
    }

    @AfterEach
    void letEveryoneGo() {
        crashes.reset();
        if (outage.isActive()) {
            outage.end();
        }
        admin.close();
    }

    // ------------------------------------------------------------------ orders

    /** {@code count} order ids that no other test uses, for example t3-3f9a1c-007. */
    protected static List<String> newOrderIds(String prefix, int count) {
        String run = UUID.randomUUID().toString().substring(0, 6);
        List<String> ids = new ArrayList<>();
        for (int i = 1; i <= count; i++) {
            ids.add(String.format("%s-%s-%03d", prefix, run, i));
        }
        return ids;
    }

    protected Order order(String id) {
        return new Order(id, sku, 1);
    }

    protected void stockIs(int available) {
        jdbc.update("update stock set available = ? where sku = ?", available, sku);
    }

    protected int ordersSaved(Collection<String> orderIds) {
        return jdbc.queryForObject("select count(*) from orders where id = any(?)", Integer.class, (Object) orderIds.toArray(String[]::new));
    }

    protected int unsentRows(Collection<String> orderIds) {
        return jdbc.queryForObject("select count(*) from outbox where sent_at is null and aggregate_id = any(?)", Integer.class,
                (Object) orderIds.toArray(String[]::new));
    }

    protected int invoices(String orderId) {
        return jdbc.queryForObject("select count(*) from invoice where order_id = ?", Integer.class, orderId);
    }

    // ------------------------------------------------------------------ Kafka

    /**
     * What a read_committed consumer finds on the orders topic for these orders, in partition and
     * offset order. Records of aborted Kafka transactions are not included.
     */
    protected List<Seen> onTopic(Collection<String> orderIds) {
        return onTopic(orderIds, "read_committed");
    }

    protected List<Seen> onTopic(Collection<String> orderIds, String isolation) {
        Set<String> ids = Set.copyOf(orderIds);
        return TopicReader.readAll(KAFKA.getBootstrapServers(), OrderTopic.NAME, isolation).stream()
                .filter(seen -> ids.contains(seen.event().orderId()))
                .toList();
    }

    /** Runs the relay until the outbox has nothing left for it, and returns how many rows it published. */
    protected int drain(OutboxRelay relay) {
        int total = 0;
        for (int published = relay.publishBatch(); published > 0; published = relay.publishBatch()) {
            total += published;
        }
        return total;
    }

    /** Waits until billing has handled {@code count} records of this order, duplicates included. */
    protected void awaitBillingHandled(String orderId, int count) {
        await().atMost(Duration.ofSeconds(30)).until(() -> billing.handled(orderId) >= count);
    }
}
