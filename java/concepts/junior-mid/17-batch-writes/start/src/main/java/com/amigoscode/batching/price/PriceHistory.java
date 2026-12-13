package com.amigoscode.batching.price;

import com.amigoscode.batching.product.ProductRow;
import java.time.Instant;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Writes one price change per row of the feed, all in one transaction. */
@Service
public class PriceHistory {

    private final PriceChangeRepository priceChanges;

    public PriceHistory(PriceChangeRepository priceChanges) {
        this.priceChanges = priceChanges;
    }

    @Transactional
    public int record(List<ProductRow> rows) {
        Instant now = Instant.now();
        List<PriceChange> changes = rows.stream()
                .map(row -> new PriceChange(row.sku(), row.price(), now))
                .toList();
        priceChanges.saveAll(changes);
        return changes.size();
    }
}
