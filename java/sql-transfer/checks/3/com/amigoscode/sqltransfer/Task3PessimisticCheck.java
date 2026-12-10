package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 3: Pessimistic Locking, one session at a time and then four real threads.
 * Run with: ./mvnw test -Dcheck=3 (the scripted sessions are in Task3RowLocksCheck).
 * The eight input rules come from CheckTransferRules; A is 100.00 and B is 50.00 before each check.
 */
class Task3PessimisticCheck extends CheckTransferRules {

    @Override
    void transfer(String fromId, String toId, BigDecimal amount) {
        transfers.transferPessimistic(fromId, toId, amount);
    }

    @Test
    void movesMoney() {
        transfers.transferPessimistic("A", "B", new BigDecimal("30.00"));
        assertThat(db.balance("A")).isEqualByComparingTo("70.00");
        assertThat(db.balance("B")).isEqualByComparingTo("80.00");
    }

    @Test
    void insufficientFundsRollsBackEverything() {
        assertThatThrownBy(() -> transfers.transferPessimistic("B", "A", new BigDecimal("60.00")))
            .isInstanceOf(InsufficientFundsException.class);
        assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        assertThat(db.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void pessimisticTransfersInBothDirectionsConserveMoney() throws Exception {
        CheckManyThreads.inBothDirectionsConserveMoney((t, from, to, amount) -> t.transferPessimistic(from, to, amount));
    }
}
