package com.amigoscode.money;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.money.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The HTTP contract. These pass from the start and must keep passing, whatever you change. */
@Tag("baseline")
class HttpContractIT extends IntegrationTest {

    @Test
    @DisplayName("HTTP: a payment is captured: 201, with an id and status CAPTURED")
    void aPaymentIsCaptured() {
        Reply reply = capture("\"19.99\"");

        assertThat(reply.status()).as("status").isEqualTo(201);
        assertThat(reply.get("id").asLong()).as("id").isEqualTo(1);
        assertThat(reply.get("status").asString()).as("payment status").isEqualTo("CAPTURED");
    }

    @Test
    @DisplayName("HTTP: a refund on a payment that does not exist returns 404 PAYMENT_NOT_FOUND")
    void refundOnAnUnknownPayment() {
        Reply reply = post("/api/payments/99/refunds", "{\"amount\":\"1.00\"}");

        assertThat(reply.status()).as("status").isEqualTo(404);
        assertThat(reply.get("code").asString()).isEqualTo("PAYMENT_NOT_FOUND");
    }

    @Test
    @DisplayName("HTTP: a refund larger than the amount captured returns 422 REFUND_EXCEEDS_CAPTURED")
    void refundLargerThanCaptured() {
        capture("\"19.99\"");

        Reply reply = post("/api/payments/1/refunds", "{\"amount\":\"20.00\"}");

        assertThat(reply.status()).as("status").isEqualTo(422);
        assertThat(reply.get("code").asString()).isEqualTo("REFUND_EXCEEDS_CAPTURED");
    }
}
