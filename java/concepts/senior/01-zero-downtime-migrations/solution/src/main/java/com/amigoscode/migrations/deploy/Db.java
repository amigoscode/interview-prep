package com.amigoscode.migrations.deploy;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Properties;

/** Where the database is. Every connection gets an application_name, so ./inspect can say who is who. */
public record Db(String url, String user, String password) {

    /** The defaults match compose.yaml and application.properties. */
    public static Db fromEnvironment() {
        return new Db(env("DB_URL", "jdbc:postgresql://localhost:5471/shop"), env("DB_USER", "shop"), env("DB_PASSWORD", "shop"));
    }

    public Connection connect(String applicationName) throws SQLException {
        Properties properties = new Properties();
        properties.setProperty("user", user);
        properties.setProperty("password", password);
        properties.setProperty("ApplicationName", applicationName);
        return DriverManager.getConnection(url, properties);
    }

    /**
     * An empty public schema: no customer table, no Flyway history. Ends every other session first, so a
     * session left behind by an earlier run cannot hold a lock on the old table. ./inspect is left alone.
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
        }
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
