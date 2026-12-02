package com.amigoscode.batching;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.price.PriceChange;
import com.amigoscode.batching.support.IntegrationTest;
import com.amigoscode.batching.support.Rows;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/** PriceChange ids are UUIDs made in Java, so the id is never null, not even before the first save. */
@Tag("task7")
class PriceHistoryIT extends IntegrationTest {

    @Autowired
    private TransactionTemplate transaction;

    @Test
    @DisplayName("Assigned ids: saving 1,000 price changes sends no SELECT, only 20 INSERT batches")
    void noSelectBeforeEveryInsert() {
        Recording recording = record(() -> priceHistory.record(Rows.products(1_000)));

        String sent = "\n" + recording.describe();
        assertThat(recording.roundTrips("select")).as("SELECT round trips" + sent).isZero();
        assertThat(recording.roundTrips("insert into price_change")).as("INSERT round trips" + sent).isEqualTo(20);
        assertThat(count("price_change")).as("price changes stored").isEqualTo(1_000);
    }

    @Test
    @DisplayName("Assigned ids: saveAll() returns the objects you gave it (persist), not copies of them (merge)")
    void saveAllPersistsTheSameObjects() {
        List<PriceChange> changes = List.of(
                new PriceChange("SKU-1", new BigDecimal("1.00"), Instant.now()),
                new PriceChange("SKU-2", new BigDecimal("2.00"), Instant.now()));

        List<PriceChange> saved = transaction.execute(status -> priceChanges.saveAll(changes));

        assertThat(saved).as("what saveAll returned").hasSize(2);
        assertThat(saved.get(0)).as("the first object saveAll returned").isSameAs(changes.get(0));
        assertThat(saved.get(1)).as("the second object saveAll returned").isSameAs(changes.get(1));
    }

    @Test
    @DisplayName("Assigned ids: a price change loaded from the database and saved again is updated, not inserted a second time")
    void aLoadedPriceChangeIsUpdated() {
        PriceChange original = new PriceChange("SKU-1", new BigDecimal("1.00"), Instant.now());
        transaction.executeWithoutResult(status -> priceChanges.save(original));

        PriceChange loaded = priceChanges.findById(original.getId()).orElseThrow();
        loaded.setPrice(new BigDecimal("1.50"));
        transaction.executeWithoutResult(status -> priceChanges.save(loaded));

        assertThat(count("price_change")).as("price change rows").isEqualTo(1);
        assertThat(jdbc.queryForObject("select price from price_change", BigDecimal.class)).as("the stored price")
                .isEqualByComparingTo("1.50");
    }
}
