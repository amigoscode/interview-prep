package com.foodtakeway.order.domain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/** Takes a percentage off orders strictly above a threshold. An order of exactly the threshold pays full price. */
public class ThresholdDiscountPolicy implements DiscountPolicy {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final BigDecimal threshold;
    private final BigDecimal multiplier;

    public ThresholdDiscountPolicy(BigDecimal threshold, BigDecimal percentage) {
        Objects.requireNonNull(threshold, "threshold");
        Objects.requireNonNull(percentage, "percentage");
        if (threshold.signum() < 0) {
            throw new IllegalArgumentException("threshold must not be negative, was " + threshold);
        }
        if (percentage.signum() < 0 || percentage.compareTo(HUNDRED) > 0) {
            throw new IllegalArgumentException("percentage must be between 0 and 100, was " + percentage);
        }
        this.threshold = threshold;
        this.multiplier = BigDecimal.ONE.subtract(percentage.divide(HUNDRED));
    }

    @Override
    public BigDecimal apply(BigDecimal amount) {
        if (amount.compareTo(threshold) <= 0) {
            return amount;
        }
        return amount.multiply(multiplier).setScale(2, RoundingMode.HALF_UP);
    }
}
