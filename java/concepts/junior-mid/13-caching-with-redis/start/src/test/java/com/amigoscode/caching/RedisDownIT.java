package com.amigoscode.caching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.caching.support.Api;
import com.amigoscode.caching.support.Containers;
import com.amigoscode.caching.support.ControllableProductSource;
import com.amigoscode.caching.support.IntegrationTest;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.net.ServerSocket;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** The application with a real Postgres and a Redis port where nothing is listening. */
@Tag("task8")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.banner-mode=off", "catalogue.source-delay-ms=0",
                "spring.data.redis.connect-timeout=1s", "spring.data.redis.timeout=1s"})
@Import(IntegrationTest.TestBeans.class)
class RedisDownIT {

    private static final int CLOSED_PORT = closedPort();

    @DynamicPropertySource
    static void redisIsDown(DynamicPropertyRegistry registry) {
        Containers.database(registry);
        registry.add("spring.data.redis.host", () -> "localhost");
        registry.add("spring.data.redis.port", () -> CLOSED_PORT);
    }

    @Autowired
    private ControllableProductSource source;

    @Autowired
    private JdbcTemplate jdbc;

    @Value("${local.server.port}")
    private int port;

    private Api api;

    @BeforeEach
    void freshShop() {
        api = new Api(port);
        source.reset();
        IntegrationTest.resetPrices(jdbc);
    }

    @Test
    @DisplayName("Redis down: GET still returns the product, loaded from the slow source, instead of a 500")
    void readsStillWork() {
        Api.Response response = api.get("/api/products/1");

        assertThat(response.status()).as("status (body: " + response.body() + ")").isEqualTo(200);
        assertThat(response.price()).as("price").isEqualByComparingTo(new BigDecimal("89.00"));
        assertThat(source.calls(1)).as("calls to the slow source").isEqualTo(1);
    }

    @Test
    @DisplayName("Redis down: PUT still changes the price instead of a 500")
    void writesStillWork() {
        Api.Response response = api.changePrice(1, "79.00");

        assertThat(response.status()).as("status (body: " + response.body() + ")").isEqualTo(200);
        assertThat(jdbc.queryForObject("select price from product where id = 1", BigDecimal.class))
                .as("price in the database").isEqualByComparingTo(new BigDecimal("79.00"));
    }

    private static int closedPort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
