package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.equality.cart.Cart;
import com.amigoscode.equality.cart.CartLine;
import com.amigoscode.equality.value.Sku;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 4: a CartLine changes while it sits in the cart's HashSet. */
@Tag("task4")
class CartLineTest {

    private final Sku keyboard = new Sku("KEYBOARD-01");

    @Test
    @DisplayName("CartLine: after the quantity changes, the cart still contains the line, and remove takes it out")
    void stillFoundAfterTheQuantityChanges() {
        Cart cart = new Cart();
        CartLine line = new CartLine(keyboard, 1);
        cart.add(line);

        line.changeQuantity(3);

        assertThat(cart.contains(line)).as("cart.contains(line)").isTrue();
        assertThat(cart.remove(line)).as("cart.remove(line)").isTrue();
        assertThat(cart.size()).as("lines left in the cart").isZero();
    }

    @Test
    @DisplayName("CartLine: adding the same line again after a change does not put it in the cart twice")
    void notAddedTwice() {
        Cart cart = new Cart();
        CartLine line = new CartLine(keyboard, 1);
        cart.add(line);

        line.changeQuantity(3);
        cart.add(line);

        assertThat(cart.size()).as("lines in the cart").isEqualTo(1);
    }

    @Test
    @DisplayName("CartLine: hashCode stays the same when the quantity changes")
    void hashCodeDoesNotChange() {
        CartLine line = new CartLine(keyboard, 1);
        int before = line.hashCode();

        line.changeQuantity(3);

        assertThat(line.hashCode()).as("hashCode after the change").isEqualTo(before);
    }
}
