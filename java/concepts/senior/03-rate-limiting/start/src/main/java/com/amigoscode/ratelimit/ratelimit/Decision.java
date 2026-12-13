package com.amigoscode.ratelimit.ratelimit;

/**
 * What a limiter decided about one request.
 *
 * @param allowed           serve it, or answer 429
 * @param remaining         requests still available right now; -1 when nothing is being limited
 * @param windowSeconds     the "effective window" of the IETF RateLimit draft: within this many
 *                          seconds the client can use no more than {@code remaining} requests
 * @param retryAfterSeconds when rejected: seconds until a request can succeed again
 */
public record Decision(boolean allowed, long remaining, long windowSeconds, long retryAfterSeconds) {

    public static Decision allowed(long remaining, long windowSeconds) {
        return new Decision(true, remaining, windowSeconds, 0);
    }

    public static Decision rejected(long windowSeconds, long retryAfterSeconds) {
        return new Decision(false, 0, windowSeconds, Math.max(1, retryAfterSeconds));
    }

    /** No limiter at all: everything is allowed and there is nothing to report. */
    public static Decision unlimited() {
        return new Decision(true, -1, 0, 0);
    }

    /** Milliseconds rounded up to whole seconds, which is what HTTP headers carry. */
    public static long ceilSeconds(long millis) {
        return Math.max(0, (millis + 999) / 1000);
    }
}
