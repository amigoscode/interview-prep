package com.amigoscode.equality.cart;

import com.amigoscode.equality.value.Sku;
import java.util.Objects;

/**
 * One line of a shopping cart: a SKU and how many of it. The customer can change the quantity, so
 * a CartLine changes while it sits in the cart's HashSet.
 */
public final class CartLine {

    private final Sku sku;
    private int quantity;

    public CartLine(Sku sku, int quantity) {
        this.sku = Objects.requireNonNull(sku, "sku");
        changeQuantity(quantity);
    }

    public Sku sku() {
        return sku;
    }

    public int quantity() {
        return quantity;
    }

    public void changeQuantity(int quantity) {
        if (quantity < 1) {
            throw new IllegalArgumentException("Quantity must be at least 1, got " + quantity);
        }
        this.quantity = quantity;
    }

    // Task 4: only the field that never changes. A cart has one line per SKU, so the SKU is what
    // makes a line this line. The quantity can change while the line is in the HashSet, so it must
    // not be part of hashCode, and therefore not part of equals either.
    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof CartLine other)) {
            return false;
        }
        return sku.equals(other.sku);
    }

    @Override
    public int hashCode() {
        return sku.hashCode();
    }

    @Override
    public String toString() {
        return quantity + " x " + sku;
    }
}
