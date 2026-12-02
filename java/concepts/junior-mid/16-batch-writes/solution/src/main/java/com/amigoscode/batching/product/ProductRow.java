package com.amigoscode.batching.product;

import java.math.BigDecimal;
import java.util.Map;

/** One line of the supplier's feed. {@code stock} is the quantity per warehouse code, and may be empty. */
public record ProductRow(String sku, String name, BigDecimal price, Map<String, Integer> stock) {

    public ProductRow {
        stock = Map.copyOf(stock);
    }

    public ProductRow(String sku, String name, BigDecimal price) {
        this(sku, name, price, Map.of());
    }
}
