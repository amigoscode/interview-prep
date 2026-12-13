package com.amigoscode.migrations.support;

import com.amigoscode.migrations.deploy.Db;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for every check. One real Postgres, started by Testcontainers (Docker must be running) and
 * shared by every test class. None of this can be tested without one: locks, lock queues, rewrites and
 * concurrent index builds are what Postgres does, not what the code does.
 *
 * <p>There is no Spring context here. A check starts the app versions it needs as {@code Pod}s, the same
 * way ./demo does, or talks to Postgres directly over JDBC.
 */
public abstract class PostgresTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    protected static final Db DB = new Db(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());

    /** No customer table, no Flyway history, no session left over from an earlier check. */
    protected static void resetDatabase() {
        try {
            DB.reset();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static Connection connect(String applicationName) throws SQLException {
        return DB.connect(applicationName);
    }

    protected static void execute(String sql) throws SQLException {
        try (Connection connection = connect("test"); Statement statement = connection.createStatement()) {
            statement.execute(sql);
        }
    }

    protected static long count(String sql) throws SQLException {
        try (Connection connection = connect("test");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            result.next();
            return result.getLong(1);
        }
    }

    protected static String text(String sql) throws SQLException {
        try (Connection connection = connect("test");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            return result.next() ? result.getString(1) : null;
        }
    }

    /** The columns of customer, in table order. */
    protected static List<String> customerColumns() throws SQLException {
        List<String> columns = new ArrayList<>();
        try (Connection connection = connect("test");
             PreparedStatement query = connection.prepareStatement("""
                     select column_name from information_schema.columns
                      where table_schema = 'public' and table_name = 'customer' order by ordinal_position
                     """);
             ResultSet result = query.executeQuery()) {
            while (result.next()) {
                columns.add(result.getString(1));
            }
        }
        return columns;
    }

    /** "pid mode granted" for every lock these sessions hold or wait for on the customer table. */
    protected static List<String> customerTableLocks(int... pids) throws SQLException {
        List<String> locks = new ArrayList<>();
        try (Connection connection = connect("test");
             PreparedStatement query = connection.prepareStatement("""
                     select pid, mode, granted from pg_locks
                      where relation = 'customer'::regclass and pid = any(?) order by pid, mode
                     """)) {
            Integer[] boxed = new Integer[pids.length];
            for (int i = 0; i < pids.length; i++) {
                boxed[i] = pids[i];
            }
            query.setArray(1, connection.createArrayOf("int4", boxed));
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    locks.add(result.getInt(1) + " " + result.getString(2) + " " + (result.getBoolean(3) ? "granted" : "waiting"));
                }
            }
        }
        return locks;
    }
}
