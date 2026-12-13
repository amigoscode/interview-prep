package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkadelivery.lag.ConsumerLag;
import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import com.amigoscode.kafkadelivery.wallet.CrashSimulator.Delivery;
import com.amigoscode.kafkadelivery.wallet.WalletListener;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;

/**
 * Two wallet consumers in group "wallet" (the real WalletListener with concurrency 2). 20 payments
 * go to partition 0. The consumer that owns it credits 5 and then freezes for longer than
 * max.poll.interval.ms (3 seconds here). Kafka takes partition 0 away from it and gives it to the
 * other consumer, which starts again from the last committed offset.
 */
@Tag("task5")
class RebalanceIT extends IntegrationTest {

    private static final int PAYMENTS = 20;
    private static final int FREEZE_AFTER = 5;
    private static final String POLL_INTERVAL_MS = "3000";

    /**
     * What the test saw while one consumer was frozen.
     *
     * @param uncommitted the payments the frozen consumer had credited after the last commit of partition 0
     */
    private record Rebalance(List<PaymentReceived> payments, String frozen, Set<TopicPartition> otherOwned,
                             long committedAtTakeover, Set<String> uncommitted) {
    }

    @AfterEach
    void backToOneConsumer() {
        crashes.release();
        stop(walletConsumer());
        ConcurrentMessageListenerContainer<?, ?> container = (ConcurrentMessageListenerContainer<?, ?>) walletConsumer();
        container.setConcurrency(1);
        container.getContainerProperties().setKafkaConsumerProperties(new Properties());
    }

    @Test
    @DisplayName("Rebalance: a consumer frozen for longer than max.poll.interval.ms is taken out of the group, and the other consumer gets its partitions")
    void partitionMoves() throws Exception {
        Rebalance rebalance = freezeOneOfTwo("t5a");

        assertThat(rebalance.otherOwned()).as("partitions of the consumer that kept running, while the other was frozen")
                .hasSize(partitionsOf(PaymentTopic.NAME));
    }

    @Test
    @DisplayName("Rebalance: the payments the frozen consumer credited but had not committed are delivered again, to the other consumer")
    void uncommittedWorkIsRedelivered() throws Exception {
        Rebalance rebalance = freezeOneOfTwo("t5b");

        long redeliveredToTheOther = crashes.deliveries().stream()
                .filter(d -> rebalance.uncommitted().contains(d.eventId()) && !d.thread().equals(rebalance.frozen()))
                .map(Delivery::eventId).distinct().count();
        assertThat(rebalance.uncommitted()).as("payments the frozen consumer credited at or after the committed offset "
                + rebalance.committedAtTakeover() + " of partition 0").isNotEmpty();
        assertThat(redeliveredToTheOther).as("of those, delivered again to the other consumer").isEqualTo(rebalance.uncommitted().size());
    }

    @Test
    @DisplayName("Rebalance: the payments delivered twice are credited once, so every wallet ends with exactly what was paid in")
    void redeliveredButCreditedOnce() throws Exception {
        Rebalance rebalance = freezeOneOfTwo("t5c");

        long deliveredTwice = rebalance.payments().stream().filter(p -> crashes.deliveriesOf(p.eventId()) >= 2).count();
        assertThat(deliveredTwice).as("payments delivered twice or more").isPositive();
        assertThat(balances(rebalance.payments())).as("balance per wallet, in cents").isEqualTo(expectedBalances(rebalance.payments()));
        assertThat(statementLines(rebalance.payments())).as("statement lines for " + PAYMENTS + " payments").isEqualTo(PAYMENTS);
    }

    private Rebalance freezeOneOfTwo(String prefix) throws Exception {
        ConcurrentMessageListenerContainer<?, ?> container = (ConcurrentMessageListenerContainer<?, ?>) walletConsumer();
        container.setConcurrency(2);
        Properties overrides = new Properties();
        overrides.setProperty(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, POLL_INTERVAL_MS);
        container.getContainerProperties().setKafkaConsumerProperties(overrides);
        start(container);
        int partitions = partitionsOf(PaymentTopic.NAME);
        // Both consumers are in the group and share the partitions before any payment arrives.
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            List<Set<TopicPartition>> owned = assignments(container);
            Set<TopicPartition> all = new HashSet<>();
            owned.forEach(all::addAll);
            return owned.size() == 2 && owned.stream().noneMatch(Set::isEmpty) && all.size() == partitions;
        });

        // All 20 at once, so they usually reach the consumer as one batch.
        List<PaymentReceived> payments = newPayments(prefix, PAYMENTS);
        crashes.freezeAfter(FREEZE_AFTER);
        Map<String, Long> offsets = new HashMap<>();
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        payments.forEach(p -> sends.add(kafka.send(PaymentTopic.NAME, 0, p.walletId(), p.toValue())));
        kafka.flush();
        for (int i = 0; i < PAYMENTS; i++) {
            offsets.put(payments.get(i).eventId(), sends.get(i).get(30, TimeUnit.SECONDS).getRecordMetadata().offset());
        }
        assertThat(crashes.awaitFrozen(60)).as("a consumer froze").isTrue();
        String frozen = crashes.frozenThread();

        // Wait (no timing assertion) until Kafka has given every partition to the other consumer.
        Set<TopicPartition> otherOwned = new HashSet<>();
        await().atMost(Duration.ofSeconds(60)).until(() -> {
            for (MessageListenerContainer child : container.getContainers()) {
                Set<TopicPartition> owned = child.getAssignedPartitions() == null ? Set.of() : Set.copyOf(child.getAssignedPartitions());
                if (!frozen.startsWith(childName(child)) && owned.size() == partitions) {
                    otherOwned.addAll(owned);
                }
            }
            return !otherOwned.isEmpty();
        });
        long committedAtTakeover = ConsumerLag.of(admin, WalletListener.GROUP, PaymentTopic.NAME).getFirst().committed();
        Set<String> uncommitted = crashes.deliveries().stream()
                .filter(d -> d.thread().equals(frozen) && d.partition() == 0 && d.offset() >= committedAtTakeover)
                .map(Delivery::eventId).collect(Collectors.toSet());
        // ...and the other consumer has handled every payment from the committed offset on.
        Set<String> fromCommitted = offsets.entrySet().stream().filter(e -> e.getValue() >= committedAtTakeover)
                .map(Map.Entry::getKey).collect(Collectors.toSet());
        await().atMost(Duration.ofSeconds(60)).until(() -> crashes.deliveries().stream()
                .filter(d -> !d.thread().equals(frozen)).map(Delivery::eventId).collect(Collectors.toSet()).containsAll(fromCommitted));

        crashes.release();
        awaitSettled(payments);
        return new Rebalance(payments, frozen, otherOwned, committedAtTakeover, uncommitted);
    }

    private static List<Set<TopicPartition>> assignments(ConcurrentMessageListenerContainer<?, ?> container) {
        List<Set<TopicPartition>> owned = new ArrayList<>();
        for (MessageListenerContainer child : container.getContainers()) {
            owned.add(child.getAssignedPartitions() == null ? Set.of() : Set.copyOf(child.getAssignedPartitions()));
        }
        return owned;
    }

    /** A child container of "wallet" is a bean called wallet-0, wallet-1; its thread is wallet-0-C-1. */
    private static String childName(MessageListenerContainer child) {
        return child instanceof org.springframework.kafka.listener.KafkaMessageListenerContainer<?, ?> k ? k.getBeanName() + "-C-" : "?";
    }
}
