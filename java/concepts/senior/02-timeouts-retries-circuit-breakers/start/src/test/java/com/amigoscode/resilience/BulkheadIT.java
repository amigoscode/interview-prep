package com.amigoscode.resilience;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.resilience.support.IntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Task 5. A provider that is slow, not dead: the read timeout is raised to 30 s for these tests,
 * so the timeout cannot rescue anyone while the provider holds the calls. Only a limit on how many
 * calls may wait at once keeps the other endpoints alive.
 */
@Tag("task5")
@TestPropertySource(properties = "spring.http.clients.read-timeout=30s")
class BulkheadIT extends IntegrationTest {

    @Test
    @DisplayName("Bulkhead: the provider is slow and 12 customers ask for a price. 4 calls wait on the provider; the other 8 are answered 503 PROVIDER_BUSY at once")
    void onlyFourWait() {
        provider.prices().hang();

        List<CompletableFuture<Reply>> replies = getAtOnce("/api/prices/sku-1", 12);
        boolean eightAnswered = becomes(() -> answered(replies).size() >= 8);

        assertThat(eightAnswered)
                .withFailMessage("While the provider held its calls, %d of 12 requests were answered and the provider was"
                        + " holding %d calls. Nothing turned the extra requests away.", answered(replies).size(), provider.prices().inProgress())
                .isTrue();
        waitUntilSteady(Duration.ofMillis(200), () -> provider.prices().inProgress() == 4);
        assertThat(provider.prices().calls()).as("calls that reached the provider").isEqualTo(4);
        assertThat(answered(replies)).as("requests answered while the provider held its calls").hasSize(8);
        assertThat(answered(replies)).extracting(Reply::code).as("codes").containsOnly("PROVIDER_BUSY");
        assertThat(answered(replies)).extracting(Reply::status).as("statuses").containsOnly(503);
    }

    @Test
    @DisplayName("Bulkhead: while 4 price lookups wait on the slow provider, /actuator/health and /api/catalogue both answer 200")
    void theRestKeepsWorking() {
        provider.prices().hang();
        List<CompletableFuture<Reply>> replies = getAtOnce("/api/prices/sku-1", 12);
        becomes(() -> answered(replies).size() >= 8 || server.busy() == server.maxThreads());

        Reply health = get("/actuator/health");
        Reply catalogue = get("/api/catalogue");

        assertThat(health.status()).as("GET /actuator/health (%s)", health).isEqualTo(200);
        assertThat(catalogue.status()).as("GET /api/catalogue (%s)", catalogue).isEqualTo(200);
        assertThat(provider.prices().inProgress()).as("price lookups still waiting on the provider").isEqualTo(4);
    }

    @Test
    @DisplayName("Bulkhead: once the provider answers, the permits come back: 6 more lookups in a row all answer 200")
    void thePermitsComeBack() {
        provider.prices().hang();
        List<CompletableFuture<Reply>> replies = getAtOnce("/api/prices/sku-1", 6);
        becomes(() -> provider.prices().inProgress() >= 4);
        provider.prices().release();
        replies.forEach(CompletableFuture::join);

        for (int i = 0; i < 6; i++) {
            Reply reply = get("/api/prices/sku-1");
            assertThat(reply.status()).as("lookup %d after the provider recovered (%s)", i + 1, reply).isEqualTo(200);
        }
    }
}
