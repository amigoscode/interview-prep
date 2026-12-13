package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.client.QuotesClient;
import com.amigoscode.ratelimit.client.Transport;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 5. Unit tests for the client library: no HTTP, no Redis. The server is a script of
 * responses, and waiting only writes the wait down.
 */
@Tag("task5")
class QuotesClientTest {

    private final List<Duration> waits = new ArrayList<>();

    @Test
    @DisplayName("Client: on a 429 it waits the Retry-After seconds before it tries again")
    void waitsWhatTheServerAsks() {
        ScriptedServer server = new ScriptedServer(tooMany("7"), ok());

        QuotesClient.Result result = new QuotesClient(server, waits::add, () -> 0.5).quote("ACME");

        assertThat(result.status()).as("final status").isEqualTo(200);
        assertThat(result.attempts()).as("requests sent").isEqualTo(2);
        assertThat(waits).as("waits between requests").containsExactly(Duration.ofSeconds(7));
    }

    @Test
    @DisplayName("Client: while the server keeps saying 429 it stops after 3 requests, instead of hammering it")
    void givesUpAfterThreeAttempts() {
        ScriptedServer server = new ScriptedServer(tooMany("1"));

        QuotesClient.Result result = new QuotesClient(server, waits::add, () -> 0.5).quote("ACME");

        assertThat(result.status()).as("final status").isEqualTo(429);
        assertThat(server.requests).as("requests sent").isEqualTo(3);
        assertThat(waits).as("waits between requests").containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(1));
    }

    @Test
    @DisplayName("Client: a 503 without Retry-After is retried with exponential backoff and full jitter (random share of 0.5 s, then of 1 s)")
    void backsOffExponentiallyWithJitter() {
        ScriptedServer server = new ScriptedServer(unavailable(), unavailable(), ok());

        QuotesClient.Result result = new QuotesClient(server, waits::add, () -> 0.5).quote("ACME");

        assertThat(result.status()).as("final status").isEqualTo(200);
        assertThat(waits).as("waits between requests").containsExactly(Duration.ofMillis(250), Duration.ofMillis(500));
    }

    private static Transport.Response tooMany(String retryAfter) {
        return new Transport.Response(429, retryAfter, "{\"status\":429}");
    }

    private static Transport.Response unavailable() {
        return new Transport.Response(503, null, "{\"status\":503}");
    }

    private static Transport.Response ok() {
        return new Transport.Response(200, null, "{\"symbol\":\"ACME\",\"price\":101.25}");
    }

    /** Plays back a script of responses. The last one repeats for ever. */
    private static final class ScriptedServer implements Transport {

        private final Deque<Response> script;
        private int requests;

        ScriptedServer(Response... responses) {
            this.script = new ArrayDeque<>(List.of(responses));
        }

        @Override
        public Response get(String path) {
            requests++;
            return script.size() > 1 ? script.poll() : script.peek();
        }
    }
}
