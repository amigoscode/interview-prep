package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.product.ProductRow;
import com.amigoscode.batching.support.IntegrationTest;
import com.amigoscode.batching.support.Rows;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 1. These tests pass on purpose: they pin down the problem so you can see what the fixes change. */
@Tag("task1")
class OneByOneIT extends IntegrationTest {

    @Test
    @DisplayName("One by one: 500 rows are 500 INSERTs, each in its own round trip and its own transaction (this documents the problem)")
    void everyRowIsItsOwnRoundTripAndTransaction() {
        Recording recording = record(() -> productImporter.importOneByOne(Rows.products(500)));

        assertThat(recording.roundTrips("insert into product")).as("INSERT round trips\n" + recording.describe()).isEqualTo(500);
        assertThat(recording.largestBatch("insert into product")).as("most rows in one round trip").isEqualTo(1);
        assertThat(recording.commits()).as("commits").isEqualTo(500);
        assertThat(count("product")).as("products stored").isEqualTo(500);
    }

    @Test
    @DisplayName("One by one: a bad row in the middle leaves every row before it in the database (this documents the problem)")
    void aBadRowLeavesHalfAnImport() {
        List<ProductRow> rows = new ArrayList<>(Rows.products(100));
        rows.set(60, new ProductRow("SKU-61", "Product 61", new BigDecimal("-1.00")));

        assertThatThrownBy(() -> productImporter.importOneByOne(rows)).as("a negative price is refused by the database");

        assertThat(count("product")).as("products left behind by a failed import").isEqualTo(60);
    }
}
