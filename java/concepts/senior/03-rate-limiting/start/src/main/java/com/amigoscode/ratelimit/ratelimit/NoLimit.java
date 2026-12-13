package com.amigoscode.ratelimit.ratelimit;

/** No rate limiting at all: every request is allowed. */
public final class NoLimit implements RateLimiter {

    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        return Decision.unlimited();
    }
}
