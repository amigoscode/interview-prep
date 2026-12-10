package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 5: One-Statement Transfer, one session at a time and then four real threads.
 * Run with: ./mvnw test -Dcheck=5 (the scripted sessions are in Task5NoGapCheck).
 * Needs a transferOneStatement(fromId, toId, amount) method on Transfers.
 * The eight input rules come from CheckTransferRules; A is 100.00 and B is 50.00 before each check.
 */
class Task5OneStatementCheck extends CheckTransferRules {

    @Override
    void transfer(String fromId, String toId, BigDecimal amount) {
        transfers.transferOneStatement(fromId, toId, amount);
    }

    @Test
    void movesMoney() {
        transfers.transferOneStatement("A", "B", new BigDecimal("30.00"));
        assertThat(db.balance("A")).isEqualByComparingTo("70.00");
        assertThat(db.balance("B")).isEqualByComparingTo("80.00");
    }

    /** B -> A writes A first (id order), so the credit to A is already applied when B's debit fails. */
    @Test
    void insufficientFundsRollsBackTheCreditAlreadyWritten() {
        assertThatThrownBy(() -> transfers.transferOneStatement("B", "A", new BigDecimal("60.00")))
            .isInstanceOf(InsufficientFundsException.class);
        assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        assertThat(db.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    @Timeout(value = 60, unit = TimeUnit.SECONDS)
    void oneStatementTransfersInBothDirectionsConserveMoney() throws Exception {
        CheckManyThreads.inBothDirectionsConserveMoney((t, from, to, amount) -> t.transferOneStatement(from, to, amount));
    }
}
