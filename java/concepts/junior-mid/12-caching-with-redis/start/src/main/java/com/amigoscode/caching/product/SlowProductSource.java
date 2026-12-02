package com.amigoscode.caching.product;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads the product from Postgres, after waiting catalogue.source-delay-ms (200 ms by default) to
 * stand in for the expensive part. Counts every call, so the demo can show how often it was asked.
 */
@Component
public class SlowProductSource implements ProductSource {

    private final ProductRepository products;
    private final long delayMillis;
    private final AtomicInteger calls = new AtomicInteger();
    private final Map<Long, AtomicInteger> callsPerProduct = new ConcurrentHashMap<>();

    public SlowProductSource(ProductRepository products, @Value("${catalogue.source-delay-ms}") long delayMillis) {
        this.products = products;
        this.delayMillis = delayMillis;
    }

    @Override
    public ProductView load(long productId) {
        calls.incrementAndGet();
        callsPerProduct.computeIfAbsent(productId, id -> new AtomicInteger()).incrementAndGet();
        if (delayMillis > 0) {
            try {
                Thread.sleep(delayMillis);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException(e);
            }
        }
        return products.findById(productId).map(ProductView::of)
                .orElseThrow(() -> new ProductNotFoundException(productId));
    }

    /** How many times load was called since the application started. */
    public int calls() {
        return calls.get();
    }

    /** How many times product {@code productId} was loaded since the application started. */
    public int calls(long productId) {
        AtomicInteger count = callsPerProduct.get(productId);
        return count == null ? 0 : count.get();
    }
}
