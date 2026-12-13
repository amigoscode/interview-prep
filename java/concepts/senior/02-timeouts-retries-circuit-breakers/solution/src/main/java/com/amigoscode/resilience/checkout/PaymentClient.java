package com.amigoscode.resilience.checkout;

import com.amigoscode.resilience.provider.CircuitOpenException;
import com.amigoscode.resilience.provider.ProviderErrors;
import com.amigoscode.resilience.provider.ProviderTimeoutException;
import com.amigoscode.resilience.provider.ProviderUnavailableException;
import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.resilience.annotation.ConcurrencyLimit;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/** Takes a payment through the provider: POST /payments. */
@Component
public class PaymentClient {

    private record PaymentRequest(long amountCents, String cardToken) {
    }

    private final RestClient http;
    private final CircuitBreaker breaker;

    public PaymentClient(@Qualifier("paymentsRestClient") RestClient http, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.breaker = breakers.circuitBreaker("payments");
    }

    @ConcurrencyLimit(limit = 4, policy = ConcurrencyLimit.ThrottlePolicy.REJECT)
    // Task 3: a POST is only safe to send again because every attempt carries the same
    // Idempotency-Key: the provider answers a repeat with the payment it already took.
    @Retryable(includes = {ProviderTimeoutException.class, ProviderUnavailableException.class},
            maxRetries = 2, delay = 50, multiplier = 2, jitter = 25)
    public Payment charge(String idempotencyKey, long amountCents, String cardToken) {
        try {
            return breaker.executeSupplier(() -> post(idempotencyKey, amountCents, cardToken));
        } catch (CallNotPermittedException e) {
            throw new CircuitOpenException("payments", e);
        }
    }

    private Payment post(String idempotencyKey, long amountCents, String cardToken) {
        try {
            return http.post()
                    .uri("/payments")
                    .header("Idempotency-Key", idempotencyKey)
                    .body(new PaymentRequest(amountCents, cardToken))
                    .retrieve()
                    .body(Payment.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 402) {
                throw new PaymentDeclinedException(e);
            }
            throw ProviderErrors.translate("payments", e);
        } catch (RestClientException e) {
            throw ProviderErrors.translate("payments", e);
        }
    }
}
