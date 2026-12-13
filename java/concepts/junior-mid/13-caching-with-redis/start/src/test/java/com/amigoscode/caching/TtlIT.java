package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.amigoscode.caching.support.IntegrationTest;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task6")
class TtlIT extends IntegrationTest {

    @Test
    @DisplayName("TTL: products::1 expires: Redis reports a TTL of more than 0 and at most 10 minutes")
    void entriesHaveATtl() {
        api.get("/api/products/1");
        await("Redis to have the key products::1").atMost(Duration.ofSeconds(3)).until(() -> redisTtl("products::1") != -2);

        assertThat(redisTtl("products::1"))
                .as("TTL of products::1 in seconds (-1 means it never expires, -2 that the key is missing)")
                .isBetween(1L, 600L);
    }
}
