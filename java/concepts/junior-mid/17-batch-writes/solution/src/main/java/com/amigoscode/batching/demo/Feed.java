package com.amigoscode.batching.demo;

import java.math.BigDecimal;
import java.util.List;

/** Builds the supplier's CSV feed. Same input every time, so two runs can be compared. */
final class Feed {

    static final List<String> WAREHOUSES = List.of("GLA", "LON", "MAN");

    private static final String[] COLOURS = {"Black", "White", "Red", "Blue", "Green", "Grey", "Yellow", "Navy"};
    private static final String[] THINGS = {"mug", "kettle", "lamp", "chair", "desk", "pillow", "towel", "teapot", "vase", "clock"};

    private Feed() {
    }

    /** The first feed: new products, optionally with stock in three warehouses. */
    static String products(int rows, boolean withStock) {
        return build(rows, withStock, 0);
    }

    /** The next day's feed: the same SKUs, every price up by 10% and different stock. */
    static String nextDay(int rows) {
        return build(rows, true, 1);
    }

    private static String build(int rows, boolean withStock, int day) {
        StringBuilder csv = new StringBuilder(rows * 48);
        csv.append("sku,name,price");
        if (withStock) {
            WAREHOUSES.forEach(warehouse -> csv.append(',').append(warehouse));
        }
        csv.append('\n');
        for (int i = 1; i <= rows; i++) {
            BigDecimal price = BigDecimal.valueOf(100 + (i * 37L) % 9900, 2);
            if (day > 0) {
                price = price.multiply(new BigDecimal("1.10")).setScale(2, java.math.RoundingMode.HALF_UP);
            }
            csv.append(sku(i)).append(',')
                    .append(COLOURS[i % COLOURS.length]).append(' ').append(THINGS[i % THINGS.length]).append(" no. ").append(i)
                    .append(',').append(price.toPlainString());
            if (withStock) {
                for (int w = 0; w < WAREHOUSES.size(); w++) {
                    csv.append(',').append((i * (w + 3) + day * 5) % 40);
                }
            }
            csv.append('\n');
        }
        return csv.toString();
    }

    static String sku(int i) {
        return String.format("SKU-%06d", i);
    }
}
