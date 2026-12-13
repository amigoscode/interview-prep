package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.support.Api;
import com.amigoscode.ratelimit.support.HttpTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The API itself. These pass from the start and must stay green whatever you change. */
@Tag("baseline")
class QuoteApiIT extends HttpTest {

    @Test
    @DisplayName("API: a known API key gets a quote (200, JSON)")
    void knownKeyGetsAQuote() {
        Api.Response response = api.quote("key-a");

        assertThat(response.status()).as("status (body: " + response.body() + ")").isEqualTo(200);
        assertThat(response.body()).contains("\"symbol\":\"ACME\"").contains("\"price\"");
    }

    @Test
    @DisplayName("API: an unknown API key gets 401, and the quote engine never sees it")
    void unknownKeyIsRefused() {
        Api.Response response = api.quote("key-nobody-issued");

        assertThat(response.status()).as("status").isEqualTo(401);
        assertThat(source.servedInOrder()).as("requests that reached the quote engine").isEmpty();
    }
}
