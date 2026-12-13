package com.amigoscode.scheduling.deploy;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.util.Properties;

/** Where the database is. Every connection gets an application_name, so ./inspect can say who is who. */
public record Db(String url, String user, String password) {

    /** The defaults match compose.yaml and application.properties. */
    public static Db fromEnvironment() {
        return new Db(env("DB_URL", "jdbc:postgresql://localhost:5474/billing"), env("DB_USER", "billing"), env("DB_PASSWORD", "billing"));
    }

    public Connection connect(String applicationName) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("ApplicationName", applicationName);
        return DriverManager.getConnection(url, properties);
    }

    /** Returns false, after printing what to do, when Postgres is not reachable. */
    public boolean isUp() {
        try (Connection ignored = connect("ping")) {
            return true;
        } catch (SQLException e) {
            System.out.println();
            System.out.println("Cannot reach Postgres at " + url);
            System.out.println("Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            System.out.println("(" + String.valueOf(e.getMessage()).lines().findFirst().orElse("") + ")");
            return false;
        }
    }

    /**
     * An empty database with the tables from schema.sql. Ends every other session first, so a lock left
     * behind by an earlier run cannot get in the way. ./inspect is left alone.
     */
    public void reset() throws SQLException {
        try (Connection connection = connect("reset"); Statement statement = connection.createStatement()) {
            statement.execute("""
                    select pg_terminate_backend(pid)
                      from pg_stat_activity
                     where datname = current_database()
                       and pid <> pg_backend_pid()
                       and application_name <> 'inspect'
                    """);
            statement.execute("drop schema public cascade");
            statement.execute("create schema public");
            statement.execute(schema());
        }
    }

    /**
     * {@code count} customers, each with one unpaid invoice that fell due on {@code dueDate}. Customer ids
     * carry on from the highest one already there, so this can be called more than once.
     */
    public void addInvoices(int count, LocalDate dueDate) throws SQLException {
        try (Connection connection = connect("seed")) {
            long firstId;
            try (Statement statement = connection.createStatement();
                 ResultSet result = statement.executeQuery("select coalesce(max(id), 0) + 1 from customer")) {
                result.next();
                firstId = result.getLong(1);
            }
            try (PreparedStatement customers = connection.prepareStatement("""
                    insert into customer (id, name, email)
                    select g, 'Customer ' || lpad(g::text, 3, '0'), 'customer-' || lpad(g::text, 3, '0') || '@example.com'
                      from generate_series(?::bigint, ?::bigint) g
                    """);
                 PreparedStatement invoices = connection.prepareStatement("""
                    insert into invoice (customer_id, amount_pence, due_date)
                    select g, 10000 + (g % 7) * 2500, ?
                      from generate_series(?::bigint, ?::bigint) g
                    """)) {
                customers.setLong(1, firstId);
                customers.setLong(2, firstId + count - 1);
                customers.executeUpdate();
                invoices.setObject(1, dueDate);
                invoices.setLong(2, firstId);
                invoices.setLong(3, firstId + count - 1);
                invoices.executeUpdate();
            }
        }
    }

    private static String schema() {
        try (InputStream in = Db.class.getResourceAsStream("/schema.sql")) {
            if (in == null) {
                throw new IllegalStateException("schema.sql is not on the classpath");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
