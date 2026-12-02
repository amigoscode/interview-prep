package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.invoice.InvoiceMath;
import com.amigoscode.money.payment.ChargeKey;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 4: unit tests, no Spring, no database. */
@Tag("task4")
class InvoiceMathTest {

    @Test
    @DisplayName("percentOf: 15% of 9.90 is 1.49 (exactly 1.485, rounded half up), not 1.48")
    void fifteenPercentOfNineNinety() {
        assertThat(InvoiceMath.percentOf(new BigDecimal("9.90"), 15)).isEqualByComparingTo("1.49");
    }

    @Test
    @DisplayName("isPaidInFull: 100 paid on an invoice of 100.00 is paid in full")
    void sameAmountWithAnotherScaleIsPaid() {
        assertThat(InvoiceMath.isPaidInFull(new BigDecimal("100.00"), new BigDecimal("100"))).isTrue();
    }

    @Test
    @DisplayName("isPaidInFull: 99.99 paid on an invoice of 100.00 is not paid in full")
    void lessIsNotPaid() {
        assertThat(InvoiceMath.isPaidInFull(new BigDecimal("100.00"), new BigDecimal("99.99"))).isFalse();
    }

    @Test
    @DisplayName("unitPrice: a bundle of 3 for 10.00 costs 3.33 each, instead of throwing ArithmeticException")
    void bundleOfThree() {
        assertThat(InvoiceMath.unitPrice(new BigDecimal("10.00"), 3)).isEqualByComparingTo("3.33");
        assertThat(InvoiceMath.unitPrice(new BigDecimal("20.00"), 3)).as("3 for 20.00").isEqualByComparingTo("6.67");
    }

    @Test
    @DisplayName("ChargeKey: 10.0 and 10.00 for the same invoice are the same charge, also inside a HashSet")
    void sameChargeWithAnotherScale() {
        ChargeKey first = new ChargeKey("INV-7", new BigDecimal("10.0"));
        ChargeKey second = new ChargeKey("INV-7", new BigDecimal("10.00"));

        Set<ChargeKey> seen = new HashSet<>();
        seen.add(first);
        boolean addedAgain = seen.add(second);

        assertThat(first).isEqualTo(second);
        assertThat(addedAgain).as("HashSet.add of the same charge returns false").isFalse();
        assertThat(seen).hasSize(1);
    }
}
