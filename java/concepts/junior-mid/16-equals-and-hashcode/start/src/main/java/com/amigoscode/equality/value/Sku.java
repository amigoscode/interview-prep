package com.amigoscode.equality.value;

import java.util.Objects;

/**
 * A stock keeping unit: the code that identifies a product, for example KEYBOARD-01. A value
 * object: two Skus with the same code are the same Sku.
 */
public final class Sku {

    private final String code;

    public Sku(String code) {
        Objects.requireNonNull(code, "code");
        if (code.isBlank()) {
            throw new IllegalArgumentException("A SKU code cannot be blank");
        }
        this.code = code;
    }

    public String code() {
        return code;
    }

    // TODO Task 2: there is no equals and no hashCode here, so Sku inherits both from Object.

    @Override
    public String toString() {
        return code;
    }
}
