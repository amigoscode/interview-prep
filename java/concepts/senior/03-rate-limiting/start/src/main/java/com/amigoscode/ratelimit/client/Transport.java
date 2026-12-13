package com.amigoscode.ratelimit.client;

/** Sends one GET to the quotes API. The real one is {@link HttpTransport}; tests use a scripted one. */
public interface Transport {

    /**
     * @param retryAfter the Retry-After header as sent, or null
     */
    record Response(int status, String retryAfter, String body) {
    }

    Response get(String path);
}
