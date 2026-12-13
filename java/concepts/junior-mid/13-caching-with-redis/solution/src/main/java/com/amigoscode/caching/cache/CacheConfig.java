package com.amigoscode.caching.cache;

import com.amigoscode.caching.product.ProductView;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.cache.autoconfigure.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.CachingConfigurer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.cache.interceptor.CacheErrorHandler;
import org.springframework.cache.interceptor.LoggingCacheErrorHandler;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.cache.RedisCacheWriter;
import org.springframework.data.redis.cache.RedisCacheWriter.TtlFunction;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.serializer.JacksonJsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

/** Switches caching on and configures the products cache. Spring Boot builds the RedisCacheManager. */
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    public static final String PRODUCTS = "products";

    @Bean
    RedisCacheManagerBuilderCustomizer productsCache(RedisConnectionFactory connectionFactory,
                                                     @Value("${catalogue.cache.products-ttl}") Duration ttl) {
        return builder -> builder
                // Task 7: a cache writer that takes a lock in Redis (the key products~lock) while it loads
                // a missing entry. Without it, sync = true does nothing on Redis. The lock expires after
                // 10 seconds, so an instance that dies while loading cannot block the cache for ever.
                .cacheWriter(RedisCacheWriter.create(connectionFactory, writer -> writer
                        .enableLocking(lock -> lock.lockTimeout(TtlFunction.just(Duration.ofSeconds(10))))))
                .withCacheConfiguration(PRODUCTS, RedisCacheConfiguration.defaultCacheConfig()
                        // Task 2: JSON instead of Java serialization.
                        .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(ProductView.class)))
                        // Task 6: entries expire instead of living for ever.
                        .entryTtl(ttl));
    }

    /** Task 8: if Redis is down, log it and carry on as if the cache were empty, instead of answering 500. */
    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler();
    }
}
