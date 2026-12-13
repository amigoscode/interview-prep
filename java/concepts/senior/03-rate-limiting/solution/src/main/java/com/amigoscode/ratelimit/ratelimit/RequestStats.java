package com.amigoscode.ratelimit.ratelimit;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/**
 * Counts served and rejected requests per client in Redis (stats:key-a and so on), so ./inspect can
 * show them for all instances together. Best effort: if Redis is down the counts are simply lost.
 */
@Component
public class RequestStats {

    private final StringRedisTemplate redis;

    public RequestStats(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public void record(String client, String outcome) {
        try {
            redis.opsForHash().increment("stats:" + client, outcome, 1);
        } catch (RuntimeException e) {
            // Statistics must never break a request.
        }
    }
}
