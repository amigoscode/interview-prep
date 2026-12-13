package com.amigoscode.caching.product;

/**
 * Where product data really comes from. Loading one product is slow: in a real shop this is a query
 * that joins prices, stock and reviews, or a call to another service. This is what a cache protects.
 */
public interface ProductSource {

    /** Loads the product with its current price, or throws {@link ProductNotFoundException}. */
    ProductView load(long productId);
}
