package com.amigoscode.pool.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The Postgres containers the tests use (Docker must be running). Each is started the first time a
 * test needs it, and shared by every test class after that.
 */
public final class Databases {

    /** Postgres 17 as it comes out of the box: max_connections is whatever the image defaults to. */
    private static PostgreSQLContainer shared;

    /** A Postgres that accepts only 20 connections, so running out takes 21, not 101. */
    private static PostgreSQLContainer small;

    public static final int SMALL_MAX_CONNECTIONS = 20;

    private Databases() {
    }

    public static synchronized PostgreSQLContainer shared() {
        if (shared == null) {
            shared = new PostgreSQLContainer("postgres:17-alpine");
            shared.start();
        }
        return shared;
    }

    public static synchronized PostgreSQLContainer small() {
        if (small == null) {
            small = new PostgreSQLContainer("postgres:17-alpine")
                    .withCommand("postgres", "-c", "max_connections=" + SMALL_MAX_CONNECTIONS);
            small.start();
        }
        return small;
    }

    /** A plain JDBC connection, not from any pool. The caller closes it. */
    public static Connection connect(PostgreSQLContainer postgres) throws SQLException {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }
}
