package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The input rules every transfer variant shares (Task 1's acceptance criteria). Each task's check
 * extends this class and says which variant to run, so every variant gets the same eight checks.
 * A is 100.00 and B is 50.00 before each check.
 */
abstract class CheckTransferRules {

    Database db;
    Transfers transfers;

    @BeforeEach
    void setUp() {
        db = new Database();
        db.createAccount("A", new BigDecimal("100.00"));
        db.createAccount("B", new BigDecimal("50.00"));
        transfers = new Transfers(db);
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    /** The variant under check: transferNaive, transferPessimistic, and so on. */
    abstract void transfer(String fromId, String toId, BigDecimal amount);

    void assertUntouched() {
        assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        assertThat(db.balance("B")).isEqualByComparingTo("50.00");
    }

    /** Same row as "from" and "to": the second write would overwrite the first. */
    @Test
    void transferToTheSameAccountIsRejected() {
        assertThatThrownBy(() -> transfer("A", "A", new BigDecimal("30.00")))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("same account");
        assertUntouched();
    }

    @Test
    void zeroAmountIsRejected() {
        assertThatThrownBy(() -> transfer("A", "B", BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertUntouched();
    }

    /** A negative amount would turn A -> B into B -> A and skip the balance check. */
    @Test
    void negativeAmountIsRejected() {
        assertThatThrownBy(() -> transfer("A", "B", new BigDecimal("-30.00"))).isInstanceOf(IllegalArgumentException.class);
        assertUntouched();
    }

    @Test
    void nullAmountIsRejected() {
        assertThatThrownBy(() -> transfer("A", "B", null)).isInstanceOf(IllegalArgumentException.class);
        assertUntouched();
    }

    @Test
    void unknownSenderIsReportedAsUnknownNotAsInsufficientFunds() {
        assertThatThrownBy(() -> transfer("X", "B", BigDecimal.ONE))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no such account: X");
        assertUntouched();
    }

    /** The receiver's row is the one missing, so for some variants the debit already ran: it must roll back. */
    @Test
    void unknownReceiverRollsBackTheDebit() {
        assertThatThrownBy(() -> transfer("A", "X", BigDecimal.ONE))
            .isInstanceOf(IllegalArgumentException.class)
            .hasMessageContaining("no such account: X");
        assertUntouched();
    }

    @Test
    void transferOfTheWholeBalanceIsAllowed() {
        transfer("B", "A", new BigDecimal("50.00"));
        assertThat(db.balance("A")).isEqualByComparingTo("150.00");
        assertThat(db.balance("B")).isEqualByComparingTo("0.00");
    }

    @Test
    void oneCentMoreThanTheBalanceIsRefused() {
        assertThatThrownBy(() -> transfer("B", "A", new BigDecimal("50.01")))
            .isInstanceOf(InsufficientFundsException.class);
        assertUntouched();
    }
}
