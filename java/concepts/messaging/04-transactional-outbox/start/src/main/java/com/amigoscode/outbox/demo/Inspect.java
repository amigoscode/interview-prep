package com.amigoscode.outbox.demo;

import com.amigoscode.outbox.demo.TopicReader.Seen;
import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.order.OrderTopic;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;

/**
 * Shows the outbox and compares Postgres with the topic: the outbox rows by status and age, the
 * oldest event still waiting, which relay sent what, the orders against the distinct events on the
 * topic (read with read_committed, as billing reads it), and the duplicates billing has seen.
 * Run it with ./inspect (or .\inspect on Windows), ideally in a second terminal while
 * ./demo --pause is running.
 */
public final class Inspect {

    public static void main(String[] args) throws Exception {
        boolean watch = false;
        for (String arg : args) {
            if (arg.equals("--watch")) {
                watch = true;
            } else {
                System.out.println("Usage: ./inspect [--watch]     (Windows: .\\inspect ...)");
                System.out.println();
                System.out.println("  --watch    refresh every 2 seconds for one minute (Ctrl+C to stop)");
                return;
            }
        }
        Kafka.quietLogging();
        if (!Db.isUp()) {
            return;
        }
        int rounds = watch ? 30 : 1;
        for (int round = 0; round < rounds; round++) {
            try (Connection db = Db.connect()) {
                if (!tablesExist(db)) {
                    System.out.println();
                    System.out.println("The tables do not exist yet. Run ./demo first: the application creates them.");
                    return;
                }
                snapshot(db);
            }
            if (round < rounds - 1) {
                Thread.sleep(2000);
            }
        }
    }

    private static void snapshot(Connection db) throws Exception {
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                + "  Postgres at " + Db.URL + "  Kafka at " + Kafka.BOOTSTRAP + " ====");
        printOutbox(db);
        printOldestUnsent(db);
        printSentBy(db);
        printOrdersAndEvents(db);
        printBilling(db);
    }

    private static void printOutbox(Connection db) throws SQLException {
        System.out.println();
        System.out.println("OUTBOX ROWS BY STATUS (age = how long ago the row was written)");
        List<String[]> rows = Kafka.table("status", "rows", "oldest", "newest");
        query(db, """
                select case when sent_at is null then 'unsent' else 'sent' end as status, count(*) as n,
                       extract(epoch from now() - min(created_at)) as oldest, extract(epoch from now() - max(created_at)) as newest
                from outbox group by 1 order by 1 desc
                """, rs -> rows.add(new String[] {rs.getString("status"), rs.getString("n"),
                age(rs.getDouble("oldest")), age(rs.getDouble("newest"))}));
        if (rows.size() == 1) {
            System.out.println("  empty. Nothing has written to the outbox yet (or the cleanup deleted every sent row).");
        } else {
            Kafka.printTable(rows);
        }
    }

    private static void printOldestUnsent(Connection db) throws SQLException {
        System.out.println();
        System.out.println("OLDEST UNSENT EVENT (what the relay publishes next, and how long it has waited)");
        List<String[]> rows = Kafka.table("id", "event id", "type", "order", "waiting");
        query(db, """
                select id, event_id, type, aggregate_id, extract(epoch from now() - created_at) as waiting
                from outbox where sent_at is null order by id limit 1
                """, rs -> rows.add(new String[] {rs.getString("id"), rs.getString("event_id"), rs.getString("type"),
                rs.getString("aggregate_id"), age(rs.getDouble("waiting"))}));
        if (rows.size() == 1) {
            System.out.println("  none. Every row has been published.");
        } else {
            Kafka.printTable(rows);
        }
    }

    private static void printSentBy(Connection db) throws SQLException {
        System.out.println();
        System.out.println("SENT BY (which relay published how many rows)");
        List<String[]> rows = Kafka.table("relay", "rows", "first sent", "last sent");
        query(db, """
                select sent_by, count(*) as n, extract(epoch from now() - min(sent_at)) as first,
                       extract(epoch from now() - max(sent_at)) as last
                from outbox where sent_at is not null group by sent_by order by sent_by
                """, rs -> rows.add(new String[] {rs.getString("sent_by"), rs.getString("n"),
                age(rs.getDouble("first")), age(rs.getDouble("last"))}));
        if (rows.size() == 1) {
            System.out.println("  nothing sent yet.");
        } else {
            Kafka.printTable(rows);
        }
    }

    private static void printOrdersAndEvents(Connection db) throws Exception {
        System.out.println();
        System.out.println("ORDERS IN POSTGRES AND EVENTS ON THE TOPIC (read with isolation.level=read_committed, as billing reads it)");
        if (!Kafka.isUp()) {
            return;
        }
        try (Admin admin = Kafka.admin()) {
            if (!admin.listTopics().names().get().contains(OrderTopic.NAME)) {
                System.out.println("  the topic " + OrderTopic.NAME + " does not exist yet. Run ./demo first.");
                return;
            }
        }
        List<Seen> records = TopicReader.readAll(Kafka.BOOTSTRAP, OrderTopic.NAME, "read_committed");
        Set<String> orders = new HashSet<>();
        query(db, "select id from orders", rs -> orders.add(rs.getString("id")));
        Map<String, Long> byEventId = records.stream().filter(r -> r.eventId() != null)
                .collect(Collectors.groupingBy(Seen::eventId, Collectors.counting()));
        long withoutEventId = records.stream().filter(r -> r.eventId() == null).count();
        long republished = byEventId.values().stream().mapToLong(count -> count - 1).sum();
        Set<String> placed = records.stream().filter(r -> r.event().type() == EventType.PLACED)
                .map(r -> r.event().orderId()).collect(Collectors.toSet());
        long lost = orders.stream().filter(id -> !placed.contains(id)).count();
        long ghosts = placed.stream().filter(id -> !orders.contains(id)).count();

        List<String[]> rows = Kafka.table("", "count");
        rows.add(new String[] {"orders saved in Postgres", String.valueOf(orders.size())});
        rows.add(new String[] {"records on the topic", String.valueOf(records.size())});
        rows.add(new String[] {"distinct event ids on the topic", String.valueOf(byEventId.size())});
        if (withoutEventId > 0) {
            rows.add(new String[] {"records without an event-id header", String.valueOf(withoutEventId)});
        }
        rows.add(new String[] {"records whose event id was already on the topic", String.valueOf(republished)});
        rows.add(new String[] {"orders with no OrderPlaced on the topic", String.valueOf(lost)});
        rows.add(new String[] {"orders with an OrderPlaced but not in Postgres", String.valueOf(ghosts)});
        Kafka.printTable(rows);
    }

    private static void printBilling(Connection db) throws SQLException {
        System.out.println();
        System.out.println("BILLING (consumer group \"billing\")");
        List<String[]> rows = Kafka.table("", "count");
        query(db, """
                select (select count(*) from invoice) as invoices,
                       (select count(*) from invoice where status = 'OPEN') as open,
                       (select count(*) from (select order_id from invoice group by order_id having count(*) > 1) t) as twice,
                       (select count(*) from processed_event) as recorded,
                       (select coalesce(sum(duplicates), 0) from processed_event) as skipped
                """, rs -> {
            rows.add(new String[] {"invoices", rs.getString("invoices")});
            rows.add(new String[] {"open invoices", rs.getString("open")});
            rows.add(new String[] {"orders with more than one invoice", rs.getString("twice")});
            rows.add(new String[] {"event ids billing has recorded", rs.getString("recorded")});
            rows.add(new String[] {"duplicates billing has seen and skipped", rs.getString("skipped")});
        });
        Kafka.printTable(rows);
    }

    // ------------------------------------------------------------------ helpers

    private interface RowHandler {
        void handle(ResultSet rs) throws SQLException;
    }

    private static void query(Connection db, String sql, RowHandler handler) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement(sql); ResultSet rs = statement.executeQuery()) {
            while (rs.next()) {
                handler.handle(rs);
            }
        }
    }

    private static boolean tablesExist(Connection db) throws SQLException {
        try (PreparedStatement statement = db.prepareStatement("select to_regclass('public.outbox') is not null");
             ResultSet rs = statement.executeQuery()) {
            return rs.next() && rs.getBoolean(1);
        }
    }

    private static final Function<Double, String> AGE = seconds -> seconds < 120
            ? String.format(Locale.ROOT, "%.1f s ago", seconds)
            : String.format(Locale.ROOT, "%.0f min ago", seconds / 60);

    private static String age(double seconds) {
        return AGE.apply(seconds);
    }

    private Inspect() {
    }
}
