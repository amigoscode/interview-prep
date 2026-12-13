package com.amigoscode.migrations.backfill;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;

/**
 * Fills customer.full_name from customer.name, in batches of {@code batchSize} rows, one transaction and
 * one COMMIT per batch.
 *
 * <p>Why batches: an UPDATE locks every row it changes until its transaction ends. One UPDATE over the
 * whole table is one transaction that holds a lock on every row, so any request that writes a customer
 * waits until the very end. A batch only holds its own rows, and only until its COMMIT.
 *
 * <p>Keyset batches: each batch takes the next ids after the last one done, using the primary key index.
 * Never OFFSET: it would re-read every row it skips, and get slower with every batch.
 */
public final class Backfill {

    private static final String NEXT_BATCH = """
            update customer
               set full_name = name
             where id in (select id
                            from customer
                           where id > ?
                             and full_name is null
                           order by id
                           limit ?)
            returning id
            """;

    /** Called after each batch's UPDATE, while its transaction is still open, just before its COMMIT. */
    @FunctionalInterface
    public interface Listener {
        Listener NONE = (batch, rows) -> {
        };

        void batchUpdated(int batch, int rows) throws InterruptedException;
    }

    public record Result(int batches, long rows) {
    }

    private Backfill() {
    }

    public static Result run(Connection connection, int batchSize, Listener listener) throws SQLException, InterruptedException {
        boolean autoCommit = connection.getAutoCommit();
        connection.setAutoCommit(false);
        try (PreparedStatement update = connection.prepareStatement(NEXT_BATCH)) {
            long lastId = 0;
            int batches = 0;
            long total = 0;
            while (true) {
                update.setLong(1, lastId);
                update.setInt(2, batchSize);
                int rows = 0;
                try (ResultSet ids = update.executeQuery()) {
                    while (ids.next()) {
                        lastId = Math.max(lastId, ids.getLong(1));
                        rows++;
                    }
                }
                if (rows == 0) {
                    connection.commit();
                    return new Result(batches, total);
                }
                batches++;
                total += rows;
                listener.batchUpdated(batches, rows);
                connection.commit();
            }
        } catch (SQLException | InterruptedException | RuntimeException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }
}
