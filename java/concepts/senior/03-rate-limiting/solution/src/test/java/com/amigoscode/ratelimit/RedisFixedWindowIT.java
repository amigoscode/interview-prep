package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.ratelimit.ratelimit.LimiterFaults;
import com.amigoscode.ratelimit.ratelimit.RedisFixedWindow;
import com.amigoscode.ratelimit.support.Calls;
import com.amigoscode.ratelimit.support.RedisSupport;
import com.amigoscode.ratelimit.support.TestClock;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 3. The fixed window, against a real Redis. Each RedisFixedWindow is one application instance. */
@Tag("task3")
class RedisFixedWindowIT {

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
    @DisplayName("Redis fixed window, 3 instances sharing one Redis: 450 requests at once, exactly 100 served")
    void threeInstancesShareOneLimit() {
        List<RedisFixedWindow> instances = List.of(
                new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.NONE),
                new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.NONE),
                new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.NONE));

        Calls.Tally tally = Calls.atOnce(instances, "key-a", Calls.FREE, 450);

        assertThat(tally.allowed()).as("served").isEqualTo(100);
        assertThat(tally.rejected()).as("rejected").isEqualTo(350);
    }

    @Test
    @DisplayName("Crash right after counting: the counter still has a TTL, so Redis will delete it")
    void aCrashLeavesNoKeyWithoutATtl() {
        RedisFixedWindow limiter = new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.crashOnce());

        assertThatThrownBy(() -> limiter.tryAcquire("key-a", Calls.FREE)).isInstanceOf(LimiterFaults.SimulatedCrash.class);
        Calls.inTurn(limiter, "key-a", Calls.FREE, 5);

        Set<String> keys = redis.keys("ratelimit:*");
        assertThat(keys).as("limiter keys").isNotEmpty();
        for (String key : keys) {
            assertThat(redis.ttl(key)).as("TTL of " + key + " in seconds (-1 = never expires)").isPositive();
        }
    }

    @Test
    @DisplayName("Crash right after counting: key A is over its limit for the rest of the minute, then served again in the next one")
    void aCrashDoesNotLockTheClientOut() {
        RedisFixedWindow limiter = new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.crashOnce());
        clock.at(10);

        assertThatThrownBy(() -> limiter.tryAcquire("key-a", Calls.FREE)).isInstanceOf(LimiterFaults.SimulatedCrash.class);
        Calls.inTurn(limiter, "key-a", Calls.FREE, 120);
        assertThat(limiter.tryAcquire("key-a", Calls.FREE).allowed()).as("allowed at 12:00:10, over the limit").isFalse();

        clock.at(60);
        assertThat(limiter.tryAcquire("key-a", Calls.FREE).allowed()).as("allowed at 12:01:00, the next minute").isTrue();
    }

    @Test
    @DisplayName("The fixed window is one Lua script (scripts/fixed-window.lua), cached in Redis under its SHA1 after the first request")
    void theScriptIsCachedBySha() throws IOException {
        String sha1 = sha1Of("scripts/fixed-window.lua");
        RedisFixedWindow limiter = new RedisFixedWindow(redis.newInstance(), clock, LimiterFaults.NONE);

        limiter.tryAcquire("key-a", Calls.FREE);

        assertThat(redis.scriptCached(sha1)).as("script " + sha1 + " in the Redis script cache").isTrue();
    }

    private static String sha1Of(String resource) throws IOException {
        try (InputStream in = RedisFixedWindowIT.class.getClassLoader().getResourceAsStream(resource)) {
            assertThat(in).as(resource + " on the classpath (src/main/resources/" + resource + ")").isNotNull();
            return sha1Hex(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        }
    }

    /** The same SHA1 Redis gives a script: of its text, as UTF-8. */
    private static String sha1Hex(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-1").digest(text.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
