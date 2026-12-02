package com.amigoscode.caching.product;

import com.amigoscode.caching.cache.CacheConfig;
import java.math.BigDecimal;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProductService {

    private final ProductSource source;
    private final ProductRepository products;
    private final PriceHistory priceHistory;

    public ProductService(ProductSource source, ProductRepository products, PriceHistory priceHistory) {
        this.source = source;
        this.products = products;
        this.priceHistory = priceHistory;
    }

    /**
     * Cached in Redis under products::{id}. sync = true asks the cache to let only one caller load a
     * missing entry; with the locking cache writer in CacheConfig the others wait for it.
     */
    @Cacheable(cacheNames = CacheConfig.PRODUCTS, key = "#productId", sync = true)
    public ProductView findById(long productId) {
        return source.load(productId);
    }

    /**
     * The cache advice wraps the transaction, so the entry is removed after the new price is
     * committed. Evicting before the commit would let a reader put the old price straight back.
     */
    @Transactional
    @CacheEvict(cacheNames = CacheConfig.PRODUCTS, key = "#productId")
    public ProductView changePrice(long productId, BigDecimal newPrice) {
        Product product = products.findById(productId).orElseThrow(() -> new ProductNotFoundException(productId));
        BigDecimal oldPrice = product.getPrice();
        product.changePrice(newPrice);
        priceHistory.record(productId, oldPrice, newPrice);
        return ProductView.of(product);
    }
}
