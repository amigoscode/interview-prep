package com.amigoscode.ratelimit.client;

import java.time.Duration;
import java.util.function.DoubleSupplier;

/**
 * The client library a customer would use to call the quotes API. What it does after a 429 decides
 * whether a busy moment calms down or turns into a retry storm.
 */
public final class QuotesClient {

    public static final int MAX_ATTEMPTS = 10;

    /** The final answer, and how many requests it took to get it. */
    public record Result(int status, String body, int attempts) {
    }

    private final Transport transport;
    private final Sleeper sleeper;
    private final DoubleSupplier random;

    /**
     * @param random returns a number from 0 (inclusive) to 1 (exclusive); Math::random in real use
     */
    public QuotesClient(Transport transport, Sleeper sleeper, DoubleSupplier random) {
        this.transport = transport;
        this.sleeper = sleeper;
        this.random = random;
    }

    public Result quote(String symbol) {
        for (int attempt = 1; ; attempt++) {
            Transport.Response response = transport.get("/api/quotes/" + symbol);
            if (response.status() != 429 || attempt == MAX_ATTEMPTS) {
                return new Result(response.status(), response.body(), attempt);
            }
            // Too many requests: try again straight away.
        }
    }
}
