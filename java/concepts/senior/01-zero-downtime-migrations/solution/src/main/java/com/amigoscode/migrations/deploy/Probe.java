package com.amigoscode.migrations.deploy;

import java.sql.Array;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Asks Postgres who is waiting for whom. The demo and the tests use it to wait for a state ("the
 * migration is waiting for a lock") instead of sleeping and hoping.
 */
public final class Probe {

    private Probe() {
    }

    /** The pid of the session behind this connection. */
    public static int pid(Connection connection) throws SQLException {
        try (var statement = connection.createStatement(); ResultSet result = statement.executeQuery("select pg_backend_pid()")) {
            result.next();
            return result.getInt(1);
        }
    }

    /** The sessions this one is waiting for, from pg_blocking_pids(). Empty when it is not waiting. */
    public static List<Integer> blockedBy(Db db, int pid) {
        try (Connection connection = db.connect("probe");
             PreparedStatement query = connection.prepareStatement("select pg_blocking_pids(?)")) {
            query.setInt(1, pid);
            try (ResultSet result = query.executeQuery()) {
                result.next();
                Array array = result.getArray(1);
                List<Integer> pids = new ArrayList<>();
                for (Integer blocker : (Integer[]) array.getArray()) {
                    pids.add(blocker);
                }
                return pids;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Pids of the sessions with this application_name that are waiting for a lock right now. */
    public static List<Integer> waitingForALock(Db db, String applicationName) {
        try (Connection connection = db.connect("probe");
             PreparedStatement query = connection.prepareStatement("""
                     select pid from pg_stat_activity
                      where datname = current_database() and application_name = ? and wait_event_type = 'Lock'
                     """)) {
            query.setString(1, applicationName);
            List<Integer> pids = new ArrayList<>();
            try (ResultSet result = query.executeQuery()) {
                while (result.next()) {
                    pids.add(result.getInt(1));
                }
            }
            return pids;
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Ends every session with this application_name (cleans up a migration that would wait for ever). */
    public static void terminate(Db db, String applicationName) {
        try (Connection connection = db.connect("probe");
             PreparedStatement query = connection.prepareStatement("""
                     select pg_terminate_backend(pid) from pg_stat_activity
                      where datname = current_database() and application_name = ?
                     """)) {
            query.setString(1, applicationName);
            query.execute();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Checks the condition every 20 ms until it is true or the limit is reached. Returns whether it became
     * true. The limit is a safety net so nothing waits for ever, never a measurement.
     */
    public static boolean waitUntil(BooleanSupplier condition, Duration limit) {
        long deadline = System.nanoTime() + limit.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return condition.getAsBoolean();
    }
}
