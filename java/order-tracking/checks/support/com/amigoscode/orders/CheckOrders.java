package com.amigoscode.orders;

import org.junit.jupiter.api.BeforeEach;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;

/**
 * What the checks for Tasks 1 to 4 share: a tracker on a clock that starts at T0, and a quick way to
 * build events. Named CheckOrders so it never clashes with a class of your own.
 */
abstract class CheckOrders {

    static final Instant T0 = Instant.parse("2026-09-19T18:00:00Z");
    static final Duration PROMISE = Duration.ofMinutes(30);

    CheckClock clock;
    OrderTracker tracker;
    AtomicInteger ids = new AtomicInteger();

    @BeforeEach
    void setUp() {
        clock = new CheckClock(T0);
        tracker = new OrderTracker(clock);
    }

    /** An event for an order placed at T0 at restaurant r1 in zone berlin-mitte. */
    OrderEvent event(String orderId, long sequence, OrderState state) {
        return event(orderId, sequence, state, "r1", "berlin-mitte", T0);
    }

    OrderEvent event(String orderId, long sequence, OrderState state, String restaurant, String zone, Instant placedAt) {
        return new OrderEvent("e" + ids.incrementAndGet(), orderId, sequence, state, clock.instant(),
                new OrderDetails(restaurant, zone, placedAt, placedAt.plus(PROMISE)));
    }

    /** Every pair of states the rule allows, as "FROM->TO". */
    static List<String> moves(BiPredicate<OrderState, OrderState> rule) {
        List<String> allowed = new ArrayList<>();
        for (OrderState from : OrderState.values()) {
            for (OrderState to : OrderState.values()) {
                if (rule.test(from, to)) allowed.add(from + "->" + to);
            }
        }
        return allowed;
    }
}
