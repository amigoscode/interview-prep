package com.amigoscode.batching.product;

import java.nio.charset.StandardCharsets;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import org.postgresql.PGConnection;
import org.postgresql.copy.CopyIn;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Imports products without JPA: no entities, no persistence context, no cascades. The id comes from
 * the column's default (nextval of the sequence), and stock levels are not imported at all.
 */
@Service
public class JdbcProductImporter {

    private static final String INSERT = "insert into product (sku, name, price) values (?, ?, ?)";
    private static final String COPY = "copy product (sku, name, price) from stdin with (format csv)";

    private final JdbcTemplate jdbc;
    private final int batchSize;

    public JdbcProductImporter(JdbcTemplate jdbc,
                               @Value("${spring.jpa.properties.hibernate.jdbc.batch_size:50}") int batchSize) {
        this.jdbc = jdbc;
        this.batchSize = batchSize;
    }

    /** JdbcTemplate.batchUpdate: one round trip per batchSize rows, in one transaction. */
    @Transactional
    public int batchInsert(Iterable<ProductRow> rows) {
        List<ProductRow> chunk = new ArrayList<>(batchSize);
        int count = 0;
        for (ProductRow row : rows) {
            chunk.add(row);
            count++;
            if (chunk.size() == batchSize) {
                insert(chunk);
            }
        }
        insert(chunk);
        return count;
    }

    private void insert(List<ProductRow> chunk) {
        if (chunk.isEmpty()) {
            return;
        }
        jdbc.batchUpdate(INSERT, chunk, chunk.size(), (statement, row) -> {
            statement.setString(1, row.sku());
            statement.setString(2, row.name());
            statement.setBigDecimal(3, row.price());
        });
        chunk.clear();
    }

    /**
     * COPY: one statement, and the rows stream after it as CSV text. Every text field is quoted and
     * every quote inside it doubled, so commas, quotes and line breaks in a name arrive unchanged.
     */
    @Transactional
    public long copy(Iterable<ProductRow> rows) {
        return jdbc.execute((ConnectionCallback<Long>) connection -> {
            CopyIn copy = connection.unwrap(PGConnection.class).getCopyAPI().copyIn(COPY);
            try {
                for (ProductRow row : rows) {
                    byte[] line = (csv(row.sku()) + "," + csv(row.name()) + "," + row.price().toPlainString() + "\n")
                            .getBytes(StandardCharsets.UTF_8);
                    copy.writeToCopy(line, 0, line.length);
                }
                return copy.endCopy();
            } finally {
                if (copy.isActive()) {
                    cancel(copy);
                }
            }
        });
    }

    private static String csv(String value) {
        return "\"" + value.replace("\"", "\"\"") + "\"";
    }

    private static void cancel(CopyIn copy) {
        try {
            copy.cancelCopy();
        } catch (SQLException ignored) {
            // The COPY already failed. That first error is the one worth reporting.
        }
    }
}
