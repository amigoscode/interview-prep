package com.amigoscode.batching.db;

import java.util.Locale;

/**
 * One round trip from the application to Postgres: one execute() of one statement, one
 * executeBatch() of a JDBC batch, or one COPY. {@code rows} is how many sets of values it carried:
 * 1 for a plain statement, the batch size for a batch, the number of rows for a COPY.
 */
public record SqlCall(String sql, Kind kind, int rows) {

    public enum Kind {
        /** execute(), executeQuery() or executeUpdate(): one statement, one set of values. */
        SINGLE,
        /** executeBatch(): the same statement with many sets of values, sent together. */
        BATCH,
        /** COPY ... FROM STDIN: one statement, the rows stream after it. */
        COPY
    }

    /** The statement in lower case, on one line. */
    public String shape() {
        return sql.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    public boolean startsWith(String prefix) {
        return shape().startsWith(prefix.toLowerCase(Locale.ROOT));
    }
}
