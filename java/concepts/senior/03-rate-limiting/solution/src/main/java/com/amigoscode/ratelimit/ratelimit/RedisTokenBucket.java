package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;
import java.util.List;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;

/**
 * A token bucket in Redis: every subject has a bucket of {@code limit} tokens that refills at
 * {@code limit} tokens per window. A request takes one token. Full bucket: a burst of up to
 * {@code limit}. Empty bucket: one request each time a token drips back in.
 */
public final class RedisTokenBucket implements RateLimiter {

    @SuppressWarnings("rawtypes")
    static final RedisScript<List> SCRIPT = RedisScript.of(new ClassPathResource("scripts/token-bucket.lua"), List.class);

    private final StringRedisTemplate redis;
    private final Clock clock;

    public RedisTokenBucket(StringRedisTemplate redis, Clock clock) {
        this.redis = redis;
        this.clock = clock;
    }

    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        String key = "ratelimit:bucket:" + subject;
        // The time is an argument: the script never asks Redis what time it is. Every instance
        // passes its own clock, and the tests can move time without waiting.
        List<?> result = redis.execute(SCRIPT, List.of(key),
                String.valueOf(policy.limit()),
                String.valueOf(policy.window().toMillis()),
                String.valueOf(clock.millis()));
        boolean allowed = ((Long) result.get(0)) == 1;
        long remaining = (Long) result.get(1);
        // Seconds until one more request fits: the effective window of the RateLimit header, and
        // the Retry-After of a 429.
        long wait = Decision.ceilSeconds((Long) result.get(2));
        return allowed ? Decision.allowed(remaining, wait) : Decision.rejected(wait, wait);
    }
}
