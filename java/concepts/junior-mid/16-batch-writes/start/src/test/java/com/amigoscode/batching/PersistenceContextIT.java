package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.batching.db.ManagedEntities;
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

/**
 * ManagedEntities counts the entities in the persistence context every time Hibernate flushes.
 * Every managed entity stays in memory, with a copy of its values for dirty checking, until the
 * transaction ends or the persistence context is cleared.
 */
@Tag("task6")
class PersistenceContextIT extends IntegrationTest {

    @Test
    @DisplayName("Memory: importing 2,000 products never holds more than 50 entities in the persistence context")
    void productsAreNotKeptInMemory() {
        record(() -> productImporter.importBatched(Rows.products(2_000)));

        assertThat(ManagedEntities.peak()).as("most entities in the persistence context at one flush").isLessThanOrEqualTo(50);
        assertThat(count("product")).as("products stored").isEqualTo(2_000);
    }

    @Test
    @DisplayName("Memory: with stock levels, never more than 200 entities (50 products and their 150 stock levels)")
    void productsWithStockAreNotKeptInMemory() {
        record(() -> productImporter.importBatched(Rows.productsWithStock(500, 0)));

        assertThat(ManagedEntities.peak()).as("most entities in the persistence context at one flush").isLessThanOrEqualTo(200);
        assertThat(count("stock_level")).as("stock levels stored").isEqualTo(1_500);
    }

    @Test
    @DisplayName("Memory: clearing every 50 rows keeps the batches full: still 40 INSERT batches of 50 for 2,000 products")
    void clearingKeepsTheBatchesFull() {
        Recording recording = record(() -> productImporter.importBatched(Rows.products(2_000)));

        assertThat(recording.roundTrips("insert into product")).as("INSERT round trips\n" + recording.describe()).isEqualTo(40);
        assertThat(recording.largestBatch("insert into product")).as("most rows in one round trip").isEqualTo(50);
    }

    @Test
    @DisplayName("Memory: flush is not commit: a bad row near the end still rolls back the whole import")
    void flushIsNotCommit() {
        List<ProductRow> rows = new ArrayList<>(Rows.products(2_000));
        rows.set(1_900, new ProductRow("SKU-1901", "Product 1901", new BigDecimal("-1.00")));

        assertThatThrownBy(() -> productImporter.importBatched(rows)).as("a negative price is refused by the database");

        assertThat(count("product")).as("products left behind by a failed import").isZero();
    }
}
