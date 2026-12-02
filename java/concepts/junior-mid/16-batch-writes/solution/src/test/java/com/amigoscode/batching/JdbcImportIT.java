package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.db.SqlCall;
import com.amigoscode.batching.product.ProductRow;
import com.amigoscode.batching.support.IntegrationTest;
import com.amigoscode.batching.support.Rows;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** No JPA: JdbcTemplate.batchUpdate and Postgres COPY. */
@Tag("task8")
class JdbcImportIT extends IntegrationTest {

    /** A comma, double quotes, a backslash, a line break and a tab: everything that breaks hand-made CSV. */
    private static final String AWKWARD_NAME = "Mug, \"large\"\\0.5 l\nsecond line\tand a tab";

    @Test
    @DisplayName("JdbcTemplate: 2,000 products in 40 round trips, batches of 50")
    void jdbcTemplateSendsBatches() {
        Recording recording = record(() -> jdbcImporter.batchInsert(Rows.products(2_000)));

        assertThat(recording.roundTrips()).as("round trips\n" + recording.describe()).isEqualTo(40);
        assertThat(recording.largestBatch("insert into product")).as("most rows in one round trip").isEqualTo(50);
        assertThat(count("product")).as("products stored").isEqualTo(2_000);
    }

    @Test
    @DisplayName("JdbcTemplate: a name with commas, quotes, a backslash and a line break is stored exactly as sent")
    void jdbcTemplateStoresAwkwardNames() {
        jdbcImporter.batchInsert(List.of(new ProductRow("SKU-1", AWKWARD_NAME, new BigDecimal("7.50"))));

        assertThat(jdbc.queryForObject("select name from product", String.class)).isEqualTo(AWKWARD_NAME);
    }

    @Test
    @DisplayName("COPY: 2,000 products in one statement")
    void copyIsOneStatement() {
        Recording recording = record(() -> jdbcImporter.copy(Rows.products(2_000)));

        assertThat(recording.roundTrips()).as("round trips\n" + recording.describe()).isEqualTo(1);
        assertThat(recording.calls().getFirst().kind()).as("kind of round trip").isEqualTo(SqlCall.Kind.COPY);
        assertThat(count("product")).as("products stored").isEqualTo(2_000);
    }

    @Test
    @DisplayName("COPY: a name with commas, quotes, a backslash and a line break is stored exactly as sent")
    void copyStoresAwkwardNames() {
        List<ProductRow> rows = List.of(
                new ProductRow("SKU-1", AWKWARD_NAME, new BigDecimal("7.50")),
                new ProductRow("SKU-2", "Plain name", new BigDecimal("1.00")));

        try {
            jdbcImporter.copy(rows);
        } catch (RuntimeException e) {
            throw new AssertionError("COPY refused the rows: " + rootMessage(e), e);
        }

        assertThat(jdbc.queryForList("select name from product order by sku", String.class))
                .containsExactly(AWKWARD_NAME, "Plain name");
    }

    @Test
    @DisplayName("COPY: one bad row (a negative price) and nothing is stored, not even the rows before it")
    void oneBadRowStopsTheWholeCopy() {
        List<ProductRow> rows = new ArrayList<>(Rows.products(2_000));
        rows.set(1_500, new ProductRow("SKU-1501", "Product 1501", new BigDecimal("-1.00")));

        assertThatThrownBy(() -> jdbcImporter.copy(rows)).as("a negative price is refused by the database");

        assertThat(count("product")).as("products stored").isZero();
    }

    private static String rootMessage(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root.getMessage();
    }
}
