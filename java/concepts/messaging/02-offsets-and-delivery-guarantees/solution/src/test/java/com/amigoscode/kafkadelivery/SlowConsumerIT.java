package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import com.amigoscode.kafkadelivery.wallet.CrashSimulator.Delivery;
import com.amigoscode.kafkadelivery.wallet.WalletListener;
import java.time.Duration;
import java.util.List;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.kafka.listener.MessageListenerContainer;

/**
 * One wallet consumer, frozen for longer than max.poll.interval.ms (3 seconds here). Nobody else
 * is there to take over. When it wakes up, it finds out it was thrown out of the group.
 */
@Tag("task5")
class SlowConsumerIT extends IntegrationTest {

    private static final int PAYMENTS = 20;
    private static final int FREEZE_AFTER = 5;

    @AfterEach
    void defaultsAgain() {
        crashes.release();
        stop(walletConsumer());
        walletConsumer().getContainerProperties().setKafkaConsumerProperties(new Properties());
    }

    @Test
    @DisplayName("Too slow: a lone consumer that takes longer than max.poll.interval.ms gets its own batch back, so it handles it twice")
    void sameBatchAgain() throws Exception {
        MessageListenerContainer consumer = walletConsumer();
        Properties overrides = new Properties();
        overrides.setProperty(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, "3000");
        consumer.getContainerProperties().setKafkaConsumerProperties(overrides);
        List<PaymentReceived> payments = newPayments("t5d", PAYMENTS);
        for (PaymentReceived payment : payments) {
            kafka.send(PaymentTopic.NAME, 0, payment.walletId(), payment.toValue());
        }
        kafka.flush();
        crashes.freezeAfter(FREEZE_AFTER);
        start(consumer);
        assertThat(crashes.awaitFrozen(60)).as("the consumer froze").isTrue();
        Set<String> beforeFreeze = crashes.deliveries().stream().map(Delivery::eventId).collect(Collectors.toSet());

        // Wait (no timing assertion) until the broker has taken it out of the group.
        await().atMost(Duration.ofSeconds(60)).until(() -> admin.describeConsumerGroups(List.of(WalletListener.GROUP)).all()
                .get(10, TimeUnit.SECONDS).get(WalletListener.GROUP).members().isEmpty());
        crashes.release();
        awaitSettled(payments);

        List<Long> deliveries = beforeFreeze.stream().map(crashes::deliveriesOf).toList();
        assertThat(beforeFreeze).as("payments handled before the freeze").hasSize(FREEZE_AFTER);
        assertThat(deliveries).as("times each of them was handed to the listener").allMatch(n -> n >= 2);
        assertThat(crashes.deliveries()).extracting(Delivery::thread).as("consumer threads that handled them").containsOnly(crashes.frozenThread());
    }
}
