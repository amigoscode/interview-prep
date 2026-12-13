package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Baseline. With a healthy provider everything works, in start/ and in solution/. Keep it that way. */
@Tag("baseline")
class BaselineIT extends IntegrationTest {

    @Test
    @DisplayName("Healthy provider: GET /api/prices/sku-1 answers 200 with the provider's price, after one call")
    void priceFromTheProvider() {
        Reply reply = get("/api/prices/sku-1");

        assertThat(reply.status()).as("status, body: %s", reply.body()).isEqualTo(200);
        assertThat(reply.field("amountCents")).isEqualTo("2499");
        assertThat(reply.field("source")).isEqualTo("provider");
        assertThat(provider.prices().calls()).as("calls the provider received").isEqualTo(1);
    }

    @Test
    @DisplayName("Healthy provider: POST /api/checkout answers 201, the order is PAID and the provider took exactly 1 payment")
    void checkoutTakesOnePayment() {
        Reply reply = checkout("sku-1", "tok_visa");

        assertThat(reply.status()).as("status, body: %s", reply.body()).isEqualTo(201);
        assertThat(reply.field("status")).isEqualTo("PAID");
        assertThat(provider.paymentsTaken()).as("payments the provider took").hasSize(1);
        assertThat(provider.paymentsTaken().get(0).amountCents()).isEqualTo(2_499);
    }

    @Test
    @DisplayName("GET /api/catalogue needs nothing from the provider and answers 200")
    void catalogue() {
        Reply reply = get("/api/catalogue");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.body()).contains("sku-1", "sku-2", "sku-3");
        assertThat(provider.calls()).as("calls the provider received").isEmpty();
    }
}
