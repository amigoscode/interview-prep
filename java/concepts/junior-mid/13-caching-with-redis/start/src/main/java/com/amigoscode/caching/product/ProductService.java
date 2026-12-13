package com.amigoscode.caching.product;

import java.math.BigDecimal;
import java.util.List;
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

    /** The product page. Every call goes to the slow source. */
    public ProductView findById(long productId) {
        return source.load(productId);
    }

    /** The basket page: every product in the basket, in the order asked for. */
    public List<ProductView> findAll(List<Long> productIds) {
        return productIds.stream().map(this::findById).toList();
    }

    @Transactional
    public ProductView changePrice(long productId, BigDecimal newPrice) {
        Product product = products.findById(productId).orElseThrow(() -> new ProductNotFoundException(productId));
        BigDecimal oldPrice = product.getPrice();
        product.changePrice(newPrice);
        priceHistory.record(productId, oldPrice, newPrice);
        return ProductView.of(product);
    }
}
