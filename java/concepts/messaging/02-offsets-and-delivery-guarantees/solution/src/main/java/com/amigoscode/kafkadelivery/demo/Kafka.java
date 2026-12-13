package com.amigoscode.kafkadelivery.demo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.AdminClientConfig;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Connection settings and small helpers shared by the demo and inspect tools. */
final class Kafka {

    /** Same default as application.properties. */
    static final String BOOTSTRAP = env("KAFKA_BOOTSTRAP_SERVERS", "localhost:9202");

    private Kafka() {
    }

    static Admin admin() {
        return Admin.create(Map.of(
                AdminClientConfig.BOOTSTRAP_SERVERS_CONFIG, BOOTSTRAP,
                AdminClientConfig.CLIENT_ID_CONFIG, "inspect",
                AdminClientConfig.REQUEST_TIMEOUT_MS_CONFIG, 5000,
                AdminClientConfig.DEFAULT_API_TIMEOUT_MS_CONFIG, 10000));
    }

    /** Returns false, after printing what to do, when Kafka is not reachable. */
    static boolean isUp() {
        Admin admin = admin();
        try {
            admin.describeCluster().clusterId().get(8, TimeUnit.SECONDS);
            return true;
        } catch (Exception e) {
            System.out.println();
            System.out.println("Cannot reach Kafka at " + BOOTSTRAP);
            System.out.println("Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            System.out.println("(" + e.getClass().getSimpleName() + ")");
            return false;
        } finally {
            admin.close(Duration.ofSeconds(1));
        }
    }

    /**
     * The Kafka client logs every connection attempt and every config it reads. Keep the output of
     * the tools readable: warnings and errors only.
     */
    static void quietLogging() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext context) {
            context.getLogger(Logger.ROOT_LOGGER_NAME).setLevel(Level.WARN);
            context.getLogger("org.apache.kafka").setLevel(Level.ERROR);
        }
    }

    /** Prints rows as a plain text table. The first row is the header. */
    static void printTable(List<String[]> rows) {
        printTable(rows, "  ");
    }

    /** The same, with every line starting with {@code indent}. */
    static void printTable(List<String[]> rows, String indent) {
        if (rows.size() <= 1) {
            return;
        }
        int[] widths = new int[rows.get(0).length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder(indent);
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder(indent);
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
    }

    static List<String[]> table(String... header) {
        List<String[]> rows = new ArrayList<>();
        rows.add(header);
        return rows;
    }

    static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
