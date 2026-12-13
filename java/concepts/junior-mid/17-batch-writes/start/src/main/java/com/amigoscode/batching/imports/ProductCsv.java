package com.amigoscode.batching.imports;

import com.amigoscode.batching.product.ProductRow;
import java.io.IOException;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NoSuchElementException;

/**
 * Reads a product feed one row at a time, so a big file is never held in memory as a whole.
 *
 * <pre>
 * sku,name,price,LON,MAN
 * SKU-00001,"Mug, large",7.50,12,3
 * </pre>
 *
 * The first three columns are fixed. Every column after them is a warehouse, and its value is the
 * stock in that warehouse. Fields may be quoted with double quotes, and a quote inside a quoted
 * field is written twice ("").
 */
public final class ProductCsv implements Iterable<ProductRow> {

    private final Reader reader;
    private boolean used;

    private ProductCsv(Reader reader) {
        this.reader = reader;
    }

    public static ProductCsv read(Reader reader) {
        return new ProductCsv(reader);
    }

    /** Can be iterated once: the rows are read from the reader as you go. */
    @Override
    public Iterator<ProductRow> iterator() {
        if (used) {
            throw new IllegalStateException("A ProductCsv can only be read once");
        }
        used = true;
        Records records = new Records(reader);
        List<String> header = records.next();
        if (header == null || header.size() < 3
                || !header.get(0).equals("sku") || !header.get(1).equals("name") || !header.get(2).equals("price")) {
            throw new BadCsvException(1, "the first line must be the header sku,name,price followed by optional warehouse codes");
        }
        List<String> warehouses = List.copyOf(header.subList(3, header.size()));
        return new Iterator<>() {

            private List<String> next = records.next();

            @Override
            public boolean hasNext() {
                return next != null;
            }

            @Override
            public ProductRow next() {
                if (next == null) {
                    throw new NoSuchElementException();
                }
                ProductRow row = toRow(next, records.line(), header.size(), warehouses);
                next = records.next();
                return row;
            }
        };
    }

    /** Reads the whole file into a list. Fine for a small file, or when you need every row at once. */
    public List<ProductRow> toList() {
        List<ProductRow> rows = new ArrayList<>();
        forEach(rows::add);
        return rows;
    }

    private static ProductRow toRow(List<String> fields, int line, int columns, List<String> warehouses) {
        if (fields.size() != columns) {
            throw new BadCsvException(line, "expected " + columns + " fields, found " + fields.size());
        }
        if (fields.get(0).isBlank()) {
            throw new BadCsvException(line, "sku is empty");
        }
        BigDecimal price;
        try {
            price = new BigDecimal(fields.get(2).trim());
        } catch (NumberFormatException e) {
            throw new BadCsvException(line, "price is not a number: " + fields.get(2));
        }
        Map<String, Integer> stock = new LinkedHashMap<>();
        for (int i = 0; i < warehouses.size(); i++) {
            String value = fields.get(3 + i).trim();
            try {
                stock.put(warehouses.get(i), Integer.parseInt(value));
            } catch (NumberFormatException e) {
                throw new BadCsvException(line, "stock for " + warehouses.get(i) + " is not a whole number: " + value);
            }
        }
        return new ProductRow(fields.get(0).trim(), fields.get(1), price, stock);
    }

    /** Splits the text into records of fields. Knows about quotes, nothing else. */
    private static final class Records {

        private final Reader reader;
        private int linesRead;
        private int recordStart;

        Records(Reader reader) {
            this.reader = reader;
        }

        /** The line the last record started on. */
        int line() {
            return recordStart;
        }

        /** The next record, or null at the end of the file. Empty lines are skipped. */
        List<String> next() {
            int c = read();
            while (c == '\n' || c == '\r') {
                if (c == '\n') {
                    linesRead++;
                }
                c = read();
            }
            if (c == -1) {
                return null;
            }
            recordStart = linesRead + 1;
            List<String> fields = new ArrayList<>();
            StringBuilder field = new StringBuilder();
            boolean quoted = false;
            while (true) {
                if (quoted) {
                    if (c == -1) {
                        throw new BadCsvException(recordStart, "a quoted field is never closed");
                    }
                    if (c == '"') {
                        int after = read();
                        if (after != '"') {
                            quoted = false;
                            c = after;
                            continue;
                        }
                        field.append('"');
                    } else {
                        if (c == '\n') {
                            linesRead++;
                        }
                        field.append((char) c);
                    }
                } else if (c == '"' && field.isEmpty()) {
                    quoted = true;
                } else if (c == ',') {
                    fields.add(field.toString());
                    field.setLength(0);
                } else if (c == '\n' || c == -1) {
                    if (c == '\n') {
                        linesRead++;
                    }
                    fields.add(field.toString());
                    return fields;
                } else if (c != '\r') {
                    field.append((char) c);
                }
                c = read();
            }
        }

        private int read() {
            try {
                return reader.read();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }
}
