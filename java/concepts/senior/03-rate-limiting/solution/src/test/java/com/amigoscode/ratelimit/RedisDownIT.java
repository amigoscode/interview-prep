package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.support.Api;
import com.amigoscode.ratelimit.support.HttpTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Task 6. The application pointed at a Redis port where nothing is listening: the same thing the
 * application sees when the Redis container is stopped.
 */
@Tag("task6")
class RedisDownIT {

    private static final int CLOSED_PORT = closedPort();

    @DynamicPropertySource
    static void redisIsDown(DynamicPropertyRegistry registry) {
        registry.add("spring.data.redis.host", () -> "localhost");
        registry.add("spring.data.redis.port", () -> CLOSED_PORT);
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"spring.main.banner-mode=off", "ratelimit.backend.delay-ms=0",
                    "ratelimit.strategy=token-bucket", "ratelimit.on-redis-failure=open",
                    "spring.data.redis.connect-timeout=1s", "spring.data.redis.timeout=1s",
                    "logging.level.com.amigoscode.ratelimit=ERROR"})
    @Import(HttpTest.TestBeans.class)
    class FailOpen {

        @Value("${local.server.port}")
        private int port;

        private Api api;

        @BeforeEach
        void connect() {
            api = new Api(port);
        }

        @Test
        @DisplayName("Redis down, fail open (ratelimit.on-redis-failure=open): the quote is served without a limit, not a 500")
        void servesWithoutALimit() {
            Api.Response response = api.quote("key-a");

            assertThat(response.status()).as("status (body: " + response.body() + ")").isEqualTo(200);
        }
    }

    @Nested
    @SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
            properties = {"spring.main.banner-mode=off", "ratelimit.backend.delay-ms=0",
                    "ratelimit.strategy=token-bucket", "ratelimit.on-redis-failure=closed",
                    "spring.data.redis.connect-timeout=1s", "spring.data.redis.timeout=1s",
                    "logging.level.com.amigoscode.ratelimit=ERROR"})
    @Import(HttpTest.TestBeans.class)
    class FailClosed {

        @Value("${local.server.port}")
        private int port;

        private Api api;

        @BeforeEach
        void connect() {
            api = new Api(port);
        }

        @Test
        @DisplayName("Redis down, fail closed (ratelimit.on-redis-failure=closed): 503 with Retry-After, not a 500")
        void refusesWithA503() {
            Api.Response response = api.quote("key-a");

            assertThat(response.status()).as("status (body: " + response.body() + ")").isEqualTo(503);
            assertThat(response.header("Retry-After")).as("Retry-After header").isNotNull();
        }
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
