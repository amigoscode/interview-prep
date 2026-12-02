package com.amigoscode.caching.product;

import java.math.BigDecimal;

/** What GET /api/products/{id} returns, and what gets cached. */
public record ProductView(long id, String name, BigDecimal price) {

    static ProductView of(Product product) {
        return new ProductView(product.getId(), product.getName(), product.getPrice());
    }
}
