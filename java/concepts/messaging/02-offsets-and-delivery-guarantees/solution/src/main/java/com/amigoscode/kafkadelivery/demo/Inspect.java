package com.amigoscode.kafkadelivery.demo;

import com.amigoscode.kafkadelivery.exactlyonce.CreditForwarder;
import com.amigoscode.kafkadelivery.exactlyonce.TopicReader;
import com.amigoscode.kafkadelivery.lag.ConsumerLag;
import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import com.amigoscode.kafkadelivery.wallet.WalletListener;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.MemberDescription;
import org.apache.kafka.common.TopicPartition;

/**
 * Shows what Kafka and Postgres know right now: for group "wallet", the committed offset against
 * the end offset of every partition of payments; the members of the group and their partitions;
 * what the wallet tables hold; and every wallet's balance against what the payments on the topic
 * add up to. Run it with ./inspect (or .\inspect on Windows), ideally in a second terminal while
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
        if (!Kafka.isUp() || !Db.isUp()) {
            return;
        }
        try (Admin admin = Kafka.admin()) {
            int rounds = watch ? 30 : 1;
            for (int round = 0; round < rounds; round++) {
                snapshot(admin);
                if (round < rounds - 1) {
                    Thread.sleep(2000);
                }
            }
        }
    }

    private static void snapshot(Admin admin) throws Exception {
        System.out.println();
        System.out.println("==== " + LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"))
                + "  Kafka at " + Kafka.BOOTSTRAP + "  Postgres at " + Db.URL + " ====");
        Set<String> topics = admin.listTopics().names().get();
        if (!topics.contains(PaymentTopic.NAME)) {
            System.out.println();
            System.out.println("No " + PaymentTopic.NAME + " topic yet. Run ./demo first.");
            return;
        }
        printOffsets(admin);
        printMembers(admin);
        if (topics.contains(CreditForwarder.OUTPUT_TOPIC)) {
            printTransactionalTopic();
        }
        printDatabase();
    }

    private static void printOffsets(Admin admin) {
        System.out.println();
        System.out.println("OFFSETS OF GROUP \"" + WalletListener.GROUP + "\" ON " + PaymentTopic.NAME
                + " (committed = the next record the group will read after a restart)");
        List<String[]> rows = Kafka.table("partition", "committed offset", "end offset", "lag (not yet committed)");
        long committed = 0;
        long end = 0;
        for (ConsumerLag.PartitionLag lag : ConsumerLag.of(admin, WalletListener.GROUP, PaymentTopic.NAME)) {
            rows.add(new String[] {lag.partition().toString(), lag.committed() == null ? "none" : String.valueOf(lag.committed()),
                    String.valueOf(lag.end()), String.valueOf(lag.lag())});
            committed += lag.committed() == null ? 0 : lag.committed();
            end += lag.end();
        }
        rows.add(new String[] {"total", String.valueOf(committed), String.valueOf(end), String.valueOf(end - committed)});
        Kafka.printTable(rows);
    }

    private static void printMembers(Admin admin) throws Exception {
        System.out.println();
        ConsumerGroupDescription group;
        try {
            group = admin.describeConsumerGroups(List.of(WalletListener.GROUP)).all().get().get(WalletListener.GROUP);
        } catch (java.util.concurrent.ExecutionException e) {
            System.out.println("GROUP \"" + WalletListener.GROUP + "\": does not exist yet. It appears when its first consumer joins.");
            return;
        }
        System.out.println("MEMBERS OF GROUP \"" + WalletListener.GROUP + "\" (state: " + group.groupState() + ")");
        if (group.members().isEmpty()) {
            System.out.println("  none. No wallet consumer is running right now; the committed offsets above are all that is left.");
            return;
        }
        List<String[]> rows = Kafka.table("member (client id)", "host", "partitions");
        group.members().stream().sorted(Comparator.comparing(MemberDescription::clientId)).forEach(m -> {
            Set<TopicPartition> assigned = m.assignment().topicPartitions();
            rows.add(new String[] {m.clientId(), m.host(), assigned.isEmpty() ? "none" : assigned.stream()
                    .sorted(Comparator.comparingInt(TopicPartition::partition)).map(TopicPartition::toString).collect(Collectors.joining(", "))});
        });
        Kafka.printTable(rows);
    }

    private static void printTransactionalTopic() {
        List<String> committed = TopicReader.values(Kafka.BOOTSTRAP, CreditForwarder.OUTPUT_TOPIC, "read_committed");
        List<String> uncommitted = TopicReader.values(Kafka.BOOTSTRAP, CreditForwarder.OUTPUT_TOPIC, "read_uncommitted");
        System.out.println();
        System.out.println("TOPIC " + CreditForwarder.OUTPUT_TOPIC + " (written in Kafka transactions)");
        System.out.println("  records a read_committed consumer sees:    " + committed.size());
        System.out.println("  records a read_uncommitted consumer sees:  " + uncommitted.size()
                + (uncommitted.size() > committed.size() ? "  (records of aborted or still open transactions)" : ""));
    }

    private static void printDatabase() throws Exception {
        // What every wallet should hold: every distinct event on the topic, credited once.
        Map<String, PaymentReceived> distinct = new LinkedHashMap<>();
        List<String> values = TopicReader.values(Kafka.BOOTSTRAP, PaymentTopic.NAME, "read_uncommitted");
        for (String value : values) {
            PaymentReceived payment = PaymentReceived.parse(value);
            distinct.putIfAbsent(payment.eventId(), payment);
        }
        Map<String, Long> expected = new TreeMap<>();
        distinct.values().forEach(p -> expected.merge(p.walletId(), p.amountCents(), Long::sum));

        try (Connection db = Db.connect()) {
            long lines = Db.count(db, "select count(*) from statement_line");
            long linesDistinct = Db.count(db, "select count(distinct event_id) from statement_line");
            System.out.println();
            System.out.println("POSTGRES");
            System.out.println("  Records on " + PaymentTopic.NAME + ":        " + values.size() + " (" + distinct.size() + " different event ids)");
            System.out.println("  Statement lines (credits):  " + lines + " (" + linesDistinct + " different event ids, "
                    + (lines - linesDistinct) + " duplicates)");
            if (Db.tableExists(db, "processed_events")) {
                System.out.println("  Rows in processed_events:   " + Db.count(db, "select count(*) from processed_events"));
            } else {
                System.out.println("  Rows in processed_events:   no such table yet (Task 4)");
            }

            System.out.println();
            System.out.println("WALLETS (expected = every event on " + PaymentTopic.NAME + " credited exactly once)");
            Set<String> wallets = new HashSet<>(expected.keySet());
            Map<String, Long> balances = new TreeMap<>();
            try (PreparedStatement statement = db.prepareStatement("select id, balance_cents from wallet");
                 ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    balances.put(rs.getString(1), rs.getLong(2));
                    wallets.add(rs.getString(1));
                }
            }
            List<String[]> rows = Kafka.table("wallet", "expected", "balance", "difference");
            long expectedTotal = 0;
            long balanceTotal = 0;
            for (String wallet : new ArrayList<>(new java.util.TreeSet<>(wallets))) {
                long e = expected.getOrDefault(wallet, 0L);
                long b = balances.getOrDefault(wallet, 0L);
                expectedTotal += e;
                balanceTotal += b;
                rows.add(new String[] {wallet, Db.money(e), Db.money(b), signed(b - e)});
            }
            rows.add(new String[] {"total", Db.money(expectedTotal), Db.money(balanceTotal), signed(balanceTotal - expectedTotal)});
            Kafka.printTable(rows);
        }
    }

    private static String signed(long cents) {
        return cents == 0 ? "0.00" : (cents > 0 ? "+" : "") + Db.money(cents);
    }

    private Inspect() {
    }
}
