package com.amigoscode.ratelimit.client;

import java.time.Duration;
import java.util.Optional;
import java.util.function.DoubleSupplier;

/**
 * The client library a customer would use to call the quotes API. What it does after a 429 decides
 * whether a busy moment calms down or turns into a retry storm.
 */
public final class QuotesClient {

    public static final int MAX_ATTEMPTS = 3;

    /** First backoff when the server did not say how long to wait. It doubles on every attempt. */
    static final Duration BASE_BACKOFF = Duration.ofMillis(500);

    /** Never wait longer than this for one retry: give the error to the caller instead. */
    static final Duration MAX_WAIT = Duration.ofSeconds(30);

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
            if (!retryable(response.status()) || attempt == MAX_ATTEMPTS) {
                return new Result(response.status(), response.body(), attempt);
            }
            // Task 5: wait before trying again. The server's Retry-After first; if it sent none,
            // exponential backoff with full jitter, so clients that failed together do not all come
            // back at the same moment.
            Optional<Duration> serverSaid = retryAfter(response);
            Duration wait = serverSaid.isPresent() ? serverSaid.get() : backoff(attempt);
            if (wait.compareTo(MAX_WAIT) > 0) {
                return new Result(response.status(), response.body(), attempt);
            }
            sleeper.sleep(wait);
        }
    }

    /** 429 and 503 mean "not now". A 400 or a 401 will fail again, however often you send it. */
    private static boolean retryable(int status) {
        return status == 429 || status == 503;
    }

    private static Optional<Duration> retryAfter(Transport.Response response) {
        try {
            return Optional.ofNullable(response.retryAfter())
                    .map(String::strip)
                    .map(Long::parseLong)
                    .map(Duration::ofSeconds);
        } catch (NumberFormatException e) {
            // Retry-After can also be an HTTP date. This server never sends one: fall back to backoff.
            return Optional.empty();
        }
    }

    /** Full jitter: a random wait between 0 and 500 ms, 1 s, 2 s, ... for attempt 1, 2, 3, ... */
    private Duration backoff(int attempt) {
        long ceiling = BASE_BACKOFF.toMillis() << (attempt - 1);
        return Duration.ofMillis((long) (ceiling * random.getAsDouble()));
    }
}
