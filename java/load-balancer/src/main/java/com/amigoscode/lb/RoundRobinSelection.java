package com.amigoscode.lb;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cycles through the addresses in order. The counter is atomic so it is safe even if the
 * strategy were called outside the balancer's lock; floorMod keeps it correct after the int
 * wraps around, which it will after two billion requests.
 */
public final class RoundRobinSelection implements SelectionStrategy {

    private final AtomicInteger next;

    public RoundRobinSelection() {
        this(0);
    }

    /** Package-private so a test can start next to Integer.MAX_VALUE and watch the wrap. */
    RoundRobinSelection(int start) {
        this.next = new AtomicInteger(start);
    }

    @Override
    public String select(List<String> addresses) {
        int index = Math.floorMod(next.getAndIncrement(), addresses.size());
        return addresses.get(index);
    }
}
