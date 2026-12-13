package com.amigoscode.ratelimit.support;

import com.amigoscode.ratelimit.quote.QuoteEngine;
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
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for the tests that go through HTTP. They start the real application on a random port,
 * against a real Redis, with a clock that only the test moves and a quote source that answers at
 * once. Subclasses pick the limiter with ratelimit.strategy.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.banner-mode=off", "ratelimit.backend.delay-ms=0"})
@Import(HttpTest.TestBeans.class)
public abstract class HttpTest {

    @DynamicPropertySource
    static void redis(DynamicPropertyRegistry registry) {
        Containers.redis(registry);
    }

    @TestConfiguration
    public static class TestBeans {

        @Bean
        @Primary
        public TestClock testClock() {
            return new TestClock();
        }

        @Bean
        @Primary
        public ControllableQuoteSource controllableQuoteSource() {
            return new ControllableQuoteSource();
        }
    }

    @Autowired
    protected TestClock clock;

    @Autowired
    protected ControllableQuoteSource source;

    @Autowired
    protected QuoteEngine engine;

    @Autowired
    private RedisConnectionFactory redisConnectionFactory;

    @Value("${local.server.port}")
    private int port;

    protected Api api;

    @BeforeEach
    void freshStart() {
        api = new Api(port);
        clock.set(TestClock.NOON);
        source.reset();
        try (RedisConnection connection = redisConnectionFactory.getConnection()) {
            connection.serverCommands().flushDb();
        }
    }

    @AfterEach
    void letEveryoneGo() {
        source.release();
    }
}
