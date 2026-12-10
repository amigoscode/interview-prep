package com.amigoscode.ratelimit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 3: Per-Client Isolation. Run with: ./mvnw test -Dcheck=3 */
class Task3IsolationCheck {

    CheckClock clock;

    @BeforeEach
    void setUp() {
        clock = new CheckClock(Instant.parse("2026-09-19T10:00:00Z"));
    }


    @Test
    void clientsDoNotShareABucket() {
        RateLimiter limiter = new RateLimiter(1, 0, clock);
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isFalse();
        assertThat(limiter.tryAcquire("bob")).isTrue();
    }
}
