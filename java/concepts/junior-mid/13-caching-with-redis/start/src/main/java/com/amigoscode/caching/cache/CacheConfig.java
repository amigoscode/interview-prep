package com.amigoscode.caching.cache;

import org.springframework.context.annotation.Configuration;

/** Caching configuration. Empty for now: nothing is cached yet. */
@Configuration
public class CacheConfig {

    /** The name of the cache for products. Its keys in Redis will start with "products::". */
    public static final String PRODUCTS = "products";
}
