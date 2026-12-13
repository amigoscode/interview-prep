package com.amigoscode.equality.cart;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** A shopping cart: a HashSet of lines. Nothing to change here. */
public final class Cart {

    private final Set<CartLine> lines = new HashSet<>();

    /** Returns false when the cart already holds an equal line. */
    public boolean add(CartLine line) {
        return lines.add(line);
    }

    public boolean remove(CartLine line) {
        return lines.remove(line);
    }

    public boolean contains(CartLine line) {
        return lines.contains(line);
    }

    public int size() {
        return lines.size();
    }

    public Set<CartLine> lines() {
        return Collections.unmodifiableSet(lines);
    }

    /** The HashSet itself, so ./inspect can show its buckets. */
    public Set<CartLine> backingSet() {
        return lines;
    }
}
