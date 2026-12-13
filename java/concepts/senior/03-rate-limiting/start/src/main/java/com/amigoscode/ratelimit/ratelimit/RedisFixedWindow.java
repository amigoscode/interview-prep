package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;
import org.springframework.data.redis.core.StringRedisTemplate;

/**
 * A fixed window counter in Redis, shared by every instance: one counter per subject, for example
 * ratelimit:fixed:key-a. The first request of a window creates it with a TTL of one window; when
 * Redis deletes it, the next window starts. THE BUG IS HERE (Task 3).
 */
public final class RedisFixedWindow implements RateLimiter {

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
        String key = "ratelimit:fixed:" + subject;

        // Count the request: INCR is atomic, so two instances never lose a count.
        long count = redis.opsForValue().increment(key);
        faults.afterCount(key);

        // The first request of a window starts the window: the counter lives for one window.
        if (count == 1) {
            redis.expire(key, policy.window());
        }

        Long ttl = redis.getExpire(key);
        long reset = ttl == null || ttl < 0 ? policy.window().toSeconds() : ttl;
        if (count > policy.limit()) {
            return Decision.rejected(reset, reset);
        }
        return Decision.allowed(policy.limit() - count, reset);
    }
}
