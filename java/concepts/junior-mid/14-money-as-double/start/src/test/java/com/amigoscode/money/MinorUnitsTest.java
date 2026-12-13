package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.money.money.MinorUnits;
import java.math.BigDecimal;
import java.util.Currency;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 6: unit tests, no Spring, no database. */
@Tag("task6")
class MinorUnitsTest {

    private static final Currency EUR = Currency.getInstance("EUR");
    private static final Currency JPY = Currency.getInstance("JPY");
    private static final Currency BHD = Currency.getInstance("BHD");

    @Test
    @DisplayName("Minor units: 19.99 EUR is 1999 cents, 500 JPY is 500 yen, 1.234 BHD is 1234 fils")
    void toMinorUnits() {
        assertThat(MinorUnits.toMinor(new BigDecimal("19.99"), EUR)).as("19.99 EUR").isEqualTo(1999);
        assertThat(MinorUnits.toMinor(new BigDecimal("500"), JPY)).as("500 JPY").isEqualTo(500);
        assertThat(MinorUnits.toMinor(new BigDecimal("1.234"), BHD)).as("1.234 BHD").isEqualTo(1234);
    }

    @Test
    @DisplayName("Minor units: 12.345 EUR is refused with an ArithmeticException, not rounded to 1234 or 1235 cents")
    void moreDecimalsThanTheCurrencyHasIsRefused() {
        assertThatThrownBy(() -> MinorUnits.toMinor(new BigDecimal("12.345"), EUR))
                .isInstanceOf(ArithmeticException.class);
    }

    @Test
    @DisplayName("Minor units: 1999 cents is 19.99 EUR, 500 yen is 500 JPY, 1234 fils is 1.234 BHD")
    void fromMinorUnits() {
        assertThat(MinorUnits.fromMinor(1999, EUR)).as("1999 EUR cents").isEqualTo(new BigDecimal("19.99"));
        assertThat(MinorUnits.fromMinor(500, JPY)).as("500 yen").isEqualTo(new BigDecimal("500"));
        assertThat(MinorUnits.fromMinor(1234, BHD)).as("1234 fils").isEqualTo(new BigDecimal("1.234"));
    }
}
