package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * A sliding window log: a sorted set with one entry per served request, scored by its time. Exact,
 * and it costs memory per request. Already written, so you can compare it with the others.
 */
public final class RedisSlidingLog implements RateLimiter {

    @SuppressWarnings("rawtypes")
    static final RedisScript<List> SCRIPT = RedisScript.of(new ClassPathResource("scripts/sliding-log.lua"), List.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisSlidingLog(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        String key = "ratelimit:log:" + subject;
        List<?> result = redis.execute(SCRIPT, List.of(key),
                String.valueOf(policy.limit()),
                String.valueOf(policy.window().toMillis()),
                String.valueOf(clock.millis()),
                UUID.randomUUID().toString());
        boolean allowed = ((Long) result.get(0)) == 1;
        long remaining = (Long) result.get(1);
        // Seconds until one more request fits: the effective window of the RateLimit header, and
        // the Retry-After of a 429.
        long wait = Decision.ceilSeconds((Long) result.get(2));
        return allowed ? Decision.allowed(remaining, wait) : Decision.rejected(wait, wait);
    }
}
