package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.value.Money;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 2: Money already has equals. Equal objects must also have equal hash codes. */
@Tag("task2")
class MoneyTest {

    @Test
    @DisplayName("Money: equal amounts have the same hashCode, also when one is written 10.5 and the other 10.50")
    void equalMoneyHasEqualHashCodes() {
        Money a = new Money("10.5", "EUR");
        Money b = new Money("10.50", "EUR");

        assertThat(a.equals(b)).as("a.equals(b)").isTrue();
        assertThat(a.hashCode()).as("hashCode of a and of b").isEqualTo(b.hashCode());
    }

    @Test
    @DisplayName("Money: a HashSet keeps one of two equal amounts, and HashMap.get finds the value by an equal key")
    void hashCollectionsAgreeWithEquals() {
        Set<Money> amounts = new HashSet<>();
        amounts.add(new Money("89.00", "EUR"));
        amounts.add(new Money("89.00", "EUR"));

        Map<Money, String> labels = new HashMap<>();
        labels.put(new Money("0.00", "EUR"), "free");

        assertThat(amounts).as("HashSet of two equal amounts").hasSize(1);
        assertThat(labels.get(new Money("0.00", "EUR"))).as("labels.get").isEqualTo("free");
    }

    @Test
    @DisplayName("Money: 10.00 EUR is not equal to 10.00 USD (already passing: keep it that way)")
    void currencyIsPartOfEquality() {
        assertThat(new Money("10.00", "EUR").equals(new Money("10.00", "USD"))).isFalse();
    }
}
