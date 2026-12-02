package com.amigoscode.equality.value;

import java.util.List;
import java.util.Objects;

/**
 * Products sold together at one price, for example "Desk set" = KEYBOARD-01 + MOUSE-01. The shop
 * keeps bundle prices in a {@code Map<Bundle, Money>}, so a Bundle is used as a map key.
 *
 * <p>A record compares its components with their own equals. For {@code skus} that is
 * List.equals: same elements in the same order.
 */
public record Bundle(String name, List<Sku> skus) {

    // Task 4: a record is only as immutable as its components. List.copyOf makes an unmodifiable
    // copy, so changing the list the bundle was built from cannot change the bundle (or its hashCode).
    public Bundle {
        Objects.requireNonNull(name, "name");
        skus = List.copyOf(skus);
    }
}
