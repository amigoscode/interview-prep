package com.amigoscode.batching.imports;

import com.amigoscode.batching.price.PriceHistory;
import com.amigoscode.batching.product.JdbcProductImporter;
import com.amigoscode.batching.product.ProductImporter;
import com.amigoscode.batching.product.ProductRow;
import java.util.List;
import org.springframework.stereotype.Service;

/** Picks the importer. Deliberately not transactional: each importer decides its own transactions. */
@Service
public class ImportService {

    private final ProductImporter jpa;
    private final JdbcProductImporter jdbc;
    private final PriceHistory priceHistory;

    public ImportService(ProductImporter jpa, JdbcProductImporter jdbc, PriceHistory priceHistory) {
        this.jpa = jpa;
        this.jdbc = jdbc;
        this.priceHistory = priceHistory;
    }

    public long importProducts(ImportStrategy strategy, Iterable<ProductRow> rows) {
        return switch (strategy) {
            case ONE_BY_ONE -> jpa.importOneByOne(rows);
            case BATCHED -> jpa.importBatched(rows);
            case JDBC -> jdbc.batchInsert(rows);
            case COPY -> jdbc.copy(rows);
        };
    }

    public long updateProducts(List<ProductRow> rows) {
        return jpa.updateAll(rows);
    }

    public long recordPrices(List<ProductRow> rows) {
        return priceHistory.record(rows);
    }
}
