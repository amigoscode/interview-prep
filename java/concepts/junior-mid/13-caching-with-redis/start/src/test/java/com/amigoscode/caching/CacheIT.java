package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;
import static org.awaitility.Awaitility.await;

import com.amigoscode.caching.support.IntegrationTest;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.cache.CacheManager;
import org.springframework.context.ApplicationContext;
import org.springframework.data.redis.cache.RedisCacheManager;

@Tag("task2")
class CacheIT extends IntegrationTest {

    @Autowired
    private ApplicationContext context;

    @Test
    @DisplayName("Cache: caching is switched on, and the cache manager is Redis (RedisCacheManager)")
    void theCacheIsRedis() {
        CacheManager cacheManager = context.getBeanProvider(CacheManager.class).getIfAvailable();

        assertThat(cacheManager).as("the CacheManager bean (none means caching is not switched on)").isNotNull();
        assertThat(cacheManager).as("the CacheManager").isInstanceOf(RedisCacheManager.class);
    }

    @Test
    @DisplayName("Cache: 5 GETs for product 1 call the slow source once")
    void repeatedReadsHitTheCache() {
        for (int i = 0; i < 5; i++) {
            assertThat(api.get("/api/products/1").status()).as("status").isEqualTo(200);
        }

        assertThat(source.calls(1)).as("calls to the slow source for product 1").isEqualTo(1);
    }

    @Test
    @DisplayName("Cache: every product has its own entry: products 1 and 2, read twice each, are loaded once each")
    void eachProductIsCachedSeparately() {
        api.get("/api/products/1");
        api.get("/api/products/2");
        api.get("/api/products/1");
        api.get("/api/products/2");

        assertThat(source.calls(1)).as("calls for product 1").isEqualTo(1);
        assertThat(source.calls(2)).as("calls for product 2").isEqualTo(1);
    }

    @Test
    @DisplayName("Cache: product 1 is stored in Redis under the key products::1")
    void theKeyIsTheCacheNameAndTheId() {
        api.get("/api/products/1");

        await().atMost(Duration.ofSeconds(3)).untilAsserted(() ->
                assertThat(redisHasKey("products::1")).as("Redis has the key products::1").isTrue());
    }

    @Test
    @DisplayName("Cache: the value in Redis is readable JSON with the name and price, not Java serialization bytes")
    void theValueIsJson() {
        api.get("/api/products/1");
        await("Redis to have the key products::1").atMost(Duration.ofSeconds(3)).until(() -> redisHasKey("products::1"));

        byte[] value = redisValue("products::1");
        String text = value == null ? "" : new String(value, StandardCharsets.UTF_8);
        if (value == null || value[0] != '{' || !text.contains("\"name\":\"Mechanical keyboard\"") || !text.contains("\"price\":89.00")) {
            fail("products::1 should be JSON like {\"id\":1,\"name\":\"Mechanical keyboard\",\"price\":89.00}%nbut Redis holds %d bytes: %s",
                    value == null ? 0 : value.length, printable(value));
        }
    }

    @Test
    @DisplayName("Cache: an unknown product is a 404 every time, and nothing is written to Redis (exceptions are not cached)")
    void anUnknownProductIsNotCached() {
        assertThat(api.get("/api/products/999").status()).as("first request").isEqualTo(404);
        assertThat(api.get("/api/products/999").status()).as("second request").isEqualTo(404);

        assertThat(source.calls(999)).as("calls to the slow source for product 999").isEqualTo(2);
        assertThat(redisKeyCount()).as("keys in Redis").isZero();
    }
}
