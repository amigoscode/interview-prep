package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.ratelimit.Decision;
import com.amigoscode.ratelimit.ratelimit.LimiterFaults;
import com.amigoscode.ratelimit.ratelimit.RedisFixedWindow;
import com.amigoscode.ratelimit.ratelimit.RedisTokenBucket;
import com.amigoscode.ratelimit.support.Calls;
import com.amigoscode.ratelimit.support.RedisSupport;
import com.amigoscode.ratelimit.support.TestClock;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 4. The limit is 100 per minute. Time comes from a test clock that the limiters pass to their
 * Lua scripts, so "one second later" takes no time at all.
 */
@Tag("task4")
class BoundaryIT {

    private static final RedisSupport redis = new RedisSupport();
    private final TestClock clock = new TestClock();

    @BeforeEach
    void emptyRedis() {
        redis.flush();
    }

    @AfterAll
    static void close() {
        redis.close();
    }

    @Test
    @DisplayName("Fixed window: 100 requests at 12:00:59 and 100 more at 12:01:00 all pass: 200 in one second (this documents the burst)")
    void fixedWindowLetsTwiceTheLimitThroughAtTheBoundary() {
        RedisFixedWindow limiter = new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.NONE);

        clock.at(59);
        Calls.Tally before = Calls.inTurn(limiter, "key-a", Calls.FREE, 100);
        clock.at(60);
        Calls.Tally after = Calls.inTurn(limiter, "key-a", Calls.FREE, 100);

        assertThat(before.allowed() + after.allowed()).as("served between 12:00:59 and 12:01:00").isEqualTo(200);
    }

    @Test
    @DisplayName("Token bucket: a full bucket allows a burst of 100 at once, then rejects")
    void fullBucketAllowsABurstOfItsCapacity() {
        RedisTokenBucket limiter = new RedisTokenBucket(redis.newInstance(), clock);

        Calls.Tally tally = Calls.atOnce(limiter, "key-a", Calls.FREE, 150);

        assertThat(tally.allowed()).as("served").isEqualTo(100);
        assertThat(tally.rejected()).as("rejected").isEqualTo(50);
    }

    @Test
    @DisplayName("Token bucket: 100 requests at 12:00:59, then at 12:01:00 only 1 more passes (100 per minute is one token every 0.6 s)")
    void tokenBucketHasNoBoundaryBurst() {
        RedisTokenBucket limiter = new RedisTokenBucket(redis.newInstance(), clock);

        clock.at(59);
        Calls.Tally before = Calls.inTurn(limiter, "key-a", Calls.FREE, 100);
        clock.at(60);
        Calls.Tally after = Calls.inTurn(limiter, "key-a", Calls.FREE, 100);

        assertThat(before.allowed()).as("served at 12:00:59").isEqualTo(100);
        assertThat(after.allowed()).as("served at 12:01:00").isEqualTo(1);
    }

    @Test
    @DisplayName("Token bucket: 30 seconds after emptying it, 50 tokens are back")
    void bucketRefillsAtTheRefillRate() {
        RedisTokenBucket limiter = new RedisTokenBucket(redis.newInstance(), clock);
        Calls.inTurn(limiter, "key-a", Calls.FREE, 100);

        clock.advance(Duration.ofSeconds(30));
        Calls.Tally tally = Calls.inTurn(limiter, "key-a", Calls.FREE, 80);

        assertThat(tally.allowed()).as("served 30 seconds later").isEqualTo(50);
    }

    @Test
    @DisplayName("Token bucket: an hour of silence fills the bucket to 100, never more")
    void bucketNeverHoldsMoreThanItsCapacity() {
        RedisTokenBucket limiter = new RedisTokenBucket(redis.newInstance(), clock);
        limiter.tryAcquire("key-a", Calls.FREE);

        clock.advance(Duration.ofHours(1));
        Calls.Tally tally = Calls.inTurn(limiter, "key-a", Calls.FREE, 200);

        assertThat(tally.allowed()).as("served after an hour of silence").isEqualTo(100);
    }

    @Test
    @DisplayName("Token bucket, 3 instances sharing one Redis: 450 requests at once, exactly 100 served, and a rejection says when to retry")
    void threeInstancesShareOneBucket() {
        List<RedisTokenBucket> instances = List.of(
                new RedisTokenBucket(redis.newInstance(), clock),
                new RedisTokenBucket(redis.newInstance(), clock),
                new RedisTokenBucket(redis.newInstance(), clock));

        Calls.Tally tally = Calls.atOnce(instances, "key-a", Calls.FREE, 450);
        Decision next = instances.getFirst().tryAcquire("key-a", Calls.FREE);

        assertThat(tally.allowed()).as("served").isEqualTo(100);
        assertThat(next.allowed()).as("one more").isFalse();
        assertThat(next.retryAfterSeconds()).as("retry after (seconds): one token takes 0.6 s").isEqualTo(1);
    }
}
