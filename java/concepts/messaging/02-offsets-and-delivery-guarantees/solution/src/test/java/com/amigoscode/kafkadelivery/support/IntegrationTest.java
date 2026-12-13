package com.amigoscode.kafkadelivery.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkadelivery.lag.ConsumerLag;
import com.amigoscode.kafkadelivery.payment.PaymentPublisher;
import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import com.amigoscode.kafkadelivery.wallet.CrashSimulator;
import com.amigoscode.kafkadelivery.wallet.WalletListener;
import com.amigoscode.kafkadelivery.wallet.Wallets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.lifecycle.Startables;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They run the real application against a real Kafka broker (the
 * official apache/kafka image, KRaft mode) and a real Postgres, both started by Testcontainers.
 * Docker must be running. One broker and one database are shared by every test class.
 *
 * <p>The wallet consumer does not start on its own here: every test starts it when its payments
 * are on the topic, crashes it with CrashSimulator, and restarts it. Before each test the group
 * "wallet" is moved to the end of the topic, so a test only ever sees its own payments, and every
 * test uses wallet ids of its own.
 */
@SpringBootTest(properties = {"spring.main.banner-mode=off", "wallet.auto-startup=false", "wallet.fraud-check-ms=0"})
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

    /** Where one published payment landed. */
    public record Placement(PaymentReceived payment, int partition, long offset) {
    }

    @Autowired
    protected PaymentPublisher publisher;

    @Autowired
    protected Wallets wallets;

    @Autowired
    protected CrashSimulator crashes;

    @Autowired
    protected KafkaListenerEndpointRegistry registry;

    @Autowired
    protected KafkaTemplate<String, String> kafka;

    @Autowired
    protected JdbcTemplate jdbc;

    protected Admin admin;

    @BeforeEach
    void freshStart() {
        admin = Admin.create(Map.of(AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, KAFKA.getBootstrapServers()));
        crashes.reset();
        stop(walletConsumer());
        moveGroupToTheEnd(WalletListener.GROUP, PaymentTopic.NAME);
    }

    @AfterEach
    void letEveryoneGo() {
        crashes.reset();
        stop(walletConsumer());
        admin.close();
    }

    protected MessageListenerContainer walletConsumer() {
        return registry.getListenerContainer(WalletListener.ID);
    }

    // ------------------------------------------------------------------ payments

    /**
     * {@code count} payments spread over 5 wallets that no other test uses, for example
     * t2-3f9a1c-w1. Amounts are 5.00, 10.00, 15.00 and 20.00 in turn.
     */
    protected static List<PaymentReceived> newPayments(String prefix, int count) {
        String run = UUID.randomUUID().toString().substring(0, 6);
        List<PaymentReceived> payments = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            payments.add(PaymentReceived.create(prefix + "-" + run + "-w" + (i % 5 + 1), (i % 4 + 1) * 500L));
        }
        return payments;
    }

    protected List<Placement> publishAll(List<PaymentReceived> payments) {
        List<java.util.concurrent.CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        payments.forEach(payment -> sends.add(publisher.publish(payment)));
        List<Placement> placements = new ArrayList<>();
        for (int i = 0; i < sends.size(); i++) {
            try {
                SendResult<String, String> result = sends.get(i).get(30, TimeUnit.SECONDS);
                placements.add(new Placement(payments.get(i), result.getRecordMetadata().partition(), result.getRecordMetadata().offset()));
            } catch (Exception e) {
                throw new IllegalStateException("Could not publish: " + e.getMessage(), e);
            }
        }
        return placements;
    }

    /** What every wallet should hold if each payment is credited exactly once. */
    protected static Map<String, Long> expectedBalances(List<PaymentReceived> payments) {
        Map<String, Long> expected = new HashMap<>();
        payments.forEach(p -> expected.merge(p.walletId(), p.amountCents(), Long::sum));
        return expected;
    }

    protected Map<String, Long> balances(List<PaymentReceived> payments) {
        Map<String, Long> balances = new HashMap<>();
        payments.forEach(p -> balances.put(p.walletId(), wallets.balanceCents(p.walletId())));
        return balances;
    }

    protected int statementLines(List<PaymentReceived> payments) {
        return payments.stream().map(PaymentReceived::walletId).distinct().mapToInt(wallets::statementLines).sum();
    }

    /** How many of these payments have at least one statement line. */
    protected long credited(List<PaymentReceived> payments) {
        return payments.stream().filter(p -> {
            Integer lines = jdbc.queryForObject("select count(*) from statement_line where event_id = ?", Integer.class, p.eventId());
            return lines != null && lines > 0;
        }).count();
    }

    // ------------------------------------------------------------------ the consumer

    protected static void start(MessageListenerContainer container) {
        container.start();
    }

    protected static void stop(MessageListenerContainer container) {
        if (container.isRunning()) {
            container.stop();
        }
        await().atMost(Duration.ofSeconds(30)).until(() -> !container.isRunning());
    }

    /** Waits until CrashSimulator has crashed the consumer {@code times} times and the container has stopped. */
    protected void awaitCrash(MessageListenerContainer container, int times) {
        await().atMost(Duration.ofSeconds(60)).until(() -> crashes.crashes() >= times && !container.isRunning());
    }

    /**
     * What happened in one crash-and-restart run.
     *
     * @param committedBefore    sum of the group's committed offsets before the run
     * @param committedAtCrash   the same, right after the crash, before the restart
     * @param end                sum of the end offsets once every payment is on the topic
     * @param deliveredAtCrash   the payments the listener had handled when it crashed, in order
     * @param crashedOn          the payment the consumer crashed right after
     */
    public record CrashRun(List<PaymentReceived> payments, long committedBefore, long committedAtCrash, long end,
                           List<CrashSimulator.Delivery> deliveredAtCrash, CrashSimulator.Delivery crashedOn) {
    }

    /**
     * Publishes the payments while the wallet consumer is stopped, starts it, lets CrashSimulator
     * crash it after {@code crashAfter} payments, then starts it again and waits until the group
     * has committed everything (lag 0) and nothing more arrives.
     */
    protected CrashRun crashAndRestart(List<PaymentReceived> payments, int crashAfter) {
        return crashAndRestart(walletConsumer(), payments, crashAfter);
    }

    /** The same, with any consumer in group "wallet", for example the commit-first copy of Task 1. */
    protected CrashRun crashAndRestart(MessageListenerContainer consumer, List<PaymentReceived> payments, int crashAfter) {
        long committedBefore = committedTotal(WalletListener.GROUP, PaymentTopic.NAME);
        publishAll(payments);
        long end = endTotal(PaymentTopic.NAME);

        crashes.crashAfter(crashAfter);
        start(consumer);
        awaitCrash(consumer, 1);
        List<CrashSimulator.Delivery> atCrash = crashes.deliveries();
        long committedAtCrash = committedTotal(WalletListener.GROUP, PaymentTopic.NAME);

        start(consumer);
        awaitSettled(payments);
        return new CrashRun(payments, committedBefore, committedAtCrash, end, atCrash, atCrash.getLast());
    }

    /**
     * Waits until the group has committed up to the end of the topic, and the listener has handled
     * every payment that a committed offset says it should have. Lost payments never arrive, so
     * this waits for the commit, then for the delivery count to stop changing between two checks
     * of the listener's own counter (not a timing assertion: the result is asserted afterwards).
     */
    protected void awaitSettled(List<PaymentReceived> payments) {
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(200))
                .until(() -> lag(WalletListener.GROUP, PaymentTopic.NAME) == 0);
        int[] last = {-1};
        await().atMost(Duration.ofSeconds(60)).pollInterval(Duration.ofMillis(500)).until(() -> {
            int now = crashes.deliveries().size();
            boolean stable = now == last[0];
            last[0] = now;
            return stable;
        });
    }

    // ------------------------------------------------------------------ offsets

    protected Map<TopicPartition, Long> endOffsets(String topic) {
        try {
            Map<TopicPartition, OffsetSpec> latest = new HashMap<>();
            for (int p = 0; p < partitionsOf(topic); p++) {
                latest.put(new TopicPartition(topic, p), OffsetSpec.latest());
            }
            Map<TopicPartition, Long> ends = new HashMap<>();
            admin.listOffsets(latest).all().get().forEach((tp, info) -> ends.put(tp, info.offset()));
            return ends;
        } catch (InterruptedException | ExecutionException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The sum over all partitions of the group's committed offsets (0 for a partition with none). */
    protected long committedTotal(String group, String topic) {
        return ConsumerLag.of(admin, group, topic).stream().mapToLong(l -> l.committed() == null ? 0 : l.committed()).sum();
    }

    protected long endTotal(String topic) {
        return endOffsets(topic).values().stream().mapToLong(Long::longValue).sum();
    }

    protected long lag(String group, String topic) {
        return ConsumerLag.total(ConsumerLag.of(admin, group, topic));
    }

    /** Sets the group's committed offsets to the end of the topic. Only works while the group has no members. */
    protected void moveGroupToTheEnd(String group, String topic) {
        Map<TopicPartition, OffsetAndMetadata> ends = new HashMap<>();
        endOffsets(topic).forEach((tp, end) -> ends.put(tp, new OffsetAndMetadata(end)));
        await().atMost(Duration.ofSeconds(60)).ignoreExceptions()
                .until(() -> {
                    admin.alterConsumerGroupOffsets(group, ends).all().get();
                    return true;
                });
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
}
