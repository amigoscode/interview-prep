package com.amigoscode.pool.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.pool.provider.FakeProvider;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for the *IT tests. They start the real application, with Tomcat on a free port, against
 * a real Postgres started by Testcontainers. The provider is the application's own FakeProvider,
 * which the tests make hang and release. The connection pool is the real one, with the settings from
 * application.properties: 10 connections, a 500 ms connection timeout.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.main.banner-mode=off",
        "spring.jpa.properties.hibernate.generate_statistics=true"})
public abstract class IntegrationTest {

    public static final String APPLICATION_NAME = "checkout-service";

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> Databases.shared().getJdbcUrl());
        registry.add("spring.datasource.username", () -> Databases.shared().getUsername());
        registry.add("spring.datasource.password", () -> Databases.shared().getPassword());
    }

    @Value("${local.server.port}")
    protected int port;

    @Autowired
    protected FakeProvider provider;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    protected HikariDataSource dataSource;

    @BeforeEach
    void cleanState() {
        provider.reset();
        jdbc.execute("drop trigger if exists fail_when_paid on orders");
        jdbc.execute("truncate table orders restart identity");
    }

    @AfterEach
    void letEveryoneGo() {
        provider.releaseAll();
    }

    protected HikariPoolMXBean pool() {
        return dataSource.getHikariPoolMXBean();
    }

    /** "active 10, idle 0, waiting 3, total 10" */
    protected String poolState() {
        HikariPoolMXBean pool = pool();
        return "active " + pool.getActiveConnections() + ", idle " + pool.getIdleConnections() + ", waiting "
                + pool.getThreadsAwaitingConnection() + ", total " + pool.getTotalConnections();
    }

    /** The state of each of this application's sessions in pg_stat_activity. */
    protected List<String> sessionStates() {
        return queryOutsideThePool("select state from pg_stat_activity where application_name = '" + APPLICATION_NAME + "' order by pid");
    }

    /**
     * The first column of a query, run over a connection of its own, not one from the application's
     * pool: it works even when the pool has nothing left to give.
     */
    protected static List<String> queryOutsideThePool(String sql) {
        try (Connection connection = Databases.connect(Databases.shared());
             Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery(sql)) {
            List<String> values = new ArrayList<>();
            while (rows.next()) {
                values.add(rows.getString(1));
            }
            return values;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Waits until {@code condition} is true. Not a timing assertion: it only decides when to look. */
    protected static void waitUntil(Callable<Boolean> condition) {
        await().atMost(Duration.ofSeconds(20)).pollInterval(Duration.ofMillis(5)).until(condition);
    }
}
