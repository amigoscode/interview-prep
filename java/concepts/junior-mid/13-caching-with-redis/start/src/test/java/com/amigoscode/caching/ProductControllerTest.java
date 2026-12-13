package com.amigoscode.caching;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amigoscode.caching.product.ProductController;
import com.amigoscode.caching.product.ProductNotFoundException;
import com.amigoscode.caching.product.ProductService;
import com.amigoscode.caching.product.ProductView;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Unit tests for the HTTP contract: no Spring context, no database, no Redis. ProductService is a
 * stub. They pass from the start and must keep passing, so keep the constructors of ProductController
 * and ProductService as they are.
 */
@Tag("baseline")
class ProductControllerTest {

    private static final Map<Long, ProductView> PRODUCTS = Map.of(
            1L, new ProductView(1, "Mechanical keyboard", new BigDecimal("89.00")),
            2L, new ProductView(2, "4K monitor", new BigDecimal("329.00")),
            3L, new ProductView(3, "USB-C dock", new BigDecimal("149.00")));

    private final MockMvc api = MockMvcBuilders.standaloneSetup(new ProductController(new StubProductService()))
            .setControllerAdvice(new ApiExceptionHandler())
            .build();

    @Test
    @DisplayName("HTTP: GET /api/products/1 returns 200 with the product's id, name and price")
    void productReturnsOk() throws Exception {
        api.perform(get("/api/products/1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(1))
                .andExpect(jsonPath("$.name").value("Mechanical keyboard"))
                .andExpect(jsonPath("$.price").value(89.00));
    }

    @Test
    @DisplayName("HTTP: an unknown product returns 404 PRODUCT_NOT_FOUND")
    void unknownProductReturnsNotFound() throws Exception {
        api.perform(get("/api/products/999"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("PRODUCT_NOT_FOUND"));
    }

    @Test
    @DisplayName("HTTP: PUT /api/products/1/price returns 200 with the new price")
    void changePriceReturnsTheNewPrice() throws Exception {
        api.perform(put("/api/products/1/price").contentType(MediaType.APPLICATION_JSON).content("{\"price\":79.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.price").value(79.00));
    }

    @Test
    @DisplayName("HTTP: a price of zero or less returns 400")
    void nonPositivePriceIsRejected() throws Exception {
        api.perform(put("/api/products/1/price").contentType(MediaType.APPLICATION_JSON).content("{\"price\":0}"))
                .andExpect(status().isBadRequest());
        api.perform(put("/api/products/1/price").contentType(MediaType.APPLICATION_JSON).content("{\"price\":-5}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    @DisplayName("HTTP: GET /api/products?ids=3,1 (the basket) returns the products in the order asked for")
    void basketKeepsTheOrder() throws Exception {
        api.perform(get("/api/products?ids=3,1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(3))
                .andExpect(jsonPath("$[1].id").value(1));
    }

    /** Answers from a map, without Spring, Postgres or Redis. */
    private static final class StubProductService extends ProductService {

        StubProductService() {
            super(null, null, null);
        }

        @Override
        public ProductView findById(long productId) {
            ProductView product = PRODUCTS.get(productId);
            if (product == null) {
                throw new ProductNotFoundException(productId);
            }
            return product;
        }

        /** No @Override on purpose: the basket is answered the same way, whichever method the controller calls. */
        public List<ProductView> findAll(List<Long> productIds) {
            return productIds.stream().map(this::findById).toList();
        }

        @Override
        public ProductView changePrice(long productId, BigDecimal newPrice) {
            ProductView product = findById(productId);
            return new ProductView(product.id(), product.name(), newPrice);
        }
    }
}
