package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.caching.support.Api;
import com.amigoscode.caching.support.IntegrationTest;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * These pass in start/, where nothing is cached, and turn red the moment Task 2 adds the cache.
 * Task 4 turns them green again.
 */
@Tag("task4")
class StaleDataIT extends IntegrationTest {

    private static final BigDecimal NEW_PRICE = new BigDecimal("79.00");

    @Test
    @DisplayName("Update: after PUT a new price, GET returns the new price")
    void getReturnsTheNewPrice() {
        api.get("/api/products/1");

        assertThat(api.changePrice(1, "79.00").status()).as("PUT status").isEqualTo(200);

        await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(api.get("/api/products/1").price()).as("price returned by GET").isEqualByComparingTo(NEW_PRICE));
    }

    @Test
    @DisplayName("Update: after the PUT, Redis no longer holds the old price for product 1")
    void redisDoesNotKeepTheOldPrice() {
        api.get("/api/products/1");
        api.changePrice(1, "79.00");

        await().atMost(Duration.ofSeconds(3)).untilAsserted(() -> {
            byte[] value = redisValue("products::1");
            String cached = value == null ? null : new String(value, StandardCharsets.UTF_8);
            assertThat(cached == null || cached.contains("79.00"))
                    .as("products::1 is gone or holds 79.00, but it holds: " + printable(value)).isTrue();
        });
    }

    @Test
    @DisplayName("Update: the other products stay cached: changing product 1 does not empty the whole cache")
    void otherProductsStayCached() {
        api.get("/api/products/1");
        api.get("/api/products/2");

        api.changePrice(1, "79.00");
        api.get("/api/products/2");

        assertThat(source.calls(2)).as("calls to the slow source for product 2").isEqualTo(1);
        assertThat(redisHasKey("products::2")).as("Redis still has products::2").isTrue();
    }

    @Test
    @DisplayName("Update: the entry is removed after the new price is committed, so a GET in between cannot put the old price back")
    void evictionHappensAfterTheCommit() throws Exception {
        api.get("/api/products/1");

        priceHistory.holdTheNextCommit();
        CompletableFuture<Api.Response> put = CompletableFuture.supplyAsync(() -> api.changePrice(1, "79.00"));
        priceHistory.awaitTheCommit();

        // The new price is written but not committed. Anyone who reads the database now sees 89.00.
        Api.Response inBetween = api.get("/api/products/1");
        assertThat(inBetween.status()).as("status of the GET in between").isEqualTo(200);

        priceHistory.releaseTheCommit();
        assertThat(put.get().status()).as("PUT status").isEqualTo(200);

        await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(api.get("/api/products/1").price())
                        .as("price returned by GET after the PUT has finished").isEqualByComparingTo(NEW_PRICE));
    }
}
