package com.amigoscode.batching.support;

import com.amigoscode.batching.product.ProductRow;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Rows of a feed, made up in the test. */
public final class Rows {

    public static List<ProductRow> products(int count) {
        return products(count, "SKU-");
    }

    /** Different prefixes give different SKUs, so two imports in one test do not clash. */
    public static List<ProductRow> products(int count, String skuPrefix) {
        List<ProductRow> rows = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            rows.add(new ProductRow(skuPrefix + i, "Product " + i, price(i)));
        }
        return rows;
    }

    /** Every product with stock in three warehouses. {@code day} changes the price and the stock. */
    public static List<ProductRow> productsWithStock(int count, int day) {
        List<ProductRow> rows = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            rows.add(new ProductRow("SKU-" + i, "Product " + i, price(i).add(BigDecimal.valueOf(day)),
                    Map.of("GLA", (i + day) % 10, "LON", (i + 2 * day) % 10, "MAN", (i + 3 * day) % 10)));
        }
        return rows;
    }

    /** 1.00, 1.01, ... so the total of the prices tells you whether every row arrived once. */
    public static BigDecimal price(int i) {
        return BigDecimal.valueOf(100 + i, 2);
    }

    private Rows() {
    }
}
