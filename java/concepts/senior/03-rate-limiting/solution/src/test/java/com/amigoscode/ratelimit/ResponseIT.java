package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.support.Api;
import com.amigoscode.ratelimit.support.HttpTest;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** Task 5. What a client sees, over HTTP, with the token bucket from Task 4 (free plan: 100 per minute). */
@Tag("task5")
@TestPropertySource(properties = "ratelimit.strategy=token-bucket")
class ResponseIT extends HttpTest {

    @Test
    @DisplayName("Over the limit: 429 with Retry-After in seconds, and after waiting that long the next request is served")
    void tooManyRequestsSaysWhenToComeBack() {
        api.flood("key-a", 100);

        Api.Response rejected = api.quote("key-a");
        assertThat(rejected.status()).as("status of request 101").isEqualTo(429);
        assertThat(rejected.header("Retry-After")).as("Retry-After header").isEqualTo("1");

        clock.advance(Duration.ofSeconds(Long.parseLong(rejected.header("Retry-After"))));
        assertThat(api.quote("key-a").status()).as("status after waiting Retry-After").isEqualTo(200);
    }

    @Test
    @DisplayName("Every response carries the draft RateLimit-Policy and RateLimit fields: \"free\";q=100;w=60 and \"free\";a=<left>;w=<seconds>")
    void everyResponseSaysWhereTheClientStands() {
        Api.Response first = api.quote("key-a");
        List<Api.Response> rest = api.flood("key-a", 99);
        Api.Response rejected = api.quote("key-a");

        assertThat(first.header("RateLimit-Policy")).as("RateLimit-Policy").isEqualTo("\"free\";q=100;w=60");
        assertThat(first.header("RateLimit")).as("RateLimit on request 1").matches("\"free\";a=99;w=\\d+");
        assertThat(rest).allSatisfy(response -> assertThat(response.header("RateLimit")).isNotNull());
        assertThat(rejected.header("RateLimit")).as("RateLimit on the 429").matches("\"free\";a=0;w=\\d+");
    }

    @Test
    @DisplayName("The 429 body is application/problem+json of type quota-exceeded, naming the violated policy")
    void theBodySaysWhyInAFormAProgramCanRead() {
        api.flood("key-a", 100);

        Api.Response rejected = api.quote("key-a");

        assertThat(rejected.header("Content-Type")).as("Content-Type").startsWith("application/problem+json");
        assertThat(rejected.body())
                .contains("\"type\":\"https://iana.org/assignments/http-problem-types#quota-exceeded\"")
                .contains("\"status\":429")
                .contains("\"violated-policies\":[\"free\"]");
    }
}
