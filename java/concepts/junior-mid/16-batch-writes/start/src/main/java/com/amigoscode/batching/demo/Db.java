package com.amigoscode.batching.demo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

/** Connection settings shared by the demo and inspect tools. Same defaults as application.properties. */
final class Db {

    static final String URL = env("DB_URL", "jdbc:postgresql://localhost:5455/batching");
    static final String USER = env("DB_USER", "batching");
    static final String PASSWORD = env("DB_PASSWORD", "batching");

    private Db() {
    }

    /**
     * A connection for the tools themselves. pg_stat_statements is told to ignore it, so the queries
     * ./demo and ./inspect run to count things do not show up next to the application's statements.
     */
    static Connection connect() throws SQLException {
        Connection connection = DriverManager.getConnection(URL, USER, PASSWORD);
        try (Statement statement = connection.createStatement()) {
            statement.execute("set pg_stat_statements.track = 'none'");
        } catch (SQLException notLoadedOrNotAllowed) {
            // Without pg_stat_statements there is nothing to hide from.
        }
        return connection;
    }

    /** Returns false, after printing what to do, when Postgres is not reachable. */
    static boolean isUp() {
        try (Connection ignored = connect()) {
            return true;
        } catch (SQLException e) {
            System.out.println();
            System.out.println("Cannot reach Postgres at " + URL);
            System.out.println("Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            System.out.println("(" + e.getMessage().lines().findFirst().orElse("") + ")");
            return false;
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
