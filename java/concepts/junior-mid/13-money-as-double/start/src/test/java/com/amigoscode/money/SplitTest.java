package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.split.BillSplitter;
import java.math.BigDecimal;
import java.util.Currency;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 6: unit tests, no Spring, no database. The parts are compared with equals on purpose: a
 * part of a yen bill has no decimals, a part of a dinar bill has three.
 */
@Tag("task6")
class SplitTest {

    private static final Currency EUR = Currency.getInstance("EUR");

    @Test
    @DisplayName("Split: 100.00 EUR between 3 is 33.34 + 33.33 + 33.33, which adds up to 100.00")
    void hundredBetweenThree() {
        List<BigDecimal> parts = BillSplitter.split(new BigDecimal("100.00"), EUR, 3);

        assertThat(parts).containsExactly(new BigDecimal("33.34"), new BigDecimal("33.33"), new BigDecimal("33.33"));
        assertThat(sum(parts)).as("sum of the parts").isEqualByComparingTo("100.00");
    }

    @Test
    @DisplayName("Split: 0.05 EUR between 3 is 0.02 + 0.02 + 0.01: no part is more than one cent bigger than another")
    void fiveCentsBetweenThree() {
        assertThat(BillSplitter.split(new BigDecimal("0.05"), EUR, 3))
                .containsExactly(new BigDecimal("0.02"), new BigDecimal("0.02"), new BigDecimal("0.01"));
    }

    @Test
    @DisplayName("Split: 1000 JPY between 3 is 334 + 333 + 333: the yen has no minor unit")
    void yenHasNoDecimals() {
        assertThat(BillSplitter.split(new BigDecimal("1000"), Currency.getInstance("JPY"), 3))
                .containsExactly(new BigDecimal("334"), new BigDecimal("333"), new BigDecimal("333"));
    }

    @Test
    @DisplayName("Split: 10.000 BHD between 3 is 3.334 + 3.333 + 3.333: the Bahraini dinar has 3 decimals")
    void dinarHasThreeDecimals() {
        assertThat(BillSplitter.split(new BigDecimal("10.000"), Currency.getInstance("BHD"), 3))
                .containsExactly(new BigDecimal("3.334"), new BigDecimal("3.333"), new BigDecimal("3.333"));
    }

    private static BigDecimal sum(List<BigDecimal> parts) {
        return parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
