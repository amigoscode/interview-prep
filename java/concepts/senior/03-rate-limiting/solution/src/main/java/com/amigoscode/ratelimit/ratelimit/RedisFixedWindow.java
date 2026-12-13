package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * A fixed window counter in Redis, shared by every instance. One key per subject per window, for
 * example ratelimit:fixed:key-a:1767268800 for the minute that starts at 12:00:00.
 */
public final class RedisFixedWindow implements RateLimiter {

    static final RedisScript<Long> SCRIPT = RedisScript.of(new ClassPathResource("scripts/fixed-window.lua"), Long.class);

    private final StringRedisTemplate redis;
    private final Clock clock;
    private final LimiterFaults faults;

    public RedisFixedWindow(StringRedisTemplate redis, Clock clock, LimiterFaults faults) {
        this.redis = redis;
        this.clock = clock;
        this.faults = faults;
    }

    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        long windowMillis = policy.window().toMillis();
        long now = clock.millis();
        long start = now - Math.floorMod(now, windowMillis);
        // The window comes from the application's clock and is part of the key. Every instance
        // agrees on which minute it is, and the next minute is a new key whatever happens to this one.
        String key = "ratelimit:fixed:" + subject + ":" + (start / 1000);

        // INCR and EXPIRE in one script: Redis runs it as one step, so there is no moment where the
        // counter exists without a TTL.
        long count = redis.execute(SCRIPT, List.of(key), String.valueOf(policy.window().toSeconds()));
        faults.afterCount(key);

        long reset = Decision.ceilSeconds(start + windowMillis - now);
        if (count > policy.limit()) {
            return Decision.rejected(reset, reset);
        }
        return Decision.allowed(policy.limit() - count, reset);
    }
}
