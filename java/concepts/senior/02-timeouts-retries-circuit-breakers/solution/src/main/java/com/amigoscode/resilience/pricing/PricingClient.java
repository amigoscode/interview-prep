package com.amigoscode.resilience.pricing;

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

/** Asks the provider for a price: GET /prices/{sku}. */
@Component
public class PricingClient {

    private record ProviderPrice(String sku, long amountCents) {
    }

    private final RestClient http;
    private final CircuitBreaker breaker;

    public PricingClient(@Qualifier("pricingRestClient") RestClient http, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.breaker = breakers.circuitBreaker("pricing");
    }

    // Task 5: at most 4 price lookups wait on the provider at once. The 5th is turned away at once
    // (InvocationRejectedException) instead of taking another Tomcat thread with it.
    @ConcurrencyLimit(limit = 4, policy = ConcurrencyLimit.ThrottlePolicy.REJECT)
    // Task 3: a GET is idempotent, so a timeout or a 5xx is worth trying again. 3 attempts in all,
    // 50 ms then 100 ms apart, give or take up to 25 ms of jitter. A 4xx is never retried.
    @Retryable(includes = {ProviderTimeoutException.class, ProviderUnavailableException.class},
            maxRetries = 2, delay = 50, multiplier = 2, jitter = 25)
    public Price price(String sku) {
        try {
            // Task 4: every attempt goes through the breaker. When it is open, nothing is sent.
            return breaker.executeSupplier(() -> fetch(sku));
        } catch (CallNotPermittedException e) {
            throw new CircuitOpenException("pricing", e);
        }
    }

    private Price fetch(String sku) {
        try {
            ProviderPrice price = http.get()
                    .uri("/prices/{sku}", sku)
                    .retrieve()
                    .body(ProviderPrice.class);
            return Price.fresh(sku, price.amountCents());
        } catch (HttpClientErrorException.NotFound e) {
            throw new UnknownProductException(sku, e);
        } catch (RestClientException e) {
            // Task 2: say what kind of failure it was (timeout, unavailable, rejected).
            throw ProviderErrors.translate("pricing", e);
        }
    }
}
