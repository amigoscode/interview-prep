package com.amigoscode.ratelimit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 1: Fixed Budget. Run with: ./mvnw test -Dcheck=1 */
class Task1FixedBudgetCheck {

    CheckClock clock;

    @BeforeEach
    void setUp() {
        clock = new CheckClock(Instant.parse("2026-09-19T10:00:00Z"));
    }


    @Test
    void allowsUpToBucketSizeThenRejects() {
        RateLimiter limiter = new RateLimiter(3, 0, clock);
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isTrue();
        assertThat(limiter.tryAcquire("alice")).isFalse();
        assertThat(limiter.tryAcquire("alice")).isFalse();
    }

    @Test
    void rejectsBadConfiguration() {
        assertThatThrownBy(() -> new RateLimiter(0, 1, clock)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(-1, 1, clock)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(1, -1, clock)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(1, 1, null)).isInstanceOf(NullPointerException.class);
    }

    /** NaN < 0 is false, so a plain "rate < 0" check lets NaN in, and then nothing ever refills. */
    @Test
    void rejectsARefillRateThatIsNotAFiniteNumber() {
        assertThatThrownBy(() -> new RateLimiter(1, Double.NaN, clock)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(1, Double.POSITIVE_INFINITY, clock)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsAMissingOrBlankClientId() {
        RateLimiter limiter = new RateLimiter(1, 1, clock);
        assertThatThrownBy(() -> limiter.tryAcquire(null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryAcquire("")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> limiter.tryAcquire(" ")).isInstanceOf(IllegalArgumentException.class);
    }
}
