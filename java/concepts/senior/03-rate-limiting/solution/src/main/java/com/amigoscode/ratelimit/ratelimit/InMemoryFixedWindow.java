package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;
import java.util.concurrent.ConcurrentHashMap;

/**
 * A fixed window counter in this JVM's memory. Correct on one instance. Every instance has its own
 * map, so behind a load balancer each one hands out the full limit.
 */
public final class InMemoryFixedWindow implements RateLimiter {

    private record Window(long start, int count) {
    }

    private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
    private final Clock clock;

    public InMemoryFixedWindow(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        long windowMillis = policy.window().toMillis();
        long now = clock.millis();
        long start = now - Math.floorMod(now, windowMillis);

        // compute() runs the whole read-and-update for one key atomically: two threads cannot both
        // read count 99 and both write 100.
        Window window = windows.compute(subject, (key, old) ->
                old == null || old.start() != start ? new Window(start, 1) : new Window(start, old.count() + 1));

        long reset = Decision.ceilSeconds(start + windowMillis - now);
        if (window.count() > policy.limit()) {
            return Decision.rejected(reset, reset);
        }
        return Decision.allowed(policy.limit() - window.count(), reset);
    }
}
