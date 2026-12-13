package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.pool.support.Databases;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTransientConnectionException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Task 4. What happens when the pools ask for more connections than Postgres has. Uses a second
 * Postgres started with max_connections=20, so running out takes 21 connections, not 101.
 */
@Tag("task4")
class TooManyClientsIT {

    @Test
    @DisplayName("Postgres 17 out of the box: max_connections is 100, and 3 of them are kept for superusers")
    void postgresDefaults() throws SQLException {
        try (Connection connection = Databases.connect(Databases.shared())) {
            assertThat(setting(connection, "max_connections")).isEqualTo(100);
            assertThat(setting(connection, "superuser_reserved_connections")).isEqualTo(3);
            assertThat(setting(connection, "reserved_connections")).isZero();
        }
    }

    @Test
    @DisplayName("max_connections = 20: 20 connections open, the 21st is refused with FATAL: sorry, too many clients already")
    void the21stConnectionIsRefused() throws SQLException {
        PostgreSQLContainer small = Databases.small();
        List<Connection> open = new ArrayList<>();
        try {
            for (int i = 0; i < Databases.SMALL_MAX_CONNECTIONS; i++) {
                open.add(Databases.connect(small));
            }
            assertThatThrownBy(() -> Databases.connect(small).close())
                    .isInstanceOf(SQLException.class)
                    .hasMessageContaining("FATAL: sorry, too many clients already");
        } finally {
            for (Connection connection : open) {
                connection.close();
            }
        }
    }

    @Test
    @DisplayName("A pool of 30 against max_connections = 20: it gets 20, and the next caller gets SQLTransientConnectionException caused by 'too many clients'")
    void aBigPoolMovesTheQueueIntoPostgres() throws SQLException {
        PostgreSQLContainer small = Databases.small();
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(small.getJdbcUrl());
        config.setUsername(small.getUsername());
        config.setPassword(small.getPassword());
        config.setMaximumPoolSize(30);
        config.setConnectionTimeout(500);
        List<Connection> borrowed = new ArrayList<>();
        try (HikariDataSource pool = new HikariDataSource(config)) {
            for (int i = 0; i < Databases.SMALL_MAX_CONNECTIONS; i++) {
                borrowed.add(pool.getConnection());
            }
            assertThatThrownBy(pool::getConnection)
                    .isInstanceOf(SQLTransientConnectionException.class)
                    .hasMessageContaining("Connection is not available")
                    .cause().hasMessageContaining("too many clients already");
            for (Connection connection : borrowed) {
                connection.close();
            }
        }
    }

    @Test
    @DisplayName("3 instances x a pool of 10 against max_connections = 20: the application refuses to start, and says why")
    void applicationRefusesAPoolThatCannotFit() {
        PostgreSQLContainer small = Databases.small();
        SpringApplication app = new SpringApplication(PoolApplication.class);
        app.setWebApplicationType(WebApplicationType.NONE);
        String[] args = {
                "--spring.main.banner-mode=off",
                "--logging.level.root=OFF",
                "--spring.datasource.url=" + small.getJdbcUrl(),
                "--spring.datasource.username=" + small.getUsername(),
                "--spring.datasource.password=" + small.getPassword(),
                "--spring.datasource.hikari.maximum-pool-size=10",
                "--shop.instances=3"};

        Throwable failure = null;
        try (ConfigurableApplicationContext ignored = app.run(args)) {
            // It started: nothing checked the budget.
        } catch (RuntimeException e) {
            failure = e;
        }

        assertThat(failure).as("the application should refuse to start: 3 x 10 = 30 connections, Postgres allows 17").isNotNull();
        Throwable root = failure;
        while (root.getCause() != null) {
            root = root.getCause();
        }
        assertThat(root.getMessage()).contains("3 instance(s) x maximum-pool-size 10 = 30", "allows 17", "max_connections 20");
    }

    private static int setting(Connection connection, String name) throws SQLException {
        try (Statement statement = connection.createStatement();
             ResultSet rows = statement.executeQuery("select setting::int from pg_settings where name = '" + name + "'")) {
            rows.next();
            return rows.getInt(1);
        }
    }
}
