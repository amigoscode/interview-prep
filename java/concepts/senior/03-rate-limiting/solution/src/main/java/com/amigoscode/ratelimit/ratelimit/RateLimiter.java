package com.amigoscode.ratelimit.ratelimit;

/** Decides whether one more request from {@code subject} fits in its {@link Policy}, and counts it. */
public interface RateLimiter {

    /**
     * @param subject who is asking: an API key such as {@code key-a}, or {@code ip:203.0.113.7}
     *                for a request without one
     */
    Decision tryAcquire(String subject, Policy policy);
}
