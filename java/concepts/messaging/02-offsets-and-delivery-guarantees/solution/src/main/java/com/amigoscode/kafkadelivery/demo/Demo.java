package com.amigoscode.kafkadelivery.demo;

import com.amigoscode.kafkadelivery.KafkaDeliveryApplication;
import com.amigoscode.kafkadelivery.exactlyonce.CreditForwarder;
import com.amigoscode.kafkadelivery.exactlyonce.TopicReader;
import com.amigoscode.kafkadelivery.lag.ConsumerLag;
import com.amigoscode.kafkadelivery.payment.PaymentPublisher;
import com.amigoscode.kafkadelivery.payment.PaymentReceived;
import com.amigoscode.kafkadelivery.payment.PaymentTopic;
import com.amigoscode.kafkadelivery.wallet.CrashSimulator;
import com.amigoscode.kafkadelivery.wallet.SimulatedCrash;
import com.amigoscode.kafkadelivery.wallet.WalletListener;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.errors.GroupIdNotFoundException;
import org.apache.kafka.common.errors.GroupNotEmptyException;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.KafkaMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;

/**
 * Starts the real wallet service, publishes payments while its consumer is stopped, then runs it
 * and crashes it with CrashSimulator, and prints what happened to every payment. Run it with
 * ./demo (or .\demo on Windows). ./demo --help lists the flags.
 *
 * <p>Every run starts from nothing: it deletes the payments topic and the consumer group, and
 * empties the wallet tables, so offsets start at 0 and the numbers are this run's only.
 */
public final class Demo {

    private enum Scenario {
        CRASH, REBALANCE, KAFKA_TRANSACTIONS;

        String flag() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        static Scenario from(String value) {
            for (Scenario scenario : values()) {
                if (scenario.flag().equals(value)) {
                    return scenario;
                }
            }
            throw new IllegalArgumentException("Unknown scenario: " + value + ". Use one of: " + names());
        }

        static String names() {
            return String.join(" | ", Arrays.stream(values()).map(Scenario::flag).toList());
        }
    }

    private record Options(Scenario scenario, int events, int crashAfter, int crashes, boolean pause) {
    }

    private static final int WALLETS = 10;
    private static final String FORWARDER_GROUP = "credit-forwarder";
    private static final String REBALANCE_POLL_INTERVAL_MS = "5000";

    public static void main(String[] args) throws Exception {
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
            System.out.println();
            printHelp();
            return;
        }
        if (options == null) {
            printHelp();
            return;
        }
        Kafka.quietLogging();
        if (!Kafka.isUp() || !Db.isUp() || !startFromNothing()) {
            return;
        }
        SpringApplication app = new SpringApplication(KafkaDeliveryApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        try (ConfigurableApplicationContext context = app.run(
                "--logging.level.root=WARN",
                "--logging.level.org.apache.kafka=ERROR",
                // The container logs every simulated crash at ERROR with a long stack trace.
                "--logging.level.org.springframework.kafka.listener=OFF",
                "--logging.pattern.console=  log: %-5level %logger{0} - %msg%n",
                "--wallet.auto-startup=false")) {
            Db.reset();   // schema.sql has run now, so processed_events exists if you have added it
            switch (options.scenario()) {
                case CRASH -> runCrash(options, context);
                case REBALANCE -> runRebalance(options, context);
                case KAFKA_TRANSACTIONS -> runKafkaTransactions(options, context);
            }
        }
        // A consumer that was stopped in the middle of a slow batch can leave a thread behind, and
        // ./demo runs inside Maven, which waits for every thread. The demo is done: leave.
        System.exit(0);
    }

    // ------------------------------------------------------------------ crash

    private static void runCrash(Options options, ConfigurableApplicationContext context) throws Exception {
        CrashSimulator crashes = context.getBean(CrashSimulator.class);
        MessageListenerContainer consumer = context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainer(WalletListener.ID);
        String ackMode = context.getEnvironment().getProperty("spring.kafka.listener.ack-mode", "batch (the default)");

        System.out.println();
        System.out.println("Scenario: crash | payments: " + options.events() + " | wallets: " + WALLETS
                + " | topic: " + PaymentTopic.NAME + " (" + partitionCount(PaymentTopic.NAME) + " partitions)"
                + (options.crashes() == 0 ? " | no crash"
                        : " | crash after " + options.crashAfter() + " payments, " + options.crashes() + (options.crashes() == 1 ? " time" : " times")));
        System.out.println("The payments are published while the wallet service is stopped. Then it starts"
                + (options.crashes() == 0 ? " and works through them." : ", crashes, and starts again."));
        System.out.println("Ack mode: " + ackMode);

        List<PaymentReceived> payments = publish(context, options.events());

        if (options.crashes() > 0) {
            crashes.crashAfter(options.crashAfter(), options.crashes());
        }
        for (int run = 1; run <= options.crashes(); run++) {
            int before = crashes.deliveries().size();
            System.out.println();
            System.out.println("RUN " + run + ": the wallet service starts" + (run > 1 ? " again" : ""));
            consumer.start();
            int crashNumber = run;
            boolean crashed = waitFor(() -> crashes.crashes() >= crashNumber && !consumer.isRunning(), 120);
            if (!crashed) {
                System.out.println("  It did not crash: it ran out of payments before handling " + options.crashAfter() + ".");
                consumer.stop();
                break;
            }
            int handled = crashes.deliveries().size() - before;
            CrashSimulator.Delivery last = crashes.deliveries().getLast();
            System.out.println("  It handled " + handled + " payments, then CrashSimulator pulled the plug (after partition "
                    + last.partition() + " offset " + last.offset() + ").");
            printOffsets("  Committed offsets right after the crash", ConsumerLag.of(admin(), WalletListener.GROUP, PaymentTopic.NAME));
            if (options.pause()) {
                pause("The wallet service is down. Run ./inspect in a second terminal now.", 20);
            }
        }

        int before = crashes.deliveries().size();
        System.out.println();
        System.out.println("RUN " + (crashes.crashes() + 1) + ": the wallet service starts" + (crashes.crashes() > 0 ? " again" : "")
                + " and runs to the end");
        long started = System.nanoTime();
        if (!consumer.isRunning()) {
            consumer.start();
        }
        boolean settled = waitUntilSettled(crashes);
        long seconds = TimeUnit.NANOSECONDS.toSeconds(System.nanoTime() - started);
        if (options.pause()) {
            pause("Done. Run ./inspect in a second terminal now.", 30);
        }
        consumer.stop();   // lets the batch in hand finish first
        int handedOver = crashes.deliveries().size();
        System.out.println("  It handled " + (handedOver - before) + " payments"
                + (settled ? "." : " in " + seconds + " seconds, and the committed offsets did not move once."));

        Summary summary = summarise(context, payments, crashes);
        printSummary(summary, crashes);
        System.out.println();
        if (!settled) {
            System.out.println("RESULT: STUCK. " + payments.size() + " events, " + handedOver + " handed to the listener in "
                    + seconds + " s, committed offsets " + summary.committed() + " of " + summary.end() + ". Every batch takes longer than max.poll.interval.ms.");
        } else if (summary.credited() < payments.size()) {
            System.out.println("RESULT: LOST. " + payments.size() + " events, " + summary.credited() + " credited, committed offsets "
                    + summary.committed() + " of " + summary.end() + ".");
        } else if (summary.lines() > payments.size()) {
            System.out.println("RESULT: DUPLICATED. " + payments.size() + " events, " + summary.lines() + " credits, wallets hold "
                    + Db.money(summary.balance() - summary.expected()) + " too much.");
        } else {
            System.out.println("RESULT: OK. " + payments.size() + " events, " + summary.lines() + " credits"
                    + (crashes.crashes() == 0 ? ", no crash." : " after " + crashes.crashes() + (crashes.crashes() == 1 ? " crash." : " crashes.")));
        }
        System.out.println();
    }

    // ------------------------------------------------------------------ rebalance

    private static void runRebalance(Options options, ConfigurableApplicationContext context) throws Exception {
        CrashSimulator crashes = context.getBean(CrashSimulator.class);
        ConcurrentMessageListenerContainer<?, ?> consumer = (ConcurrentMessageListenerContainer<?, ?>)
                context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainer(WalletListener.ID);
        consumer.setConcurrency(2);
        Properties overrides = new Properties();
        overrides.setProperty(ConsumerConfig.MAX_POLL_INTERVAL_MS_CONFIG, REBALANCE_POLL_INTERVAL_MS);
        consumer.getContainerProperties().setKafkaConsumerProperties(overrides);
        int partitions = partitionCount(PaymentTopic.NAME);

        System.out.println();
        System.out.println("Scenario: rebalance | payments: " + options.events() + " | two wallet consumers in group \"" + WalletListener.GROUP
                + "\" | topic: " + PaymentTopic.NAME + " (" + partitions + " partitions) | max.poll.interval.ms=" + REBALANCE_POLL_INTERVAL_MS);
        System.out.println("One consumer freezes after " + options.crashAfter() + " payments, in the middle of a batch, for longer than max.poll.interval.ms.");

        consumer.start();
        waitFor(() -> {
            Set<Integer> all = new TreeSet<>();
            List<Set<Integer>> owned = owned(consumer);
            owned.forEach(all::addAll);
            return owned.size() == 2 && owned.stream().noneMatch(Set::isEmpty) && all.size() == partitions;
        }, 60);
        System.out.println();
        System.out.println("BEFORE: " + describeOwners(consumer));

        crashes.freezeAfter(options.crashAfter());
        List<PaymentReceived> payments = publish(context, options.events());
        if (!crashes.awaitFrozen(60)) {
            System.out.println("Nobody froze: there were fewer than " + options.crashAfter() + " payments.");
            return;
        }
        String frozen = crashes.frozenThread();
        List<CrashSimulator.Delivery> beforeFreeze = crashes.deliveries().stream().filter(d -> d.thread().equals(frozen)).toList();
        System.out.println();
        System.out.println(frozen + " froze after handling " + beforeFreeze.size() + " payments of its batch. It has not committed them.");
        System.out.println("It stops calling poll(). After max.poll.interval.ms its own heartbeat thread tells the broker it is leaving.");
        if (options.pause()) {
            pause("Run ./inspect in a second terminal now, and again in 10 seconds.", 20);
        }

        // The broker hands every partition to the other consumer, which reads from the last
        // committed offsets and commits as it goes: wait until it has caught up (lag 0).
        boolean movedAndDone = waitFor(() -> brokerMembers().size() == 1
                && brokerMembers().values().iterator().next().size() == partitions && lagOfWallet() == 0, 120);
        System.out.println();
        System.out.println("DURING, as the broker sees it: " + describeBrokerMembers());
        System.out.println("DURING, as the consumers see it: " + describeOwners(consumer));
        System.out.println("  " + frozen + " still believes it owns its partitions: it has not called poll() since it froze, so nobody has told it.");
        Set<String> frozenIds = new HashSet<>(beforeFreeze.stream().map(CrashSimulator.Delivery::eventId).toList());
        long redelivered = crashes.deliveries().stream().filter(d -> !d.thread().equals(frozen) && frozenIds.contains(d.eventId()))
                .map(CrashSimulator.Delivery::eventId).distinct().count();
        System.out.println("The other consumer started from the last committed offsets: it received " + redelivered + " of the "
                + beforeFreeze.size() + " payments the frozen consumer had already handled.");
        if (!movedAndDone) {
            System.out.println("(Gave up waiting for the other consumer to take everything over.)");
        }

        crashes.release();
        System.out.println();
        System.out.println(frozen + " wakes up. It does not know it was thrown out: it finishes its batch, then its commit is refused");
        System.out.println("because those partitions are no longer its own. It rejoins the group, and the partitions are shared again.");
        waitUntilSettled(crashes);
        waitFor(() -> owned(consumer).stream().noneMatch(Set::isEmpty) && brokerMembers().size() == 2, 30);
        System.out.println();
        System.out.println("AFTER: " + describeOwners(consumer));
        consumer.stop();

        Summary summary = summarise(context, payments, crashes);
        printSummary(summary, crashes);
        long twice = payments.stream().filter(p -> crashes.deliveriesOf(p.eventId()) >= 2).count();
        System.out.println();
        if (summary.credited() < payments.size()) {
            System.out.println("RESULT: LOST. " + payments.size() + " events, " + summary.credited() + " credited after a rebalance.");
        } else if (summary.lines() > payments.size()) {
            System.out.println("RESULT: DUPLICATED. " + payments.size() + " events, " + summary.lines() + " credits after a rebalance, "
                    + twice + " payments delivered twice.");
        } else {
            System.out.println("RESULT: OK. " + payments.size() + " events, " + summary.lines() + " credits after a rebalance, "
                    + twice + " payments delivered twice and skipped the second time.");
        }
        System.out.println();
    }

    /** Members of group "wallet" and their partitions, from the broker. */
    private static Map<String, Set<Integer>> brokerMembers() {
        Map<String, Set<Integer>> members = new TreeMap<>();
        try {
            admin().describeConsumerGroups(List.of(WalletListener.GROUP)).all().get().get(WalletListener.GROUP).members()
                    .forEach(m -> {
                        Set<Integer> partitions = new TreeSet<>();
                        m.assignment().topicPartitions().forEach(tp -> partitions.add(tp.partition()));
                        members.put(m.clientId(), partitions);
                    });
        } catch (Exception e) {
            // not there yet
        }
        return members;
    }

    private static String describeBrokerMembers() {
        List<String> parts = new ArrayList<>();
        brokerMembers().forEach((client, partitions) -> parts.add(client + " owns partitions " + partitions));
        return parts.size() + (parts.size() == 1 ? " member: " : " members: ") + String.join(", ", parts);
    }

    private static List<Set<Integer>> owned(ConcurrentMessageListenerContainer<?, ?> consumer) {
        List<Set<Integer>> owned = new ArrayList<>();
        for (MessageListenerContainer child : consumer.getContainers()) {
            Set<Integer> partitions = new TreeSet<>();
            if (child.getAssignedPartitions() != null) {
                child.getAssignedPartitions().forEach(tp -> partitions.add(tp.partition()));
            }
            owned.add(partitions);
        }
        return owned;
    }

    private static String describeOwners(ConcurrentMessageListenerContainer<?, ?> consumer) {
        List<String> parts = new ArrayList<>();
        for (MessageListenerContainer child : consumer.getContainers()) {
            Set<Integer> partitions = new TreeSet<>();
            if (child.getAssignedPartitions() != null) {
                child.getAssignedPartitions().forEach(tp -> partitions.add(tp.partition()));
            }
            String name = child instanceof KafkaMessageListenerContainer<?, ?> k ? k.getBeanName() + "-C-1" : child.getListenerId();
            parts.add(name + " owns " + (partitions.isEmpty() ? "nothing" : "partitions " + partitions));
        }
        return String.join(", ", parts);
    }

    // ------------------------------------------------------------------ kafka transactions

    private static void runKafkaTransactions(Options options, ConfigurableApplicationContext context) throws Exception {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        try (Admin admin = Kafka.admin()) {
            admin.createTopics(List.of(new NewTopic(CreditForwarder.OUTPUT_TOPIC, partitionCount(PaymentTopic.NAME), (short) 1))).all().get();
        }
        System.out.println();
        System.out.println("Scenario: kafka-transactions | payments: " + options.events() + " | " + PaymentTopic.NAME + " -> CreditForwarder -> "
                + CreditForwarder.OUTPUT_TOPIC + ", in Kafka transactions");
        System.out.println("CreditForwarder credits each wallet in Postgres and writes a WalletCredited record, then commits the");
        System.out.println("Kafka transaction with the output records and the consumer offsets together.");

        List<PaymentReceived> payments = publish(context, options.events());
        String transactionalId = "credit-forwarder-1";

        System.out.println();
        CreditForwarder first = new CreditForwarder(Kafka.BOOTSTRAP, PaymentTopic.NAME, CreditForwarder.OUTPUT_TOPIC, FORWARDER_GROUP, transactionalId, jdbc);
        int committedBeforeCrash = 0;
        try {
            while (committedBeforeCrash < payments.size()) {
                committedBeforeCrash += first.pollOnce(Duration.ofMillis(500), options.crashAfter());
            }
            System.out.println("1. The forwarder handled everything without crashing (its batches were smaller than " + options.crashAfter() + ").");
        } catch (SimulatedCrash crash) {
            System.out.println("1. The forwarder handled " + options.crashAfter() + " payments of a batch inside a Kafka transaction, then crashed");
            System.out.println("   before committing it. Its records are in the log, its transaction is still open.");
        }
        first.crash();
        if (options.pause()) {
            pause("Run ./inspect in a second terminal now: the transaction is still open.", 20);
        }

        try (CreditForwarder second = new CreditForwarder(Kafka.BOOTSTRAP, PaymentTopic.NAME, CreditForwarder.OUTPUT_TOPIC, FORWARDER_GROUP, transactionalId, jdbc)) {
            System.out.println("2. A new forwarder with the same transactional.id started. initTransactions() aborted the open");
            System.out.println("   transaction and fenced the old instance off.");
            int forwarded = 0;
            long deadline = System.nanoTime() + Duration.ofSeconds(120).toNanos();
            while (forwarded < payments.size() - committedBeforeCrash && System.nanoTime() < deadline) {
                forwarded += second.pollOnce(Duration.ofMillis(500), 0);
            }
            System.out.println("3. It handled " + forwarded + " payments from the last committed offsets, and committed.");
        }

        List<String> committed = TopicReader.values(Kafka.BOOTSTRAP, CreditForwarder.OUTPUT_TOPIC, "read_committed");
        List<String> uncommitted = TopicReader.values(Kafka.BOOTSTRAP, CreditForwarder.OUTPUT_TOPIC, "read_uncommitted");
        Summary summary = summarise(context, payments, null);
        System.out.println();
        System.out.println("KAFKA: " + CreditForwarder.OUTPUT_TOPIC);
        System.out.println("  read with isolation.level=read_committed:    " + committed.size() + " records, "
                + new HashSet<>(committed).size() + " distinct payments");
        System.out.println("  read with isolation.level=read_uncommitted:  " + uncommitted.size() + " records (the default: aborted records included)");
        System.out.println();
        System.out.println("POSTGRES");
        System.out.println("  Statement lines (credits):  " + summary.lines() + " for " + payments.size() + " payments");
        System.out.println("  Wallets hold " + Db.money(summary.balance()) + ", they should hold " + Db.money(summary.expected()) + ".");
        System.out.println("  The database writes of the aborted Kafka transaction were committed by Postgres long before. Nothing undid them.");
        System.out.println();
        String kafka = committed.size() == payments.size() && new HashSet<>(committed).size() == payments.size() ? "KAFKA EXACTLY ONCE" : "KAFKA NOT EXACTLY ONCE";
        String db = summary.lines() > payments.size() ? "DATABASE DUPLICATED" : "DATABASE OK";
        System.out.println("RESULT: " + kafka + ", " + db + ". " + payments.size() + " events: " + committed.size()
                + " WalletCredited for read_committed readers, " + summary.lines() + " credits in Postgres.");
        System.out.println();
    }

    // ------------------------------------------------------------------ shared

    /** Payment i goes to wallet ((i - 1) % 10) + 1 and is 5.00, 10.00, 15.00 or 20.00. */
    private static List<PaymentReceived> publish(ConfigurableApplicationContext context, int events) throws Exception {
        PaymentPublisher publisher = context.getBean(PaymentPublisher.class);
        List<PaymentReceived> payments = new ArrayList<>();
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        for (int i = 1; i <= events; i++) {
            PaymentReceived payment = PaymentReceived.create(String.format("wallet-%02d", (i - 1) % WALLETS + 1), (i % 4 + 1) * 500L);
            payments.add(payment);
            sends.add(publisher.publish(payment));
        }
        Map<Integer, List<Long>> offsets = new TreeMap<>();
        for (CompletableFuture<SendResult<String, String>> send : sends) {
            SendResult<String, String> result = send.get(30, TimeUnit.SECONDS);
            offsets.computeIfAbsent(result.getRecordMetadata().partition(), p -> new ArrayList<>()).add(result.getRecordMetadata().offset());
        }
        System.out.println();
        System.out.println("PUBLISHED (key = wallet id, every event has its own event id)");
        List<String[]> rows = Kafka.table("partition", "payments", "offsets");
        offsets.forEach((p, list) -> rows.add(new String[] {String.valueOf(p), String.valueOf(list.size()),
                list.getFirst() + " to " + list.getLast()}));
        Kafka.printTable(rows);
        System.out.println("  For example " + payments.getFirst().walletId() + " + " + Db.money(payments.getFirst().amountCents())
                + ", event id " + payments.getFirst().eventId());
        return payments;
    }

    private record WalletRow(String wallet, int payments, long expected, long balance, boolean lastRight) {
    }

    private record Summary(int events, long credited, long lines, Long processed, long committed, long end,
                           List<WalletRow> wallets, long expected, long balance) {
    }

    private static Summary summarise(ConfigurableApplicationContext context, List<PaymentReceived> payments, CrashSimulator crashes) throws Exception {
        Map<String, WalletRow> rows = new TreeMap<>();
        Map<String, String> lastPayment = new LinkedHashMap<>();
        payments.forEach(p -> lastPayment.put(p.walletId(), p.eventId()));
        long credited;
        long lines;
        Long processed = null;
        try (Connection db = Db.connect()) {
            credited = Db.count(db, "select count(distinct event_id) from statement_line");
            lines = Db.count(db, "select count(*) from statement_line");
            if (Db.tableExists(db, "processed_events")) {
                processed = Db.count(db, "select count(*) from processed_events");
            }
            Map<String, long[]> expected = new TreeMap<>();
            payments.forEach(p -> {
                long[] e = expected.computeIfAbsent(p.walletId(), w -> new long[2]);
                e[0]++;
                e[1] += p.amountCents();
            });
            for (Map.Entry<String, long[]> entry : expected.entrySet()) {
                long balance = 0;
                String last = null;
                try (PreparedStatement statement = db.prepareStatement("select balance_cents, last_payment_id from wallet where id = ?")) {
                    statement.setString(1, entry.getKey());
                    try (ResultSet rs = statement.executeQuery()) {
                        if (rs.next()) {
                            balance = rs.getLong(1);
                            last = rs.getString(2);
                        }
                    }
                }
                rows.put(entry.getKey(), new WalletRow(entry.getKey(), (int) entry.getValue()[0], entry.getValue()[1], balance,
                        lastPayment.get(entry.getKey()).equals(last)));
            }
        }
        long committed = 0;
        long end = 0;
        for (ConsumerLag.PartitionLag lag : ConsumerLag.of(admin(), WalletListener.GROUP, PaymentTopic.NAME)) {
            committed += lag.committed() == null ? 0 : lag.committed();
            end += lag.end();
        }
        long expectedTotal = rows.values().stream().mapToLong(WalletRow::expected).sum();
        long balanceTotal = rows.values().stream().mapToLong(WalletRow::balance).sum();
        return new Summary(payments.size(), credited, lines, processed, committed, end, List.copyOf(rows.values()), expectedTotal, balanceTotal);
    }

    private static void printSummary(Summary summary, CrashSimulator crashes) {
        System.out.println();
        System.out.println("WHAT HAPPENED TO THE " + summary.events() + " PAYMENTS");
        if (crashes != null) {
            Map<Long, Integer> byCount = new TreeMap<>();
            Set<String> ids = new HashSet<>();
            crashes.deliveries().forEach(d -> ids.add(d.eventId()));
            for (String id : ids) {
                byCount.merge(crashes.deliveriesOf(id), 1, Integer::sum);
            }
            int never = summary.events() - ids.size();
            System.out.println(String.format("  %-35s", "Handed to the listener once:") + byCount.getOrDefault(1L, 0));
            System.out.println(String.format("  %-35s", "Handed to the listener twice:") + byCount.getOrDefault(2L, 0));
            int more = byCount.entrySet().stream().filter(e -> e.getKey() > 2).mapToInt(Map.Entry::getValue).sum();
            if (more > 0) {
                System.out.println(String.format("  %-35s", "Handed to the listener 3 or more:") + more);
            }
            System.out.println(String.format("  %-35s", "Never handed to the listener:") + never);
        }
        System.out.println(String.format("  %-35s", "Statement lines (credits):") + summary.lines() + "  (" + summary.credited() + " different payments)");
        System.out.println(String.format("  %-35s", "Rows in processed_events:") + (summary.processed() == null ? "no such table yet (Task 4)" : summary.processed()));
        System.out.println(String.format("  %-35s", "Committed offsets, all partitions:") + summary.committed() + " of " + summary.end());

        System.out.println();
        System.out.println("WALLETS (expected = every payment credited exactly once)");
        List<String[]> rows = Kafka.table("wallet", "payments", "expected", "balance", "difference", "last payment");
        for (WalletRow row : summary.wallets()) {
            long diff = row.balance() - row.expected();
            rows.add(new String[] {row.wallet(), String.valueOf(row.payments()), Db.money(row.expected()), Db.money(row.balance()),
                    diff == 0 ? "0.00" : (diff > 0 ? "+" : "") + Db.money(diff), row.lastRight() ? "right" : "wrong"});
        }
        long diff = summary.balance() - summary.expected();
        rows.add(new String[] {"total", String.valueOf(summary.events()), Db.money(summary.expected()), Db.money(summary.balance()),
                diff == 0 ? "0.00" : (diff > 0 ? "+" : "") + Db.money(diff), ""});
        Kafka.printTable(rows);
    }

    private static void printOffsets(String title, List<ConsumerLag.PartitionLag> lags) {
        long committed = lags.stream().mapToLong(l -> l.committed() == null ? 0 : l.committed()).sum();
        long end = lags.stream().mapToLong(ConsumerLag.PartitionLag::end).sum();
        System.out.println(title + ": " + committed + " of " + end
                + (committed == end ? "   <- Kafka believes every payment is done" : ""));
        List<String[]> rows = Kafka.table("partition", "committed offset", "end offset");
        for (ConsumerLag.PartitionLag lag : lags) {
            rows.add(new String[] {String.valueOf(lag.partition().partition()),
                    lag.committed() == null ? "none" : String.valueOf(lag.committed()), String.valueOf(lag.end())});
        }
        Kafka.printTable(rows, "    ");
    }

    /**
     * Waits until the group has committed everything (lag 0) and the listener has stopped handling
     * payments. Lost payments never arrive, so there is no count to wait for.
     */
    private static boolean waitUntilSettled(CrashSimulator crashes) throws Exception {
        // Gives up when the committed offsets have not moved for 30 seconds: the consumer is stuck.
        long lastLag = -1;
        long lastChange = System.nanoTime();
        for (long lag = lagOfWallet(); lag != 0; lag = lagOfWallet()) {
            if (lag != lastLag) {
                lastLag = lag;
                lastChange = System.nanoTime();
            } else if (System.nanoTime() - lastChange > TimeUnit.SECONDS.toNanos(30)) {
                return false;
            }
            Thread.sleep(200);
        }
        int last = -1;
        while (crashes.deliveries().size() != last) {
            last = crashes.deliveries().size();
            Thread.sleep(1500);
        }
        return true;
    }

    private static long lagOfWallet() {
        try (Admin admin = Kafka.admin()) {
            return ConsumerLag.total(ConsumerLag.of(admin, WalletListener.GROUP, PaymentTopic.NAME));
        }
    }

    private static Admin sharedAdmin;

    private static synchronized Admin admin() {
        if (sharedAdmin == null) {
            sharedAdmin = Kafka.admin();
        }
        return sharedAdmin;
    }

    /** Deletes the topics and consumer groups of earlier runs and creates the payments topic again. */
    private static boolean startFromNothing() throws Exception {
        try (Admin admin = Kafka.admin()) {
            for (String group : List.of(WalletListener.GROUP, FORWARDER_GROUP)) {
                try {
                    admin.deleteConsumerGroups(List.of(group)).all().get();
                } catch (java.util.concurrent.ExecutionException e) {
                    if (e.getCause() instanceof GroupNotEmptyException) {
                        System.out.println();
                        System.out.println("The consumer group \"" + group + "\" still has members: another ./demo is running.");
                        System.out.println("Wait for it to finish (or stop it with Ctrl+C) and try again.");
                        return false;
                    }
                    if (!(e.getCause() instanceof GroupIdNotFoundException)) {
                        throw e;
                    }
                }
            }
            List<String> topics = List.of(PaymentTopic.NAME, CreditForwarder.OUTPUT_TOPIC);
            Set<String> existing = admin.listTopics().names().get();
            List<String> toDelete = topics.stream().filter(existing::contains).toList();
            if (!toDelete.isEmpty()) {
                admin.deleteTopics(toDelete).all().get();
            }
            for (int attempt = 0; ; attempt++) {
                try {
                    admin.createTopics(List.of(new NewTopic(PaymentTopic.NAME, 3, (short) 1))).all().get();
                    return true;
                } catch (java.util.concurrent.ExecutionException e) {
                    // A topic that was just deleted can take a moment to disappear.
                    if (attempt == 100) {
                        throw e;
                    }
                    Thread.sleep(200);
                }
            }
        }
    }

    private static int partitionCount(String topic) throws Exception {
        return admin().describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
    }

    private static void pause(String message, int seconds) throws InterruptedException {
        System.out.println();
        System.out.println(message + " Continuing in " + seconds + " seconds.");
        Thread.sleep(seconds * 1000L);
    }

    private static boolean waitFor(BooleanSupplier condition, long timeoutSeconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.sleep(100);
        }
        return true;
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.CRASH;
        int events = 100;
        int crashAfter = 30;
        int crashes = 1;
        boolean pause = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--events" -> events = number(value(args, ++i, arg), arg, 1, 10_000);
                case "--crash-after" -> crashAfter = number(value(args, ++i, arg), arg, 1, 10_000);
                case "--crashes" -> crashes = number(value(args, ++i, arg), arg, 0, 10);
                case "--pause" -> pause = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        return new Options(scenario, events, crashAfter, crashes, pause);
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static int number(String value, String option, int min, int max) {
        try {
            int number = Integer.parseInt(value);
            if (number < min || number > max) {
                throw new NumberFormatException();
            }
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be a number from " + min + " to " + max + ", got: " + value);
        }
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [options]        (Windows: .\\demo [options])");
        System.out.println();
        System.out.println("  --scenario <name>    " + Scenario.names() + " (default: crash)");
        System.out.println("                         crash               the wallet service crashes after --crash-after payments and restarts");
        System.out.println("                         rebalance           two consumers; one freezes for longer than max.poll.interval.ms");
        System.out.println("                         kafka-transactions  a Kafka read-process-write transaction crashes half way");
        System.out.println("  --events <n>         how many PaymentReceived events (default: 100), spread over 10 wallets");
        System.out.println("  --crash-after <n>    crash (or freeze) after this many payments (default: 30)");
        System.out.println("  --crashes <n>        crash scenario: crash this many times, every --crash-after payments (default: 1, 0 = never)");
        System.out.println("  --pause              wait 20 to 30 seconds at the interesting moments, so you can run ./inspect");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --crashes 2");
        System.out.println("  ./demo --scenario rebalance --pause");
    }

    private Demo() {
    }
}
