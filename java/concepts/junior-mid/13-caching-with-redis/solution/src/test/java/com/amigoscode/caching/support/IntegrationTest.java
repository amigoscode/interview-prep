package com.amigoscode.caching.support;

import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for the *IT tests. They start the real application on a random port and call it over
 * HTTP, against a real Postgres and a real Redis. The slow source is replaced by one that counts its
 * calls and takes no time unless a test holds it back.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.banner-mode=off", "catalogue.source-delay-ms=0"})
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

    @DynamicPropertySource
    static void containers(DynamicPropertyRegistry registry) {
        Containers.database(registry);
        Containers.redis(registry);
    }

    @TestConfiguration
    public static class TestBeans {

        @Bean
        @Primary
        ControllableProductSource controllableProductSource(JdbcTemplate jdbc) {
            return new ControllableProductSource(jdbc);
        }

        @Bean
        @Primary
        ControllablePriceHistory controllablePriceHistory() {
            return new ControllablePriceHistory();
        }
    }

    @Autowired
    protected ControllableProductSource source;

    @Autowired
    protected ControllablePriceHistory priceHistory;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private RedisConnectionFactory redisConnectionFactory;

    @Value("${local.server.port}")
    private int port;

    protected Api api;

    @BeforeEach
    void freshShop() {
        api = new Api(port);
        source.reset();
        priceHistory.reset();
        resetPrices(jdbc);
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @AfterEach
    void letEveryoneGo() {
        source.release();
        priceHistory.releaseTheCommit();
    }

    public static void resetPrices(JdbcTemplate jdbc) {
        jdbc.update("""
                update product set price = v.price
                  from (values (1, 89.00), (2, 329.00), (3, 149.00)) as v(id, price)
                 where product.id = v.id
                """);
    }

    /** The raw bytes stored under {@code key}, or null. */
    protected byte[] redisValue(String key) {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            return connection.stringCommands().get(key.getBytes(StandardCharsets.UTF_8));
        }
    }

    protected boolean redisHasKey(String key) {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            return Boolean.TRUE.equals(connection.keyCommands().exists(key.getBytes(StandardCharsets.UTF_8)));
        }
    }

    /** Seconds until {@code key} expires: -1 means never, -2 means there is no such key. */
    protected long redisTtl(String key) {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            Long ttl = connection.keyCommands().ttl(key.getBytes(StandardCharsets.UTF_8));
            return ttl == null ? -2 : ttl;
        }
    }

    protected int redisKeyCount() {
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            Long size = connection.serverCommands().dbSize();
            return size == null ? 0 : size.intValue();
        }
    }

    protected String priceInDatabase(long productId) {
        return jdbc.queryForObject("select price::text from product where id = ?", String.class, productId);
    }

    /** Bytes as text, with anything that is not printable ASCII shown as \xNN. */
    protected static String printable(byte[] value) {
        if (value == null) {
            return "(no value)";
        }
        StringBuilder text = new StringBuilder();
        for (byte b : value) {
            int c = b & 0xff;
            text.append(c >= 0x20 && c < 0x7f ? String.valueOf((char) c) : String.format("\\x%02x", c));
        }
        return text.length() > 90 ? text.substring(0, 90) + "..." : text.toString();
    }
}
