package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.caching.support.Api;
import com.amigoscode.caching.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task7")
class StampedeIT extends IntegrationTest {

    private static final String LOCK_KEY = "products~lock";

    @Test
    @DisplayName("Stampede: 10 requests for a product that is not in the cache call the slow source once")
    void onlyOneRequestLoads() throws Exception {
        source.everyoneMissesBeforeAnyoneLoads(10);

        api.getAtTheSameMoment("/api/products/1", 10);

        assertThat(source.calls(1)).as("calls to the slow source for product 1").isEqualTo(1);
    }

    @Test
    @DisplayName("Stampede: all 10 requests get the product, none of them fails")
    void everybodyGetsTheProduct() throws Exception {
        source.everyoneMissesBeforeAnyoneLoads(10);

        List<Api.Response> responses = api.getAtTheSameMoment("/api/products/1", 10);

        assertThat(responses).extracting(Api.Response::status).as("statuses").containsOnly(200);
        assertThat(responses).extracting(Api.Response::price).as("prices")
                .allSatisfy(price -> assertThat(price).isEqualByComparingTo(new BigDecimal("89.00")));
    }

    @Test
    @DisplayName("Stampede: while product 1 loads, the lock is a key in Redis (products~lock), so other instances wait for it too")
    void theLockLivesInRedis() {
        source.holdUntilReleased();
        CompletableFuture<Api.Response> loading = CompletableFuture.supplyAsync(() -> api.get("/api/products/1"));
        await().atMost(Duration.ofSeconds(10)).until(() -> source.arrivals() >= 1);

        boolean locked = redisHasKey(LOCK_KEY);
        source.release();

        assertThat(locked).as("Redis has the key " + LOCK_KEY + " while the product is loading").isTrue();
        assertThat(loading.join().status()).as("status").isEqualTo(200);
    }

    @Test
    @DisplayName("Stampede: the lock has a TTL, so an instance that dies while loading cannot block the cache for ever")
    void theLockExpires() {
        source.holdUntilReleased();
        CompletableFuture<Api.Response> loading = CompletableFuture.supplyAsync(() -> api.get("/api/products/1"));
        await().atMost(Duration.ofSeconds(10)).until(() -> source.arrivals() >= 1);

        long ttl = redisTtl(LOCK_KEY);
        source.release();

        assertThat(ttl).as("TTL of " + LOCK_KEY + " in seconds (-1 means never, -2 that there is no lock key)")
                .isPositive();
        assertThat(loading.join().status()).as("status").isEqualTo(200);
    }
}
