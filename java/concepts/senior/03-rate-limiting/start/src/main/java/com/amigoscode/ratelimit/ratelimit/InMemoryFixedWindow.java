package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;

/**
 * A fixed window counter in this JVM's memory: at most {@code policy.limit()} requests per subject
 * in each window of {@code policy.window()}, with the windows taken from the clock (12:00:00 to
 * 12:00:59, 12:01:00 to 12:01:59, ...).
 */
public final class InMemoryFixedWindow implements RateLimiter {

    private final Clock clock;

    public InMemoryFixedWindow(Clock clock) {
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        // Task 2: count the requests of each subject in the current window, and reject the ones
        // over the limit. For now everything is allowed.
        return Decision.allowed(policy.limit(), policy.window().toSeconds());
    }
}
