package com.amigoscode.ratelimit.ratelimit;

import java.time.Duration;

/**
 * A quota: {@code limit} requests per {@code window}. For the token bucket, {@code limit} is the
 * bucket's capacity (the biggest burst) and a full bucket refills in one {@code window}.
 *
 * @param name the policy name sent to clients in the RateLimit headers, for example "free"
 */
public record Policy(String name, int limit, Duration window) {
}
