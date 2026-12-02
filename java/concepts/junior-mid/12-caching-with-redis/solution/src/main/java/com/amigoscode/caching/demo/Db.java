package com.amigoscode.caching.demo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** Postgres connection settings shared by the demo and inspect tools. Same defaults as application.properties. */
final class Db {

    static final String URL = env("DB_URL", "jdbc:postgresql://localhost:5451/catalogue");
    static final String USER = env("DB_USER", "catalogue");
    static final String PASSWORD = env("DB_PASSWORD", "catalogue");

    private Db() {
    }

    static Connection connect() throws SQLException {
        return DriverManager.getConnection(URL, USER, PASSWORD);
    }

    /** Returns false, after printing what to do, when Postgres is not reachable. */
    static boolean isUp() {
        try (Connection ignored = connect()) {
            return true;
        } catch (SQLException e) {
            Redis.printNotReachable("Postgres at " + URL, e.getMessage());
            return false;
        }
    }

    static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
