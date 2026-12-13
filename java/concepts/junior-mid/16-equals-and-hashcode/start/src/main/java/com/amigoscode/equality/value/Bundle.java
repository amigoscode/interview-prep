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

    // TODO Task 4: the record keeps the list it was given. Whoever made that list can still change it.
    public Bundle {
        Objects.requireNonNull(name, "name");
    }
}
