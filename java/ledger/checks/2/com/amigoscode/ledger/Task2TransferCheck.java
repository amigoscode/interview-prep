package com.amigoscode.ledger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 2: Transfer. Run with: ./mvnw test -Dcheck=2 */
class Task2TransferCheck {

    Ledger ledger;

    @BeforeEach
    void setUp() {
        ledger = new Ledger();
        ledger.open("A", new BigDecimal("100.00"));
        ledger.open("B", new BigDecimal("50.00"));
    }

    @Test
    void transferMovesMoneyBetweenAccounts() {
        ledger.transfer("A", "B", new BigDecimal("30.00"));
        assertThat(ledger.balance("A")).isEqualByComparingTo("70.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("80.00");
    }

    @Test
    void insufficientFundsLeavesBothAccountsUntouched() {
        assertThatThrownBy(() -> ledger.transfer("A", "B", new BigDecimal("100.01")))
            .isInstanceOf(InsufficientFundsException.class);
        assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    void transferToSameAccountIsRejected() {
        assertThatThrownBy(() -> ledger.transfer("A", "A", BigDecimal.ONE))
            .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void unknownSourceOrDestinationIsRejected() {
        assertThatThrownBy(() -> ledger.transfer("X", "B", BigDecimal.ONE)).isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> ledger.transfer("A", "X", BigDecimal.ONE)).isInstanceOf(AccountNotFoundException.class);
        assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    void transferOfTheWholeBalanceIsAllowed() {
        ledger.transfer("A", "B", new BigDecimal("100.00"));
        assertThat(ledger.balance("A")).isEqualByComparingTo("0");
        assertThat(ledger.balance("B")).isEqualByComparingTo("150.00");
    }

    @Test
    void missingAccountIdOrAmountIsRejectedBeforeAnythingChanges() {
        assertThatThrownBy(() -> ledger.transfer(null, "B", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ledger.transfer("A", " ", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ledger.transfer("A", "B", null)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    void nonPositiveAmountIsRejected() {
        assertThatThrownBy(() -> ledger.transfer("A", "B", BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ledger.transfer("A", "B", new BigDecimal("-5"))).isInstanceOf(IllegalArgumentException.class);
    }
}
