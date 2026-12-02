package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.product.Product;
import java.math.BigDecimal;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 7, without a database: the price of a product changes, its identity does not. */
@Tag("task7")
class ProductTest {

    @Test
    @DisplayName("Product: changing the price does not change the hashCode, so the product is not lost from a HashSet")
    void priceChangeDoesNotLoseIt() {
        Product keyboard = new Product("KEYBOARD-01", "Mechanical keyboard", new BigDecimal("89.00"), 10);
        Set<Product> onSale = new HashSet<>(Set.of(keyboard));
        int before = keyboard.hashCode();

        keyboard.changePrice(new BigDecimal("79.00"));

        assertThat(keyboard.hashCode()).as("hashCode after the price change").isEqualTo(before);
        assertThat(onSale.contains(keyboard)).as("onSale.contains(keyboard)").isTrue();
    }
}
