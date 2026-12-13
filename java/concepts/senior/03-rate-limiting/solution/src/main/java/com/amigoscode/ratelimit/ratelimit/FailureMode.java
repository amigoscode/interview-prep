package com.amigoscode.ratelimit.ratelimit;

/** What the filter does when the limiter cannot reach Redis. */
public enum FailureMode {

    /** Serve the request without a limit. Availability first. */
    OPEN,

    /** Refuse the request with 503. Protection first. */
    CLOSED
}
