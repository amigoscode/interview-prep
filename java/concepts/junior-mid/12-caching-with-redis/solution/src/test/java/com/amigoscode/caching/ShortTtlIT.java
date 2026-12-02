package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.caching.support.IntegrationTest;
import java.math.BigDecimal;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/** The same application with catalogue.cache.products-ttl=2s, so an entry expires while the test watches. */
@Tag("task6")
@TestPropertySource(properties = "catalogue.cache.products-ttl=2s")
class ShortTtlIT extends IntegrationTest {

    @Test
    @DisplayName("TTL: the TTL comes from catalogue.cache.products-ttl (set to 2 seconds in this test)")
    void theTtlIsConfigured() {
        api.get("/api/products/1");
        await("Redis to have the key products::1").atMost(Duration.ofSeconds(3)).until(() -> redisTtl("products::1") != -2);

        assertThat(redisTtl("products::1"))
                .as("TTL of products::1 in seconds (-1 means it never expires, -2 that the key is missing)")
                .isBetween(1L, 2L);
    }

    @Test
    @DisplayName("TTL: once the entry expires, the next GET loads the product again and sees a price changed behind the cache's back")
    void anExpiredEntryIsLoadedAgain() {
        api.get("/api/products/1");
        // Somebody fixes the price straight in the database. No PUT, so nothing evicts the entry.
        jdbc.update("update product set price = 75.00 where id = 1");
        await("Redis to have the key products::1").atMost(Duration.ofSeconds(3)).until(() -> redisTtl("products::1") != -2);

        await("products::1 to expire").atMost(Duration.ofSeconds(8)).until(() -> !redisHasKey("products::1"));

        assertThat(api.get("/api/products/1").price()).as("price after the entry expired").isEqualByComparingTo(new BigDecimal("75.00"));
        assertThat(source.calls(1)).as("calls to the slow source for product 1").isEqualTo(2);
    }
}
