package com.amigoscode.interview.config;

import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Configuration;

/**
 * In-memory caching (Spring's ConcurrentMapCacheManager, the default when no provider is on the
 * classpath). Two caches:
 * <ul>
 *   <li>{@link #BOOK}: one book by id, key = the id</li>
 *   <li>{@link #BOOKS}: one page of the book list, key = the Pageable (page + size + sort)</li>
 * </ul>
 * A cached book embeds its author, reviews and categories, so writes to any of those evict too.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String BOOK = "book";
    public static final String BOOKS = "books";

}
