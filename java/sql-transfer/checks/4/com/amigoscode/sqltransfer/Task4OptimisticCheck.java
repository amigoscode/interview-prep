package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 4: Optimistic Locking, one session at a time and then four real threads.
 * Run with: ./mvnw test -Dcheck=4 (the scripted sessions are in Task4VersionConflictCheck).
 * The eight input rules come from CheckTransferRules; A is 100.00 and B is 50.00 before each check.
 */
class Task4OptimisticCheck extends CheckTransferRules {

    @Override
    void transfer(String fromId, String toId, BigDecimal amount) {
        transfers.transferOptimistic(fromId, toId, amount);
    }

    @Test
    void movesMoneyAndBumpsVersions() throws Exception {
        transfers.transferOptimistic("A", "B", new BigDecimal("30.00"));
        assertThat(db.balance("A")).isEqualByComparingTo("70.00");
        try (var c = db.connect()) {
            assertThat(Transfers.readVersioned(c, "A").version()).isEqualTo(1);
            assertThat(Transfers.readVersioned(c, "B").version()).isEqualTo(1);
        }
    }

    @Test
    void insufficientFundsRollsBackEverything() {
        assertThatThrownBy(() -> transfers.transferOptimistic("B", "A", new BigDecimal("60.00")))
            .isInstanceOf(InsufficientFundsException.class);
        assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        assertThat(db.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void optimisticTransfersInBothDirectionsConserveMoney() throws Exception {
        CheckManyThreads.inBothDirectionsConserveMoney((t, from, to, amount) -> t.transferOptimistic(from, to, amount));
    }
}
