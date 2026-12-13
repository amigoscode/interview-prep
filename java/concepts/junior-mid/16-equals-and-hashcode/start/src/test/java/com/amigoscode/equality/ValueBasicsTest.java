package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.equality.value.Money;
import com.amigoscode.equality.value.Sku;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Baseline: the value objects hold their values. Passes from the start and must stay green. */
@Tag("baseline")
class ValueBasicsTest {

    @Test
    @DisplayName("Sku and Money hold their values: a blank SKU is rejected, 10.5 EUR is kept as 10.50, and Money adds up")
    void valueObjectsHoldTheirValues() {
        assertThat(new Sku("KEYBOARD-01").code()).isEqualTo("KEYBOARD-01");
        assertThatThrownBy(() -> new Sku(" ")).isInstanceOf(IllegalArgumentException.class);

        Money money = new Money("10.5", "EUR");
        assertThat(money.amount()).hasToString("10.50");
        assertThat(money.plus(new Money("0.25", "EUR")).amount()).hasToString("10.75");
        assertThatThrownBy(() -> money.plus(new Money("1", "USD"))).isInstanceOf(IllegalArgumentException.class);
    }
}
