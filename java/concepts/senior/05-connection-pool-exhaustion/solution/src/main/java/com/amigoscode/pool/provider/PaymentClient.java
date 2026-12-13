package com.amigoscode.pool.provider;

import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Takes a payment over HTTP. Blocks until the provider answers: on a slow day, that is a long time.
 * The idempotency key makes a repeated call safe: the provider answers with the first payment
 * instead of charging again. Nothing to change here.
 */
@Component
public class PaymentClient {

    public record PaymentResult(String paymentId, long amountCents, String status) {
    }

    private final RestClient http;

    public PaymentClient(@Qualifier("providerRestClient") RestClient http) {
        this.http = http;
    }

    public PaymentResult charge(UUID idempotencyKey, long amountCents) {
        try {
            return http.post()
                    .uri("/payments")
                    .header("Idempotency-Key", idempotencyKey.toString())
                    .body(Map.of("amountCents", amountCents))
                    .retrieve()
                    .body(PaymentResult.class);
        } catch (RestClientException e) {
            throw new ProviderException("The payment provider did not confirm the payment: " + e.getMessage(), e);
        }
    }
}
