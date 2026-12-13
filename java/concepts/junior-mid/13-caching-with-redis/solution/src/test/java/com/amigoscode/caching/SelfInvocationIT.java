package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.caching.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("task5")
class SelfInvocationIT extends IntegrationTest {

    @Test
    @DisplayName("Basket: asking for products 1, 2 and 3 twice loads each product only once")
    void theBasketIsCached() {
        assertThat(api.get("/api/products?ids=1,2,3").status()).as("status").isEqualTo(200);
        assertThat(api.get("/api/products?ids=1,2,3").status()).as("status").isEqualTo(200);

        assertThat(source.calls(1)).as("calls for product 1").isEqualTo(1);
        assertThat(source.calls(2)).as("calls for product 2").isEqualTo(1);
        assertThat(source.calls(3)).as("calls for product 3").isEqualTo(1);
    }

    @Test
    @DisplayName("Basket: a product already cached by GET /api/products/{id} is not loaded again by the basket")
    void theBasketUsesWhatTheProductPageCached() {
        api.get("/api/products/1");

        api.get("/api/products?ids=1,2,3");

        assertThat(source.calls(1)).as("calls for product 1").isEqualTo(1);
    }

    @Test
    @DisplayName("Basket: what the basket loaded is cached for GET /api/products/{id} too")
    void theProductPageUsesWhatTheBasketCached() {
        api.get("/api/products?ids=1,2,3");

        api.get("/api/products/2");

        assertThat(source.calls(2)).as("calls for product 2").isEqualTo(1);
    }
}
