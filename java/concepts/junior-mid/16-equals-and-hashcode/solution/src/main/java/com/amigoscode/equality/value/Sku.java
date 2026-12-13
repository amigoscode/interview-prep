package com.amigoscode.equality.value;

import java.util.Objects;

/**
 * A stock keeping unit: the code that identifies a product, for example KEYBOARD-01. A value
 * object: two Skus with the same code are the same Sku.
 *
 * <p>A record gets equals, hashCode and toString from its components, so two Skus with the same
 * code are equal and have the same hashCode. Task 2.
 */
public record Sku(String code) {

    public Sku {
        Objects.requireNonNull(code, "code");
        if (code.isBlank()) {
            throw new IllegalArgumentException("A SKU code cannot be blank");
        }
    }

    @Override
    public String toString() {
        return code;
    }
}
