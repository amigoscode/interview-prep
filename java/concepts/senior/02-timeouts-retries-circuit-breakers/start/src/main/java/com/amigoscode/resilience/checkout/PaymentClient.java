package com.amigoscode.resilience.checkout;

import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/** Takes a payment through the provider: POST /payments. */
@Component
public class PaymentClient {

    private record PaymentRequest(long amountCents, String cardToken) {
    }

    private final RestClient http;

    public PaymentClient(@Qualifier("paymentsRestClient") RestClient http) {
        this.http = http;
    }

    // TODO Task 3: retries every exception, 3 attempts, no pause. On a POST with no Idempotency-Key.
    @Retryable(maxRetries = 2, delay = 0)
    public Payment charge(long amountCents, String cardToken) {
        return http.post()
                .uri("/payments")
                .body(new PaymentRequest(amountCents, cardToken))
                .retrieve()
                .body(Payment.class);
    }
}
