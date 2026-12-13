package com.amigoscode.virtualthreads.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.virtualthreads.threads.InFlightRequests;
import com.amigoscode.virtualthreads.threads.ServerThreads;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.time.Duration;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They start the real application, with Tomcat on a free port, against
 * a real Postgres started by Testcontainers (Docker must be running). Only the airline is replaced,
 * by a stub the tests control. The threads, Tomcat's executor and the connection pool are the real
 * ones: that is what these tests are about. One Postgres container is shared by every test class.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.main.banner-mode=off")
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

    // Several test classes run with different settings, so several applications (and pools) are open at once.
    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withCommand("postgres", "-c", "max_connections=200");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        @Primary
        ControllableAirline controllableAirline(InFlightRequests inFlight) {
            return new ControllableAirline(inFlight);
        }
    }

    @Value("${local.server.port}")
    protected int port;

    @Autowired
    protected ControllableAirline airline;

    @Autowired
    protected InFlightRequests inFlight;

    @Autowired
    protected ServerThreads server;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private HikariDataSource dataSource;

    @BeforeEach
    void cleanState() {
        airline.reset();
        inFlight.reset();
        jdbc.execute("truncate table fare_search restart identity");
    }

    @AfterEach
    void letEveryoneGo() {
        airline.release();
    }

    protected HikariPoolMXBean pool() {
        return dataSource.getHikariPoolMXBean();
    }

    /** Waits until {@code condition} is true. Not a timing assertion: it only decides when to look. */
    protected static void waitUntil(Callable<Boolean> condition) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).until(condition);
    }

    /** Waits until {@code condition} has been true, without a break, for {@code steady}. */
    protected static void waitUntilSteady(Duration steady, Callable<Boolean> condition) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(10)).during(steady).until(condition);
    }
}
