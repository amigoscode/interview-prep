package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.ratelimit.RedisSlidingLog;
import com.amigoscode.ratelimit.support.Calls;
import com.amigoscode.ratelimit.support.RedisSupport;
import com.amigoscode.ratelimit.support.TestClock;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The sliding log is already written, for comparison in Task 4. It must keep working. */
@Tag("baseline")
class SlidingLogIT {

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
    @DisplayName("Sliding log (given): 150 requests at once, exactly 100 served, and the log holds one entry per served request")
    void slidingLogIsExact() {
        RedisSlidingLog limiter = new RedisSlidingLog(redis.newInstance(), clock);

        Calls.Tally tally = Calls.atOnce(limiter, "key-a", Calls.FREE, 150);

        assertThat(tally.allowed()).as("served").isEqualTo(100);
        assertThat(tally.rejected()).as("rejected").isEqualTo(50);
        assertThat(redis.admin().opsForZSet().size("ratelimit:log:key-a")).as("entries in the log").isEqualTo(100);
    }
}
