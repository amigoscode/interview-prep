package com.amigoscode.ratelimit;

/**
 * One client's bucket. Refill is computed lazily from the elapsed time, so there is no
 * background thread and nothing to schedule: the bucket is only ever touched by tryAcquire.
 * Mutable state is guarded by the bucket's own monitor, so clients never contend with each
 * other, only with themselves.
 */
final class TokenBucket {

    /**
     * A double cannot hold 0.1 exactly: ten refills of 0.1 token add up to 0.9999999999999999.
     * Without this tolerance, a client that calls every 100 ms at 1 token per second would get
     * its token one call late. One billionth of a token is far above that rounding error and far
     * below anything a client could notice.
     */
    private static final double EPSILON = 1e-9;

    private final int capacity;
    private final double refillPerNano;
    private double tokens;        // guarded by this
    private long lastRefillNanos; // guarded by this

    TokenBucket(int capacity, double refillPerSecond, long nowNanos) {
        this.capacity = capacity;
        this.refillPerNano = refillPerSecond / 1_000_000_000.0;
        this.tokens = capacity;   // a new client starts with a full bucket
        this.lastRefillNanos = nowNanos;
    }

    synchronized boolean tryAcquire(long nowNanos) {
        refill(nowNanos);
        if (tokens >= 1.0 - EPSILON) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }

    private void refill(long nowNanos) {
        long elapsed = nowNanos - lastRefillNanos;
        if (elapsed <= 0) return;                       // clock did not move (or moved back)
        tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
        lastRefillNanos = nowNanos;
    }
}
