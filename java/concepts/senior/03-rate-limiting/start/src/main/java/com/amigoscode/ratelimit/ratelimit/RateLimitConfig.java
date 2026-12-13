package com.amigoscode.ratelimit.ratelimit;

import java.time.Clock;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.core.StringRedisTemplate;

/** Builds the limiter that ratelimit.strategy asks for. */
@Configuration
public class RateLimitConfig {

    /** All time comes from here, so the demo and the tests can move it. Never from Redis, never from sleeping. */
    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    LimiterFaults limiterFaults(@Value("${ratelimit.faults.crash-after-first-count:false}") boolean crash) {
        return crash ? LimiterFaults.crashOnce() : LimiterFaults.NONE;
    }

    @Bean
    RateLimiter rateLimiter(RateLimitProperties properties, StringRedisTemplate redis, Clock clock, LimiterFaults faults) {
        return switch (properties.strategy()) {
            case NONE -> new NoLimit();
            case IN_MEMORY -> new InMemoryFixedWindow(clock);
            case FIXED_WINDOW -> new RedisFixedWindow(redis, clock, faults);
            case SLIDING_LOG -> new RedisSlidingLog(redis, clock);
            case TOKEN_BUCKET -> new RedisTokenBucket(redis, clock);
        };
    }

    @Bean
    ClientAddress clientAddress(RateLimitProperties properties) {
        return new ClientAddress(properties.trustedProxies());
    }
}
