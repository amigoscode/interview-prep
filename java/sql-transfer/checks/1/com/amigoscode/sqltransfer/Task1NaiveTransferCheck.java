package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 1: The Naive Transfer. Run with: ./mvnw test -Dcheck=1
 * The eight input rules come from CheckTransferRules; A is 100.00 and B is 50.00 before each check.
 */
class Task1NaiveTransferCheck extends CheckTransferRules {

    @Override
    void transfer(String fromId, String toId, BigDecimal amount) {
        transfers.transferNaive(fromId, toId, amount);
    }

    @Test
    void movesMoney() {
        transfers.transferNaive("A", "B", new BigDecimal("30.00"));
        assertThat(db.balance("A")).isEqualByComparingTo("70.00");
        assertThat(db.balance("B")).isEqualByComparingTo("80.00");
    }

    @Test
    void insufficientFundsRollsBackEverything() {
        assertThatThrownBy(() -> transfers.transferNaive("B", "A", new BigDecimal("60.00")))
            .isInstanceOf(InsufficientFundsException.class);
        assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        assertThat(db.balance("B")).isEqualByComparingTo("50.00");
    }

    @Test
    void unknownAccountRollsBack() {
        assertThatThrownBy(() -> transfers.transferNaive("A", "X", BigDecimal.ONE))
            .isInstanceOf(IllegalArgumentException.class);
        assertThat(db.balance("A")).isEqualByComparingTo("100.00");
    }
}
