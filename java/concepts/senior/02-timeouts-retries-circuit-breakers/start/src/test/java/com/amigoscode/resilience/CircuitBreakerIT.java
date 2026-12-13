package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.support.IntegrationTest;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 4. The circuit breaker named "pricing". The tests count calls, never time: instead of waiting
 * 5 seconds for the breaker to go half-open, they move it to half-open by hand, which is exactly
 * what the wait does.
 */
@Tag("task4")
class CircuitBreakerIT extends IntegrationTest {

    @Test
    @DisplayName("Circuit breaker: the provider answers 500. After 5 failed calls it opens: 10 price requests send exactly 5 calls")
    void opensAfterFiveFailures() {
        provider.prices().failWith(500);

        for (int i = 0; i < 10; i++) {
            get("/api/prices/sku-1");
        }

        assertThat(pricingBreaker().getState()).as("state of the 'pricing' breaker").isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(provider.prices().calls()).as("calls the provider received for 10 requests").isEqualTo(5);
    }

    @Test
    @DisplayName("Circuit breaker: while it is open, 20 requests fail fast with 503 CIRCUIT_OPEN and the provider receives no call at all")
    void failsFastWhileOpen() {
        provider.prices().failWith(500);
        for (int i = 0; i < 2; i++) {
            get("/api/prices/sku-1");
        }
        int before = provider.prices().calls();

        List<Reply> replies = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            replies.add(get("/api/prices/sku-1"));
        }

        assertThat(provider.prices().calls()).as("calls the provider received while the breaker was open").isEqualTo(before);
        assertThat(replies).extracting(Reply::status).as("statuses").containsOnly(503);
        assertThat(replies).extracting(Reply::code).as("codes").containsOnly("CIRCUIT_OPEN");
    }

    @Test
    @DisplayName("Circuit breaker: half-open, the provider has recovered: 2 trial calls go through, succeed, and the breaker closes")
    void closesWhenTheTrialCallsSucceed() {
        pricingBreaker().transitionToOpenState();
        pricingBreaker().transitionToHalfOpenState();       // what the 5 s wait in the open state does

        Reply first = get("/api/prices/sku-1");
        Reply second = get("/api/prices/sku-1");

        assertThat(first.status()).as("trial call 1 (%s)", first).isEqualTo(200);
        assertThat(second.status()).as("trial call 2 (%s)", second).isEqualTo(200);
        assertThat(provider.prices().calls()).as("calls the provider received").isEqualTo(2);
        assertThat(pricingBreaker().getState()).as("state after 2 successful trial calls").isEqualTo(CircuitBreaker.State.CLOSED);
    }

    @Test
    @DisplayName("Circuit breaker: half-open, the provider still fails: the trial calls fail and the breaker opens again")
    void opensAgainWhenTheTrialCallsFail() {
        provider.prices().failWith(500);
        pricingBreaker().transitionToOpenState();
        pricingBreaker().transitionToHalfOpenState();

        get("/api/prices/sku-1");

        assertThat(pricingBreaker().getState()).as("state after failed trial calls").isEqualTo(CircuitBreaker.State.OPEN);
        assertThat(provider.prices().calls()).as("trial calls the provider received").isEqualTo(2);
    }

    @Test
    @DisplayName("Circuit breaker: the provider answers 400 to 10 requests. A 4xx is not a provider failure: it stays closed, every request answers 502")
    void aFourHundredDoesNotOpenIt() {
        provider.prices().failWith(400);

        List<Reply> replies = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            replies.add(get("/api/prices/sku-1"));
        }

        assertThat(pricingBreaker().getState()).as("state after 10 answers of 400").isEqualTo(CircuitBreaker.State.CLOSED);
        assertThat(provider.prices().calls()).as("calls: one per request, none retried, none blocked").isEqualTo(10);
        assertThat(replies).extracting(Reply::status).as("statuses").containsOnly(502);
    }

    @Test
    @DisplayName("Circuit breaker: 'pricing' counts the last 5 calls, needs at least 5, opens at 50% failed, stays open 5 s, then allows 2 trial calls")
    void configuration() {
        CircuitBreakerConfig config = pricingBreaker().getCircuitBreakerConfig();

        assertThat(config.getSlidingWindowType()).as("sliding window type").isEqualTo(CircuitBreakerConfig.SlidingWindowType.COUNT_BASED);
        assertThat(config.getSlidingWindowSize()).as("sliding window size").isEqualTo(5);
        assertThat(config.getMinimumNumberOfCalls()).as("minimum number of calls").isEqualTo(5);
        assertThat(config.getFailureRateThreshold()).as("failure rate threshold").isEqualTo(50f);
        assertThat(config.getWaitIntervalFunctionInOpenState().apply(1)).as("wait in the open state, ms").isEqualTo(5_000L);
        assertThat(config.getPermittedNumberOfCallsInHalfOpenState()).as("trial calls in half-open").isEqualTo(2);
    }
}
