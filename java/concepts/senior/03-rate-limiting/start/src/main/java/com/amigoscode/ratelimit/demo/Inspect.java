package com.amigoscode.ratelimit.demo;

import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.ScoredValue;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

/**
 * Shows what the rate limiter has left in Redis: every limiter key with its value and TTL (and a
 * warning for a key that never expires), how many requests each client had served and rejected,
 * and the Lua scripts with the SHA1 that Redis caches them under. Run it with ./inspect (or
 * .\inspect on Windows) after ./demo.
 */
public final class Inspect {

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
        try (Redis redis = Redis.connectOrExplain()) {
            if (redis == null) {
                return;
            }
            int rounds = watch ? 60 : 1;
            for (int round = 0; round < rounds; round++) {
                snapshot(redis.commands());
                if (round < rounds - 1) {
                    Thread.sleep(1000);
                }
            }
        }
    }

    private static void snapshot(RedisCommands<String, String> redis) throws IOException {
        System.out.println();
        System.out.println("REDIS " + Redis.HOST + ":" + Redis.PORT + " at " + DateTimeFormatter.ofPattern("HH:mm:ss").format(LocalTime.now())
                + " (" + redis.dbsize() + " keys)");

        List<String> limiterKeys = scan(redis, "ratelimit:*");
        System.out.println();
        System.out.println("LIMITER KEYS (ttl -1 = Redis will never delete the key)");
        List<String> withoutTtl = new ArrayList<>();
        if (limiterKeys.isEmpty()) {
            System.out.println("  none. (The in-memory limiter and \"none\" keep nothing in Redis.)");
        } else {
            List<String[]> rows = new ArrayList<>();
            for (String key : limiterKeys) {
                long ttl = redis.ttl(key);
                if (ttl == -1) {
                    withoutTtl.add(key);
                }
                Long bytes = redis.memoryUsage(key);
                rows.add(new String[] {key, redis.type(key), ttl == -1 ? "-1 NEVER" : ttl + " s",
                        String.valueOf(bytes), value(redis, key)});
            }
            table(List.of("key", "type", "ttl", "bytes", "value"), rows);
        }

        System.out.println();
        System.out.println("REQUESTS PER CLIENT (all instances together, since the last ./demo)");
        List<String> statsKeys = scan(redis, "stats:*");
        if (statsKeys.isEmpty()) {
            System.out.println("  none yet.");
        } else {
            List<String[]> rows = new ArrayList<>();
            for (String key : statsKeys) {
                Map<String, String> stats = redis.hgetall(key);
                rows.add(new String[] {key.substring("stats:".length()),
                        stats.getOrDefault("served", "0"), stats.getOrDefault("rejected", "0"),
                        stats.getOrDefault("failedOpen", "0"), stats.getOrDefault("failedClosed", "0")});
            }
            table(List.of("client", "served (200)", "rejected (429)", "served, Redis down", "refused, Redis down"), rows);
        }

        System.out.println();
        System.out.println("LUA SCRIPTS (src/main/resources/scripts, called with EVALSHA)");
        Resource[] scripts = new PathMatchingResourcePatternResolver().getResources("classpath*:scripts/*.lua");
        if (scripts.length == 0) {
            System.out.println("  none.");
        } else {
            Arrays.sort(scripts, Comparator.comparing(Resource::getFilename));
            List<String[]> rows = new ArrayList<>();
            for (Resource script : scripts) {
                String sha1 = sha1(script);
                boolean cached = redis.scriptExists(sha1).getFirst();
                rows.add(new String[] {script.getFilename(), sha1, cached ? "yes" : "no (not run since the last ./demo)"});
            }
            table(List.of("script", "sha1", "in the Redis script cache"), rows);
        }

        System.out.println();
        if (!withoutTtl.isEmpty()) {
            System.out.println("WARNING: " + withoutTtl.size() + " limiter key(s) without a TTL: " + String.join(", ", withoutTtl));
            System.out.println("         Redis will never delete them. A counter that never resets locks its client out for good.");
        } else if (!limiterKeys.isEmpty()) {
            System.out.println("Every limiter key has a TTL.");
        }
    }

    /** A readable value for each kind of key the limiters write. */
    private static String value(RedisCommands<String, String> redis, String key) {
        return switch (redis.type(key)) {
            case "string" -> "count " + redis.get(key);
            case "hash" -> {
                Map<String, String> fields = redis.hgetall(key);
                String tokens = fields.get("tokens");
                String ts = fields.get("ts");
                yield "tokens " + (tokens == null ? "?" : String.format(Locale.ROOT, "%.3f", Double.parseDouble(tokens)))
                        + ", last refill " + (ts == null ? "?" : time(Long.parseLong(ts)));
            }
            case "zset" -> {
                long entries = redis.zcard(key);
                List<ScoredValue<String>> oldest = redis.zrangeWithScores(key, 0, 0);
                List<ScoredValue<String>> newest = redis.zrangeWithScores(key, -1, -1);
                yield entries + " entries" + (entries == 0 ? "" : ", " + time((long) oldest.getFirst().getScore())
                        + " to " + time((long) newest.getFirst().getScore()));
            }
            default -> "";
        };
    }

    private static String time(long epochMillis) {
        return DateTimeFormatter.ofPattern("HH:mm:ss.SSS").format(LocalTime.ofInstant(Instant.ofEpochMilli(epochMillis), ZoneOffset.UTC));
    }

    /** The SHA1 Redis gives a script: of its text, as UTF-8. */
    private static String sha1(Resource script) throws IOException {
        try (InputStream in = script.getInputStream()) {
            byte[] text = new String(in.readAllBytes(), StandardCharsets.UTF_8).getBytes(StandardCharsets.UTF_8);
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(text));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static List<String> scan(RedisCommands<String, String> redis, String pattern) {
        TreeSet<String> keys = new TreeSet<>();
        ScanCursor cursor = ScanCursor.INITIAL;
        do {
            KeyScanCursor<String> page = redis.scan(cursor, ScanArgs.Builder.matches(pattern).limit(500));
            keys.addAll(page.getKeys());
            cursor = page;
        } while (!cursor.isFinished());
        return new ArrayList<>(keys);
    }

    private static void table(List<String> headings, List<String[]> rows) {
        int[] widths = new int[headings.size()];
        for (int i = 0; i < widths.length; i++) {
            widths[i] = headings.get(i).length();
            for (String[] row : rows) {
                widths[i] = Math.max(widths[i], row[i].length());
            }
        }
        printRow(headings.toArray(String[]::new), widths);
        String[] rule = new String[widths.length];
        for (int i = 0; i < widths.length; i++) {
            rule[i] = "-".repeat(widths[i]);
        }
        printRow(rule, widths);
        rows.forEach(row -> printRow(row, widths));
    }

    private static void printRow(String[] cells, int[] widths) {
        StringBuilder line = new StringBuilder(" ");
        for (int i = 0; i < cells.length; i++) {
            line.append(' ').append(i == cells.length - 1 ? cells[i] : String.format("%-" + widths[i] + "s", cells[i]));
            if (i < cells.length - 1) {
                line.append(' ');
            }
        }
        System.out.println(line.toString().stripTrailing());
    }

    private Inspect() {
    }
}
