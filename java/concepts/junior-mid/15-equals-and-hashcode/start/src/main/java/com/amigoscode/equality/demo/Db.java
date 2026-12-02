package com.amigoscode.equality.demo;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

/** Connection settings shared by the demo and inspect tools. Same defaults as application.properties. */
final class Db {

    static final String URL = env("DB_URL", "jdbc:postgresql://localhost:5454/shop");
    static final String USER = env("DB_USER", "shop");
    static final String PASSWORD = env("DB_PASSWORD", "shop");

    private Db() {
    }

    /** Returns false, after printing what to do, when Postgres is not reachable. */
    static boolean isUp(Scenario scenario, boolean blankLineFirst) {
        try (Connection ignored = DriverManager.getConnection(URL, USER, PASSWORD)) {
            return true;
        } catch (SQLException e) {
            if (blankLineFirst) {
                System.out.println();
            }
            System.out.println("The scenario " + scenario.flag() + " uses JPA entities and needs Postgres, and Postgres is not");
            System.out.println("reachable at " + URL + ". Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            System.out.println("The plain-Java scenarios run without a database: " + Scenario.names(false) + ".");
            System.out.println();
            System.out.println("(" + e.getMessage().lines().findFirst().orElse("") + ")");
            System.out.println();
            return false;
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
