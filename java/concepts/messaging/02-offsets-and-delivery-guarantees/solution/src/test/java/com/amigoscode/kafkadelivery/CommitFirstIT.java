package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.support.CommitFirstWalletConsumer;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import com.amigoscode.kafkadelivery.wallet.FraudCheck;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.kafka.config.ConcurrentKafkaListenerContainerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;

/**
 * At most once, with the commit-first copy of the wallet consumer: it commits the batch, credits
 * 30 payments and crashes. These checks pass from the start and stay green: they document the bug.
 */
@Tag("task1")
class CommitFirstIT extends IntegrationTest {

    private static final int PAYMENTS = 100;
    private static final int CRASH_AFTER = 30;

    @Autowired
    private ConcurrentKafkaListenerContainerFactory<String, String> factory;

    @Autowired
    private FraudCheck fraudCheck;

    private ConcurrentMessageListenerContainer<String, String> commitFirst;

    @BeforeEach
    void commitFirstConsumer() {
        commitFirst = CommitFirstWalletConsumer.create(factory, fraudCheck, wallets, crashes);
    }

    @AfterEach
    void stopIt() {
        stop(commitFirst);
    }

    @Test
    @DisplayName("Commit first: 100 payments, a crash after 30, a restart: the other 70 are never delivered again")
    void theRestIsLost() {
        CrashRun run = crashAndRestart(commitFirst, newPayments("t1a", PAYMENTS), CRASH_AFTER);

        long neverDelivered = run.payments().stream().map(PaymentReceived::eventId).filter(id -> crashes.deliveriesOf(id) == 0).count();
        assertThat(credited(run.payments())).as("payments credited, of " + PAYMENTS).isEqualTo(CRASH_AFTER);
        assertThat(neverDelivered).as("payments never handed to the listener").isEqualTo(PAYMENTS - CRASH_AFTER);
    }

    @Test
    @DisplayName("Commit first: at the crash the committed offsets already reach the end, although only 30 payments were credited")
    void kafkaBelievesTheCommit() {
        CrashRun run = crashAndRestart(commitFirst, newPayments("t1b", PAYMENTS), CRASH_AFTER);

        assertThat(run.committedAtCrash()).as("sum of committed offsets right after the crash (before the batch: "
                + run.committedBefore() + ")").isEqualTo(run.end());
    }
}
