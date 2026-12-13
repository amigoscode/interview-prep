package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.value.Money;
import com.amigoscode.equality.value.Sku;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 2: Sku is a value object. Two Skus with the same code are the same Sku. */
@Tag("task2")
class SkuTest {

    @Test
    @DisplayName("Sku: two Skus with the same code are equal, and have the same hashCode")
    void sameCodeIsEqual() {
        Sku a = new Sku("KEYBOARD-01");
        Sku b = new Sku("KEYBOARD-01");

        assertThat(a.equals(b)).as("a.equals(b)").isTrue();
        assertThat(b.equals(a)).as("b.equals(a)").isTrue();
        assertThat(a.hashCode()).as("hashCode of a and of b").isEqualTo(b.hashCode());
    }

    @Test
    @DisplayName("Sku: list.contains and map.get find an equal Sku that is a different object")
    void lookupsFindAnEqualSku() {
        Map<Sku, Money> prices = new HashMap<>();
        prices.put(new Sku("KEYBOARD-01"), new Money("89.00", "EUR"));

        assertThat(List.of(new Sku("KEYBOARD-01")).contains(new Sku("KEYBOARD-01"))).as("list.contains").isTrue();
        assertThat(prices.get(new Sku("KEYBOARD-01"))).as("prices.get").isEqualTo(new Money("89.00", "EUR"));
    }

    @Test
    @DisplayName("Sku: a HashSet keeps one of two equal Skus")
    void setKeepsOne() {
        Set<Sku> skus = new HashSet<>();

        assertThat(skus.add(new Sku("KEYBOARD-01"))).as("first add").isTrue();
        assertThat(skus.add(new Sku("KEYBOARD-01"))).as("second add of an equal Sku").isFalse();
        assertThat(skus).hasSize(1);
    }

    @Test
    @DisplayName("Sku: not equal to a different code, to null, or to a String with the same text (already passing: keep it that way)")
    void notEqualToOtherThings() {
        Sku keyboard = new Sku("KEYBOARD-01");

        assertThat(keyboard.equals(new Sku("MOUSE-01"))).as("different code").isFalse();
        assertThat(keyboard.equals(null)).as("null").isFalse();
        assertThat(keyboard.equals((Object) "KEYBOARD-01")).as("a String").isFalse();
    }
}
