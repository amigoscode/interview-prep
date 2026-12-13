package com.amigoscode.equality.value;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Objects;

/**
 * An amount in a currency, for example 89.00 EUR. A value object: equal amount and currency means
 * equal Money.
 */
public final class Money {

    private final BigDecimal amount;
    private final String currency;

    public Money(String amount, String currency) {
        this(new BigDecimal(amount), currency);
    }

    public Money(BigDecimal amount, String currency) {
        Objects.requireNonNull(amount, "amount");
        Objects.requireNonNull(currency, "currency");
        // Always two decimals. BigDecimal.equals compares the scale too: 10.0 is not equal to 10.00.
        // Setting the scale here means equals and hashCode below only ever see 10.00.
        this.amount = amount.setScale(2, RoundingMode.UNNECESSARY);
        this.currency = currency;
    }

    public BigDecimal amount() {
        return amount;
    }

    public String currency() {
        return currency;
    }

    public Money plus(Money other) {
        if (!currency.equals(other.currency)) {
            throw new IllegalArgumentException("Cannot add " + other.currency + " to " + currency);
        }
        return new Money(amount.add(other.amount), currency);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof Money other)) {
            return false;
        }
        return amount.equals(other.amount) && currency.equals(other.currency);
    }

    // Task 2: equal objects must have equal hash codes, so hashCode uses the same fields as equals.
    @Override
    public int hashCode() {
        return Objects.hash(amount, currency);
    }

    @Override
    public String toString() {
        return amount.toPlainString() + " " + currency;
    }
}
