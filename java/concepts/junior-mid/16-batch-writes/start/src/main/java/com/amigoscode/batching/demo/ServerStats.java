package com.amigoscode.batching.demo;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * Reads pg_stat_statements: what Postgres itself executed, counted on the server. The application
 * side (SqlRecorder) counts round trips; this side counts statements. They are not the same number
 * once the driver starts rewriting batches.
 */
final class ServerStats {

    /** One statement as Postgres normalised it ($1, $2 for the values), how often it ran, and the rows. */
    record Executed(String query, long calls, long rows) {
    }

    private static final String READ = """
            select regexp_replace(query, '\\s+', ' ', 'g') as query, calls, rows
              from pg_stat_statements
             where dbid = (select oid from pg_database where datname = current_database())
               and query !~* 'pg_stat_statements|pg_catalog|information_schema|pg_sequences|pg_class|pg_attribute'
               and query ~* '^\\s*(insert|update|delete|select|copy|with)'
             order by calls desc, query
            """;

    private ServerStats() {
    }

    /** False when the extension is not loaded (compose.yaml loads it; another Postgres may not). */
    static boolean available(Connection connection) {
        try (Statement statement = connection.createStatement()) {
            statement.execute("select 1 from pg_stat_statements limit 1");
            return true;
        } catch (SQLException e) {
            return false;
        }
    }

    static void reset(Connection connection) throws SQLException {
        try (Statement statement = connection.createStatement()) {
            statement.execute("select pg_stat_statements_reset()");
        }
    }

    static List<Executed> read(Connection connection) throws SQLException {
        List<Executed> executed = new ArrayList<>();
        try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery(READ)) {
            while (result.next()) {
                executed.add(new Executed(result.getString(1), result.getLong(2), result.getLong(3)));
            }
        }
        return executed;
    }

    /** A multi-row INSERT has one "($1,$2,$3)" per row: keeps the first one and replaces the rest with "...". */
    static String shorten(String query) {
        int values = query.toLowerCase().indexOf(" values (");
        if (values < 0) {
            return query;
        }
        int firstEnd = query.indexOf(')', values);
        int rest = query.indexOf("),(", values);
        if (rest < 0) {
            rest = query.indexOf("), (", values);
        }
        return rest < 0 || rest != firstEnd ? query : query.substring(0, firstEnd + 1) + ",...";
    }
}
