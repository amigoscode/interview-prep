package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 1. These pass on purpose: they pin down what a double does with money, so you can see
 * exactly what goes wrong. They test Java itself, not your code, so no fix will ever change them.
 */
@Tag("task1")
class DoubleFactsTest {

    @Test
    @DisplayName("double: 0.1 + 0.2 is not 0.3, it is 0.30000000000000004 (this documents the problem)")
    void pointOnePlusPointTwo() {
        double sum = 0.1 + 0.2;

        assertThat(sum == 0.3).as("0.1 + 0.2 == 0.3").isFalse();
        assertThat(Double.toString(sum)).isEqualTo("0.30000000000000004");
    }

    @Test
    @DisplayName("double: 1,000 payments of 0.10 add up to 99.9999999999986, and (long) (total * 100) is 9999 cents (this documents the problem)")
    void aThousandPaymentsOfTenCents() {
        double total = 0;
        for (int i = 0; i < 1000; i++) {
            total += 0.10;
        }

        assertThat(Double.toString(total)).isEqualTo("99.9999999999986");
        assertThat((long) (total * 100)).as("cents paid out").isEqualTo(9999);
    }

    @Test
    @DisplayName("double: 0.1 is really 0.1000000000000000055511151231257827021181583404541015625, and new BigDecimal(double) shows it (this documents the problem)")
    void pointOneIsNotPointOne() {
        assertThat(new BigDecimal(0.1).toPlainString())
                .isEqualTo("0.1000000000000000055511151231257827021181583404541015625");
        assertThat(BigDecimal.valueOf(0.1).toPlainString()).as("BigDecimal.valueOf(0.1)").isEqualTo("0.1");
    }
}
