package com.amigoscode.kafkadelivery;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.support.IntegrationTest;
import com.amigoscode.kafkadelivery.wallet.CrashSimulator.Delivery;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The real WalletListener, crashed by CrashSimulator after 30 of 100 payments, then started again.
 * At least once: nothing is committed for a batch until the whole batch is credited.
 */
@Tag("task2")
class CommitAfterProcessingIT extends IntegrationTest {

    private static final int PAYMENTS = 100;
    private static final int CRASH_AFTER = 30;

    @Test
    @DisplayName("At least once: right after the crash, the committed offsets are still where they were before the batch")
    void nothingCommittedForUnfinishedWork() {
        CrashRun run = crashAndRestart(newPayments("t2a", PAYMENTS), CRASH_AFTER);

        assertThat(run.committedAtCrash()).as("sum of committed offsets after crashing on payment " + CRASH_AFTER
                + " (before the batch: " + run.committedBefore() + ", end of the topic: " + run.end() + ")")
                .isEqualTo(run.committedBefore());
    }

    @Test
    @DisplayName("At least once: after the restart, every one of the 100 payments has been credited, none is lost")
    void nothingLost() {
        CrashRun run = crashAndRestart(newPayments("t2b", PAYMENTS), CRASH_AFTER);

        assertThat(credited(run.payments())).as("payments with a statement line, of " + PAYMENTS).isEqualTo(PAYMENTS);
    }

    @Test
    @DisplayName("At least once: the restart redelivers the 30 payments credited before the crash, so each of them arrives twice")
    void creditedBeforeTheCrashComeAgain() {
        CrashRun run = crashAndRestart(newPayments("t2c", PAYMENTS), CRASH_AFTER);

        Set<String> beforeCrash = run.deliveredAtCrash().stream().map(Delivery::eventId).collect(Collectors.toSet());
        List<Long> deliveries = beforeCrash.stream().map(crashes::deliveriesOf).toList();
        assertThat(beforeCrash).as("payments handled before the crash").hasSize(CRASH_AFTER);
        assertThat(deliveries).as("times each of them was handed to the listener").containsOnly(2L);
        long others = run.payments().stream().map(PaymentReceived::eventId).filter(id -> !beforeCrash.contains(id))
                .filter(id -> crashes.deliveriesOf(id) == 1).count();
        assertThat(others).as("the other payments, handed over once").isEqualTo(PAYMENTS - CRASH_AFTER);
    }

    @Test
    @DisplayName("At least once: once the batch is done, the committed offsets reach the end offsets")
    void committedAtTheEnd() {
        CrashRun run = crashAndRestart(newPayments("t2d", PAYMENTS), CRASH_AFTER);

        assertThat(committedTotal(com.amigoscode.kafkadelivery.wallet.WalletListener.GROUP,
                com.amigoscode.kafkadelivery.payment.PaymentTopic.NAME)).as("sum of committed offsets").isEqualTo(run.end());
    }
}
