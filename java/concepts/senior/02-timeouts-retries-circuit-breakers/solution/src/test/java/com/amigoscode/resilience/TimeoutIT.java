package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.resilience.pricing.PricingClient;
import com.amigoscode.resilience.provider.ProviderTimeoutException;
import com.amigoscode.resilience.support.IntegrationTest;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Task 2. The provider holds every call at a gate and never answers until the test releases it.
 * The tests check WHAT happens (an answer, which status, which exception), never how long it took.
 */
@Tag("task2")
class TimeoutIT extends IntegrationTest {

    @Autowired
    private PricingClient pricingClient;

    @Test
    @DisplayName("Timeouts: the provider stops answering. PricingClient.price fails with a ProviderTimeoutException instead of waiting")
    void theClientGivesUp() throws Exception {
        provider.prices().hang();

        CompletableFuture<Object> call = CompletableFuture.supplyAsync(() -> pricingClient.price("sku-1"));
        try {
            call.get(PATIENCE.toSeconds(), TimeUnit.SECONDS);
            fail("PricingClient.price returned a price from a provider that never answered");
        } catch (TimeoutException e) {
            fail("PricingClient.price was still waiting for the provider after " + PATIENCE.toSeconds()
                    + " s. Is a read timeout set (spring.http.clients.read-timeout)?");
        } catch (ExecutionException e) {
            assertThat(e.getCause())
                    .as("what PricingClient.price threw. Translate RestClient's exception with ProviderErrors.translate")
                    .isInstanceOf(ProviderTimeoutException.class);
        }
    }

    @Test
    @DisplayName("Timeouts: the provider stops answering. GET /api/prices/sku-1 answers 504 PROVIDER_TIMEOUT, on purpose, not a 500")
    void aHungProviderIsA504() {
        provider.prices().hang();

        Reply reply = get("/api/prices/sku-1");

        assertThat(reply.status()).as("status of GET /api/prices/sku-1 while the provider hangs (%s)", reply).isEqualTo(504);
        assertThat(reply.code()).isEqualTo("PROVIDER_TIMEOUT");
    }

    @Test
    @DisplayName("Timeouts: the provider answers 503. GET /api/prices/sku-1 answers 503 PROVIDER_UNAVAILABLE, not a 500")
    void aFailingProviderIsA503() {
        provider.prices().failWith(503);

        Reply reply = get("/api/prices/sku-1");

        assertThat(reply.status()).as("status of GET /api/prices/sku-1 while the provider answers 503 (%s)", reply).isEqualTo(503);
        assertThat(reply.code()).isEqualTo("PROVIDER_UNAVAILABLE");
    }

    @Test
    @DisplayName("Timeouts: the provider hangs and 20 customers ask for a price (twice the threads Tomcat has): all 20 get a 503 or 504, and /actuator/health still answers 200")
    void theServiceStaysUp() {
        provider.prices().hang();

        List<CompletableFuture<Reply>> replies = getAtOnce("/api/prices/sku-1", 20);
        boolean allAnswered = becomes(() -> answered(replies).size() == 20);
        Reply health = get("/actuator/health");

        assertThat(allAnswered)
                .withFailMessage("Only %d of 20 requests were answered while the provider hung. The others are stuck"
                        + " on a Tomcat thread that is waiting for the provider.", answered(replies).size())
                .isTrue();
        assertThat(answered(replies)).extracting(Reply::status).as("statuses").allMatch(status -> status == 503 || status == 504);
        assertThat(health.status()).as("GET /actuator/health while the provider still hangs (%s)", health).isEqualTo(200);
    }
}
