package com.amigoscode.realdb.check.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * The checks' own Postgres, separate from the one your tests start. It is started once, the first
 * time a check needs it, and Testcontainers removes it when the JVM ends.
 */
public final class CheckPostgres {

    private static PostgreSQLContainer container;

    private CheckPostgres() {
    }

    public static synchronized PostgreSQLContainer container() {
        if (container == null) {
            container = new PostgreSQLContainer("postgres:17-alpine");
            container.start();
        }
        return container;
    }

    /** A plain JDBC connection to an empty database of its own, for the checks that compare H2 and Postgres. */
    public static Connection newDatabase(String name) throws SQLException {
        PostgreSQLContainer postgres = container();
        try (Connection admin = DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword())) {
            admin.createStatement().execute("drop database if exists " + name);
            admin.createStatement().execute("create database " + name);
        }
        String url = postgres.getJdbcUrl().replace("/" + postgres.getDatabaseName(), "/" + name);
        return DriverManager.getConnection(url, postgres.getUsername(), postgres.getPassword());
    }
}
