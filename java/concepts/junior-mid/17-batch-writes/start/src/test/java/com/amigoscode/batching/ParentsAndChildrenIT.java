package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.support.IntegrationTest;
import com.amigoscode.batching.support.Rows;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** 500 products with 3 stock levels each: 500 parents and 1,500 children saved in one go. */
@Tag("task5")
class ParentsAndChildrenIT extends IntegrationTest {

    @Test
    @DisplayName("Insert: 500 products and 1,500 stock levels go in full batches: 10 product batches and 30 stock level batches")
    void insertsAreSortedIntoFullBatches() {
        Recording recording = record(() -> productImporter.importBatched(Rows.productsWithStock(500, 0)));

        String sent = "\n" + recording.describe();
        assertThat(recording.roundTrips("insert into product")).as("product INSERT round trips" + sent).isLessThanOrEqualTo(10);
        assertThat(recording.roundTrips("insert into stock_level")).as("stock level INSERT round trips" + sent).isLessThanOrEqualTo(30);
    }

    @Test
    @DisplayName("Insert: stock levels get their ids from a sequence too, at most 31 nextval calls for 1,500 of them")
    void stockLevelIdsComeFromASequence() {
        Recording recording = record(() -> productImporter.importBatched(Rows.productsWithStock(500, 0)));

        assertThat(recording.roundTrips("select nextval('stock_level_seq')"))
                .as("nextval('stock_level_seq') round trips\n" + recording.describe()).isBetween(1, 31);
    }

    @Test
    @DisplayName("Update: a new price and new stock for 500 products takes at most 40 UPDATE round trips, not 1,000")
    void updatesAreSortedIntoFullBatches() {
        productImporter.importBatched(Rows.productsWithStock(500, 0));

        Recording recording = record(() -> productImporter.updateAll(Rows.productsWithStock(500, 1)));

        assertThat(recording.roundTrips("update")).as("UPDATE round trips\n" + recording.describe()).isLessThanOrEqualTo(40);
        assertThat(stockLevelsMatching(1)).as("stock levels that now hold the next day's quantity").isEqualTo(1_500);
        // Every price went up by 1.00: 1.01 + ... + 6.00 is 1,752.50, plus 500 x 1.00.
        assertThat(jdbc.queryForObject("select sum(price) from product", java.math.BigDecimal.class))
                .as("sum of the new prices").isEqualByComparingTo("2252.50");
    }

    @Test
    @DisplayName("Insert: every stock level is stored and points to its own product")
    void everyStockLevelBelongsToItsProduct() {
        productImporter.importBatched(Rows.productsWithStock(500, 0));

        assertThat(count("stock_level")).as("stock levels stored").isEqualTo(1_500);
        assertThat(stockLevelsMatching(0)).as("stock levels whose quantity matches their own product's row").isEqualTo(1_500);
    }

    /** Stock levels whose quantity is what Rows.productsWithStock(.., day) gave their product. */
    private long stockLevelsMatching(int day) {
        return jdbc.queryForObject("""
                select count(*)
                  from stock_level s
                  join product p on p.id = s.product_id
                 where s.quantity = (cast(substring(p.sku from 5) as int)
                                     + ? * case s.warehouse when 'GLA' then 1 when 'LON' then 2 else 3 end) % 10
                """, Long.class, day);
    }
}
