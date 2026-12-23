package com.amigoscode.tenancy.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ReferencingDetailsTest {

    @Test
    void holdsTheIncomeToThePennySoEqualAmountsAreEqual() {
        ReferencingDetails written = ReferencingDetails.of(new BigDecimal("30000"), "Northwind Ltd", "4 Mill Lane");
        ReferencingDetails withPence = ReferencingDetails.of(new BigDecimal("30000.00"), "Northwind Ltd", "4 Mill Lane");

        assertThat(written).isEqualTo(withPence);
    }

    @Test
    void rejectsANegativeIncome() {
        assertThatThrownBy(() -> ReferencingDetails.of(new BigDecimal("-1"), "Northwind Ltd", "4 Mill Lane"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsABlankEmployerOrAddress() {
        assertThatThrownBy(() -> ReferencingDetails.of(BigDecimal.TEN, " ", "4 Mill Lane"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReferencingDetails.of(BigDecimal.TEN, "Northwind Ltd", ""))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAbsurdIncomesBeforeDoingAnyArithmeticOnThem() {
        assertThatThrownBy(() -> ReferencingDetails.of(new BigDecimal("1E+999999999"), "Northwind Ltd", "4 Mill Lane"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReferencingDetails.of(new BigDecimal("1E-999999999"), "Northwind Ltd", "4 Mill Lane"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ReferencingDetails.of(new BigDecimal("100000000.01"), "Northwind Ltd", "4 Mill Lane"))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
