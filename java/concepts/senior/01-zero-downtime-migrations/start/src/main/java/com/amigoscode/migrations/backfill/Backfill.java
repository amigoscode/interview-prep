package com.amigoscode.migrations.backfill;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Fills customer.full_name from customer.name.
 *
 * <p>TODO Task 3: one UPDATE over the whole table is one transaction. Batch it.
 */
public final class Backfill {

    private static final String EVERY_ROW = """
            update customer
               set full_name = name
             where full_name is null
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
        try (PreparedStatement update = connection.prepareStatement(EVERY_ROW)) {
            int rows = update.executeUpdate();
            listener.batchUpdated(1, rows);
            connection.commit();
            return new Result(1, rows);
        } catch (SQLException | InterruptedException | RuntimeException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(autoCommit);
        }
    }
}
