package com.amigoscode.caching.demo;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.sync.RedisCommands;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Shows what is in Redis right now (every key, its TTL and its value, byte for byte) and puts each
 * product row from Postgres next to its cached copy, so a stale entry is easy to see. Run it with
 * ./inspect (or .\inspect on Windows).
 */
public final class Inspect {

    private static final Pattern PRICE = Pattern.compile("\"price\"\\s*:\\s*([0-9.]+)");
    private static final int VALUE_WIDTH = 72;

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        for (String arg : args) {
            if (arg.equals("--watch")) {
                watch = true;
            } else {
                System.out.println("Usage: ./inspect [--watch]     (Windows: .\\inspect [--watch])");
                System.out.println();
                System.out.println("  --watch   refresh every second for one minute (Ctrl+C to stop)");
                return;
            }
        }
        if (!Db.isUp()) {
            return;
        }
        try (Redis redis = Redis.connectOrExplain(); Connection db = redis == null ? null : Db.connect()) {
            if (redis == null) {
                return;
            }
            int rounds = watch ? 60 : 1;
            for (int round = 0; round < rounds; round++) {
                snapshot(redis.commands(), db);
                if (round < rounds - 1) {
                    Thread.sleep(1000);
                }
            }
        }
    }

    private static void snapshot(RedisCommands<byte[], byte[]> redis, Connection db) throws SQLException {
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss.SSS")) + " ====");
        System.out.println();

        List<String> keys = keys(redis);
        Map<String, byte[]> values = new HashMap<>();
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"key", "ttl", "bytes", "value"});
        for (String key : keys) {
            byte[] name = key.getBytes(StandardCharsets.UTF_8);
            long ttl = redis.ttl(name);
            byte[] value = "string".equals(redis.type(name)) ? redis.get(name) : null;
            if (value != null) {
                values.put(key, value);
            }
            rows.add(new String[] {
                    key,
                    ttl == -1 ? "-1 (never expires)" : ttl == -2 ? "gone" : ttl + " s",
                    value == null ? "" : String.valueOf(value.length),
                    value == null ? "(" + redis.type(name) + ")" : printable(value)});
        }
        System.out.println("REDIS " + Redis.HOST + ":" + Redis.PORT + " (" + keys.size() + " " + (keys.size() == 1 ? "key" : "keys") + ")");
        if (keys.isEmpty()) {
            System.out.println("  empty. Nothing has been cached.");
        } else {
            printTable(rows);
        }

        System.out.println();
        System.out.println("POSTGRES NEXT TO THE CACHE");
        List<String[]> products = new ArrayList<>();
        products.add(new String[] {"id", "name", "price_in_db", "cached_as", "price_in_cache", "verdict"});
        try (Statement statement = db.createStatement();
             ResultSet result = statement.executeQuery("select id, name, price::text from product order by id")) {
            while (result.next()) {
                String id = result.getString(1);
                String price = result.getString(3);
                String key = "products::" + id;
                byte[] value = values.get(key);
                String cachedPrice;
                String verdict;
                if (value == null) {
                    cachedPrice = "";
                    verdict = "not cached";
                } else if (value.length > 0 && value[0] == '{') {
                    Matcher matcher = PRICE.matcher(new String(value, StandardCharsets.UTF_8));
                    cachedPrice = matcher.find() ? matcher.group(1) : "?";
                    verdict = cachedPrice.equals(price) ? "same" : "STALE";
                } else {
                    cachedPrice = "(not JSON)";
                    verdict = "cannot tell: Java serialization";
                }
                products.add(new String[] {id, result.getString(2), price, value == null ? "" : key, cachedPrice, verdict});
            }
        }
        printTable(products);

        System.out.println();
        System.out.println("PRICE CHANGES (newest first)");
        List<String[]> changes = new ArrayList<>();
        changes.add(new String[] {"product_id", "old_price", "new_price", "changed_at"});
        try (Statement statement = db.createStatement();
             ResultSet result = statement.executeQuery("""
                     select product_id, old_price::text, new_price::text, to_char(changed_at, 'HH24:MI:SS.MS')
                       from price_change order by id desc limit 5
                     """)) {
            while (result.next()) {
                changes.add(new String[] {result.getString(1), result.getString(2), result.getString(3), result.getString(4)});
            }
        }
        if (changes.size() == 1) {
            System.out.println("  none");
        } else {
            printTable(changes);
        }
    }

    private static List<String> keys(RedisCommands<byte[], byte[]> redis) {
        List<String> keys = new ArrayList<>();
        ScanCursor cursor = ScanCursor.INITIAL;
        do {
            KeyScanCursor<byte[]> page = redis.scan(cursor, ScanArgs.Builder.limit(100));
            page.getKeys().forEach(key -> keys.add(new String(key, StandardCharsets.UTF_8)));
            cursor = page;
        } while (!cursor.isFinished());
        keys.sort(null);
        return keys;
    }

    /** The value as text, with every byte that is not printable ASCII shown as \xNN. */
    private static String printable(byte[] value) {
        StringBuilder text = new StringBuilder();
        for (byte b : value) {
            int c = b & 0xff;
            if (c >= 0x20 && c < 0x7f) {
                text.append((char) c);
            } else {
                text.append(String.format("\\x%02x", c));
            }
            if (text.length() >= VALUE_WIDTH) {
                return text.substring(0, VALUE_WIDTH) + "...";
            }
        }
        return text.toString();
    }

    private static void printTable(List<String[]> rows) {
        int[] widths = new int[rows.get(0).length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder("  ");
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
    }

    private Inspect() {
    }
}
