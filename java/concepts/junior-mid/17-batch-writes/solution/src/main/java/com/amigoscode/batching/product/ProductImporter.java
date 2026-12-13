package com.amigoscode.batching.product;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Imports the supplier's feed with JPA. */
@Service
public class ProductImporter {

    /** Postgres accepts at most 32,767 bind parameters in one statement, so a long IN list is split. */
    private static final int SKUS_PER_QUERY = 1_000;

    private final ProductRepository products;
    private final EntityManager entityManager;
    private final int batchSize;

    public ProductImporter(ProductRepository products, EntityManager entityManager,
                           @Value("${spring.jpa.properties.hibernate.jdbc.batch_size:50}") int batchSize) {
        this.products = products;
        this.entityManager = entityManager;
        this.batchSize = batchSize;
    }

    /**
     * The reference. Not @Transactional, so every save() is its own transaction: one INSERT and one
     * COMMIT per row. Leave this one as it is, so you can always compare against it.
     */
    public int importOneByOne(Iterable<ProductRow> rows) {
        int count = 0;
        for (ProductRow row : rows) {
            products.save(Product.from(row));
            count++;
        }
        return count;
    }

    /**
     * The whole file in one transaction. Every batchSize products the persistence context is flushed
     * (the INSERTs are sent, as one JDBC batch) and cleared (Hibernate forgets those entities), so
     * memory stays flat however big the file is. Still one transaction: flush is not commit.
     */
    @Transactional
    public int importBatched(Iterable<ProductRow> rows) {
        List<Product> chunk = new ArrayList<>(batchSize);
        int count = 0;
        for (ProductRow row : rows) {
            chunk.add(Product.from(row));
            count++;
            if (chunk.size() == batchSize) {
                saveAndForget(chunk);
            }
        }
        saveAndForget(chunk);
        return count;
    }

    private void saveAndForget(List<Product> chunk) {
        products.saveAll(chunk);
        entityManager.flush();
        entityManager.clear();
        chunk.clear();
    }

    /** The next day's feed: same SKUs, new prices and new stock. Returns how many products changed. */
    @Transactional
    public int updateAll(List<ProductRow> rows) {
        Map<String, ProductRow> bySku = new LinkedHashMap<>();
        rows.forEach(row -> bySku.put(row.sku(), row));
        List<String> skus = new ArrayList<>(bySku.keySet());
        int updated = 0;
        for (int from = 0; from < skus.size(); from += SKUS_PER_QUERY) {
            List<String> page = skus.subList(from, Math.min(from + SKUS_PER_QUERY, skus.size()));
            for (Product product : products.findWithStockLevelsBySkuIn(page)) {
                product.update(bySku.get(product.getSku()));
                updated++;
            }
        }
        // No save() needed: every product is managed, so Hibernate sends an UPDATE for each one it
        // finds changed when the transaction commits.
        return updated;
    }
}
