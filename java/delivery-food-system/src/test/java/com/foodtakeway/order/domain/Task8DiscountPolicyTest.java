package com.foodtakeway.order.domain;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 8: the discount rule on its own, no Spring, no waiting. */
class Task8DiscountPolicyTest {

    @Nested
    class DefaultRule {

        private final DiscountPolicy policy = new ThresholdDiscountPolicy(new BigDecimal("100"), new BigDecimal("10"));

        @Test
        void aboveThresholdGetsTenPercentOff() {
            assertThat(policy.apply(new BigDecimal("150"))).isEqualByComparingTo("135");
        }

        @Test
        void exactlyThresholdPaysFullPrice() {
            assertThat(policy.apply(new BigDecimal("100"))).isEqualByComparingTo("100");
            assertThat(policy.apply(new BigDecimal("100.00"))).isEqualByComparingTo("100");
        }

        @Test
        void belowThresholdPaysFullPrice() {
            assertThat(policy.apply(new BigDecimal("99.99"))).isEqualByComparingTo("99.99");
        }

        @Test
        void oneCentAboveThresholdIsDiscounted() {
            assertThat(policy.apply(new BigDecimal("100.01"))).isEqualByComparingTo("90.01");
        }

        @ParameterizedTest
        @CsvSource({"100.05, 90.05", "100.55, 90.50", "333.33, 300.00", "100.5, 90.45"})
        void discountedAmountIsRoundedHalfUpToCents(String amount, String expected) {
            assertThat(policy.apply(new BigDecimal(amount))).isEqualByComparingTo(expected);
        }

        @Test
        void fullPriceIsReturnedUntouched() {
            BigDecimal amount = new BigDecimal("42.555");
            assertThat(policy.apply(amount)).isSameAs(amount);
        }
    }

    @Nested
    class Configurable {

        @Test
        void otherThresholdAndPercentage() {
            DiscountPolicy policy = new ThresholdDiscountPolicy(new BigDecimal("50"), new BigDecimal("25"));
            assertThat(policy.apply(new BigDecimal("60"))).isEqualByComparingTo("45");
            assertThat(policy.apply(new BigDecimal("50"))).isEqualByComparingTo("50");
        }

        @Test
        void zeroPercentChangesNothing() {
            DiscountPolicy policy = new ThresholdDiscountPolicy(new BigDecimal("100"), BigDecimal.ZERO);
            assertThat(policy.apply(new BigDecimal("150"))).isEqualByComparingTo("150");
        }

        @Test
        void percentageOutsideZeroToHundredIsRejected() {
            assertThatThrownBy(() -> new ThresholdDiscountPolicy(BigDecimal.TEN, new BigDecimal("101")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new ThresholdDiscountPolicy(BigDecimal.TEN, new BigDecimal("-1")))
                    .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void negativeThresholdIsRejected() {
            assertThatThrownBy(() -> new ThresholdDiscountPolicy(new BigDecimal("-1"), BigDecimal.TEN))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
