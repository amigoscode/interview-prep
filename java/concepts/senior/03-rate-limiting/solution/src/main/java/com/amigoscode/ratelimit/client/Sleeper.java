package com.amigoscode.ratelimit.client;

import java.time.Duration;

/** Waits. The real one sleeps; the demo moves its clock instead, and the tests write the wait down. */
@FunctionalInterface
public interface Sleeper {

    Sleeper REAL = duration -> {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    };

    void sleep(Duration duration);
}
