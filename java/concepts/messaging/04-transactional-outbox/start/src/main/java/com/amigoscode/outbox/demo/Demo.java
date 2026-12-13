package com.amigoscode.outbox.demo;

import com.amigoscode.outbox.OutboxApplication;
import com.amigoscode.outbox.billing.BillingListener;
import com.amigoscode.outbox.demo.TopicReader.Seen;
import com.amigoscode.outbox.fault.CrashSwitch;
import com.amigoscode.outbox.fault.KafkaOutage;
import com.amigoscode.outbox.naive.AfterCommitOrderService;
import com.amigoscode.outbox.naive.DualWriteOrderService;
import com.amigoscode.outbox.naive.KafkaTransactionOrderService;
import com.amigoscode.outbox.order.EventType;
import com.amigoscode.outbox.order.Order;
import com.amigoscode.outbox.order.OrderService;
import com.amigoscode.outbox.order.OrderTopic;
import com.amigoscode.outbox.outbox.RelayWorker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.ListGroupsOptions;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.KafkaTemplate;

/**
 * Starts the real application, places orders while Kafka goes down and comes back, and counts what
 * ends up in Postgres and what ends up on the topic. Run it with ./demo (or .\demo on Windows).
 * ./demo --help lists the flags. Every run starts from empty tables and an empty topic.
 */
public final class Demo {

    private enum Scenario {
        LOST, GHOST, AFTER_COMMIT, KAFKA_TX, OUTBOX, RELAY_CRASH, TWO_RELAYS;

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
            return String.join(" | ", java.util.Arrays.stream(values()).map(Scenario::flag).toList());
        }
    }

    private record Options(Scenario scenario, int orders, boolean pause) {
    }

    /** What happened to the callers of placeOrder. */
    private static final class Callers {
        int ok;
        int rejected;
        final List<String> errors = new ArrayList<>();
    }

    private static final String SKU = "PS5";
    private static final int CUSTOMERS = 8;
    private static final long OUTAGE_MILLIS = 5_000;
    private static final long PAUSE_MILLIS = 20_000;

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
        if (!Kafka.isUp() || !Db.isUp() || !emptyTopic()) {
            return;
        }

        List<String> springArgs = new ArrayList<>(List.of(
                "--logging.level.root=WARN",
                "--logging.level.org.apache.kafka=OFF",
                "--logging.level.org.springframework.kafka.support.LoggingProducerListener=OFF",
                "--logging.level.org.springframework.kafka.core.DefaultKafkaProducerFactory=OFF",
                "--logging.level.org.springframework.transaction.support.TransactionSynchronizationUtils=OFF",
                "--logging.level.com.amigoscode.outbox.outbox.RelayWorker=OFF",
                "--outbox.relay.auto-startup=false",
                "--billing.auto-startup=false",
                "--outbox.relay.instances=" + (options.scenario() == Scenario.TWO_RELAYS ? 2 : 1)));
        SpringApplication app = new SpringApplication(OutboxApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        try (ConfigurableApplicationContext context = app.run(springArgs.toArray(String[]::new))) {
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            jdbc.execute("truncate table orders, outbox, invoice, processed_event");
            jdbc.update("delete from stock");
            jdbc.update("insert into stock (sku, available) values (?, ?)", SKU, options.orders());
            switch (options.scenario()) {
                case RELAY_CRASH -> runRelayCrash(options, context);
                case TWO_RELAYS -> runTwoRelays(options, context);
                default -> runOrders(options, context);
            }
            context.getBean(RelayWorker.class).stop();
            context.getBean(KafkaListenerEndpointRegistry.class).stop();
        }
    }

    // ------------------------------------------------------------------ lost, ghost, after-commit, kafka-tx, outbox

    private static void runOrders(Options options, ConfigurableApplicationContext context) throws Exception {
        Scenario scenario = options.scenario();
        Consumer<Order> placeOrder = switch (scenario) {
            case LOST, GHOST -> context.getBean(DualWriteOrderService.class)::placeOrder;
            case AFTER_COMMIT -> context.getBean(AfterCommitOrderService.class)::placeOrder;
            case KAFKA_TX -> context.getBean(KafkaTransactionOrderService.class)::placeOrder;
            default -> context.getBean(OrderService.class)::placeOrder;
        };
        String code = switch (scenario) {
            case LOST, GHOST -> "DualWriteOrderService.placeOrder (save the order, send OrderPlaced, take it out of stock)";
            case AFTER_COMMIT -> "AfterCommitOrderService.placeOrder (OrderPlaced is sent after the commit)";
            case KAFKA_TX -> "KafkaTransactionOrderService.placeOrder (a Kafka transaction joined to the database one)";
            default -> "OrderService.placeOrder (your fix) and the outbox relay";
        };
        boolean outage = scenario != Scenario.GHOST;
        boolean soldOut = scenario != Scenario.LOST;
        int n = options.orders();
        int outageFrom = n * 2 / 5 + 1;
        int outageTo = n * 3 / 5;
        int extra = soldOut ? Math.max(1, n / 25) : 0;

        KafkaTemplate<String, String> kafka = context.getBean(KafkaTemplate.class);
        KafkaOutage kafkaOutage = context.getBean(KafkaOutage.class);
        RelayWorker relay = context.getBean(RelayWorker.class);
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        BillingListener billing = context.getBean(BillingListener.class);
        context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainer(BillingListener.ID).start();
        if (scenario == Scenario.OUTBOX) {
            relay.start();
        }

        System.out.println();
        System.out.println("Scenario: " + scenario.flag() + " | orders: " + n + " | " + code);
        System.out.println();
        Callers callers = new Callers();
        long outageSeconds = 0;
        ExecutorService customers = Executors.newFixedThreadPool(CUSTOMERS);
        try {
            if (!outage) {
                place(customers, placeOrder, 1, n, callers);
                kafka.flush();
                System.out.println("1. Orders " + id(1) + " to " + id(n) + " placed.");
            } else {
                place(customers, placeOrder, 1, outageFrom - 1, callers);
                kafka.flush();
                waitFor(() -> unsent(jdbc) == 0, 60);   // with the outbox: the relay has caught up
                System.out.println("1. Orders " + id(1) + " to " + id(outageFrom - 1) + " placed while Kafka is up.");

                long hold = options.pause() ? PAUSE_MILLIS : OUTAGE_MILLIS;
                long started = System.nanoTime();
                kafkaOutage.start();
                int failuresBefore = relayFailures(relay);
                place(customers, placeOrder, outageFrom, outageTo, callers);
                kafka.flush();
                System.out.println("2. Kafka refuses every record. Orders " + id(outageFrom) + " to " + id(outageTo) + " placed.");
                if (options.pause()) {
                    System.out.println("   Kafka stays down for 20 seconds. Run ./inspect in a second terminal now.");
                }
                waitFor(() -> millisSince(started) >= hold
                        && (scenario != Scenario.OUTBOX || unsent(jdbc) == 0 || relayFailures(relay) > failuresBefore), 60);
                int relayFailed = relayFailures(relay) - failuresBefore;
                // The relay waits while Kafka comes back. A batch that is still retrying at that
                // moment could get some records through and still fail, and its rows would be
                // published again: at least once, which is Task 5. Here we want clean counts.
                boolean relayRunning = relay.isRunning();
                relay.stop();
                kafkaOutage.end();
                if (relayRunning) {
                    relay.start();
                }
                double down = millisSince(started) / 1000.0;
                outageSeconds = Math.round(down);
                System.out.printf(Locale.ROOT, "   Kafka is back after %d seconds.%s%n", outageSeconds,
                        relayFailed > 0 ? " The relay failed to publish " + relayFailed + (relayFailed == 1 ? " time" : " times")
                                + " while it was down." : "");

                place(customers, placeOrder, outageTo + 1, n, callers);
                kafka.flush();
                System.out.println("3. Orders " + id(outageTo + 1) + " to " + id(n) + " placed while Kafka is up.");
            }
            if (soldOut) {
                place(customers, placeOrder, n + 1, n + extra, callers);
                kafka.flush();
                System.out.println((outage ? "4. " : "2. ") + extra + " more customers tried to buy, but the stock had run out: "
                        + callers.rejected + " orders rolled back.");
            }
        } finally {
            customers.shutdown();
        }

        if (scenario == Scenario.OUTBOX) {
            waitFor(() -> unsent(jdbc) == 0, 60);
            kafka.flush();
        }
        List<Seen> records = TopicReader.readAll(Kafka.BOOTSTRAP, OrderTopic.NAME, "read_committed");
        waitFor(() -> billing.handledTotal() >= records.size(), 60);

        Set<String> saved = new HashSet<>(jdbc.queryForList("select id from orders", String.class));
        Set<String> placedOnTopic = new HashSet<>();
        List<String> ghosts = new ArrayList<>();
        for (Seen record : records) {
            if (record.event().type() == EventType.PLACED) {
                placedOnTopic.add(record.event().orderId());
                if (!saved.contains(record.event().orderId())) {
                    ghosts.add(record.event().orderId());
                }
            }
        }
        List<String> lost = saved.stream().filter(id -> !placedOnTopic.contains(id)).sorted().toList();
        long savedAfterError = callers.errors.stream().filter(saved::contains).count();
        int invoices = jdbc.queryForObject("select count(*) from invoice", Integer.class);

        System.out.println();
        System.out.println("POSTGRES AND THE TOPIC (the topic is read with isolation.level=read_committed)");
        line("Orders saved in Postgres:", saved.size(), "");
        long distinctEvents = records.stream().map(Seen::eventId).distinct().count();
        line("OrderPlaced records on the topic:", records.size(),
                distinctEvents == records.size() ? "" : distinctEvents + " distinct event ids: some were published twice (Task 5)");
        line("Orders with no OrderPlaced (lost):", lost.size(), lost.isEmpty() ? "" : "for example " + lost.getFirst());
        line("OrderPlaced with no order (ghost):", ghosts.size(),
                ghosts.isEmpty() ? "" : "for example " + ghosts.stream().sorted().findFirst().orElseThrow());
        line("Invoices billing created:", invoices, "");
        if (savedAfterError > 0) {
            System.out.println();
            System.out.println("  " + savedAfterError + " callers of placeOrder got an error, although their order was saved.");
        }

        System.out.println();
        String outageText = (outage ? ", after a " + outageSeconds + "-second Kafka outage" : "")
                + (soldOut ? (outage ? " and " : ", after ") + callers.rejected + " rolled back orders" : "");
        if (!lost.isEmpty() && !ghosts.isEmpty()) {
            System.out.println("RESULT: LOST AND GHOST. " + saved.size() + " orders saved, " + records.size() + " events published: "
                    + lost.size() + " orders have no event, " + ghosts.size() + " events have no order.");
        } else if (!lost.isEmpty()) {
            System.out.println("RESULT: LOST. " + saved.size() + " orders saved, " + records.size() + " events published: "
                    + lost.size() + " orders will never be invoiced.");
        } else if (!ghosts.isEmpty()) {
            System.out.println("RESULT: GHOST. " + saved.size() + " orders saved, " + records.size() + " events published: billing invoiced "
                    + ghosts.size() + " orders that do not exist.");
        } else {
            System.out.println("RESULT: OK. " + saved.size() + " orders saved, " + records.size() + " events published" + outageText + ".");
        }
        System.out.println();
    }

    // ------------------------------------------------------------------ relay-crash

    private static void runRelayCrash(Options options, ConfigurableApplicationContext context) throws Exception {
        int n = options.orders();
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        System.out.println();
        System.out.println("Scenario: relay-crash | orders: " + n
                + " | OrderService.placeOrder and a relay that crashes once after publishing, before marking the rows as sent");
        System.out.println();
        if (!placeIntoTheOutbox(context, n, false)) {
            return;
        }
        int rows = jdbc.queryForObject("select count(*) from outbox", Integer.class);
        System.out.println("1. " + n + " orders placed. The relay is stopped, so they wait in the outbox: " + unsent(jdbc) + " unsent rows.");
        pauseForInspect(options);

        context.getBean(CrashSwitch.class).arm(CrashSwitch.Point.AFTER_PUBLISH_BEFORE_MARK, 1);
        context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainer(BillingListener.ID).start();
        RelayWorker relay = context.getBean(RelayWorker.class);
        relay.start();
        waitFor(() -> unsent(jdbc) == 0, 60);
        context.getBean(KafkaTemplate.class).flush();
        System.out.println("2. The relay published its first batch and crashed before marking it as sent. It came back and went on.");

        List<Seen> records = TopicReader.readAll(Kafka.BOOTSTRAP, OrderTopic.NAME, "read_committed");
        BillingListener billing = context.getBean(BillingListener.class);
        waitFor(() -> billing.handledTotal() >= records.size(), 60);
        long distinctEventIds = records.stream().map(Seen::eventId).distinct().count();
        int invoices = jdbc.queryForObject("select count(*) from invoice", Integer.class);
        int billedTwice = jdbc.queryForObject("select count(*) from (select order_id from invoice group by order_id having count(*) > 1) t",
                Integer.class);
        int skipped = jdbc.queryForObject("select coalesce(sum(duplicates), 0) from processed_event", Integer.class);

        System.out.println();
        System.out.println("WHAT REACHED BILLING");
        line("Rows in the outbox:", rows, "");
        line("Records on the topic:", records.size(), "");
        line("Distinct event ids on the topic:", distinctEventIds, "");
        line("Invoices billing created:", invoices, "");
        line("Orders with more than one invoice:", billedTwice, "");
        line("Duplicates billing skipped:", skipped, "");
        System.out.println();
        int republished = records.size() - rows;
        if (billedTwice == 0) {
            System.out.println("RESULT: OK. " + n + " orders, " + records.size() + " records on the topic, " + invoices
                    + " invoices: billing skipped the " + skipped + " duplicates.");
        } else {
            System.out.println("RESULT: DUPLICATES. " + n + " orders, " + records.size() + " records on the topic, " + invoices
                    + " invoices: " + billedTwice + " customers were billed twice (" + republished + " rows were published twice).");
        }
        System.out.println();
    }

    // ------------------------------------------------------------------ two-relays

    private static void runTwoRelays(Options options, ConfigurableApplicationContext context) throws Exception {
        int n = options.orders();
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        System.out.println();
        System.out.println("Scenario: two-relays | orders: " + n + " | OrderService.placeOrder and cancelOrder, two relays polling one outbox");
        System.out.println();
        if (!placeIntoTheOutbox(context, n, true)) {
            return;
        }
        int rows = jdbc.queryForObject("select count(*) from outbox", Integer.class);
        System.out.println("1. " + n + " orders placed, every 10th cancelled straight away: " + rows
                + " rows in the outbox. The relays are stopped.");
        pauseForInspect(options);

        context.getBean(KafkaListenerEndpointRegistry.class).getListenerContainer(BillingListener.ID).start();
        RelayWorker relays = context.getBean(RelayWorker.class);
        relays.start();
        System.out.println("2. relay-1 and relay-2 start at the same moment.");
        waitFor(() -> unsent(jdbc) == 0, 60);
        context.getBean(KafkaTemplate.class).flush();

        List<Seen> records = TopicReader.readAll(Kafka.BOOTSTRAP, OrderTopic.NAME, "read_committed");
        BillingListener billing = context.getBean(BillingListener.class);
        waitFor(() -> billing.handledTotal() >= records.size(), 60);

        // Per order: the events in the order they are on the topic (one key, so one partition).
        Map<String, List<EventType>> byOrder = new HashMap<>();
        records.forEach(r -> byOrder.computeIfAbsent(r.event().orderId(), id -> new ArrayList<>()).add(r.event().type()));
        long distinct = records.stream().map(r -> r.value()).distinct().count();
        long outOfOrder = byOrder.values().stream()
                .filter(types -> types.contains(EventType.CANCELLED) && types.indexOf(EventType.CANCELLED) < types.indexOf(EventType.PLACED))
                .count();
        int openButCancelled = jdbc.queryForObject("""
                select count(distinct i.order_id) from invoice i join orders o on o.id = i.order_id
                where o.status = 'CANCELLED' and i.status = 'OPEN'
                """, Integer.class);

        System.out.println();
        System.out.println("WHAT THE RELAYS PUBLISHED");
        List<String[]> perRelay = Kafka.table("relay", "rows published", "polls that failed");
        relays.stats().forEach((name, stats) -> perRelay.add(new String[] {name, String.valueOf(stats.published()),
                String.valueOf(stats.failures())}));
        Kafka.printTable(perRelay);
        System.out.println();
        line("Rows in the outbox:", rows, "");
        line("Records on the topic:", records.size(), "");
        line("Rows published more than once:", records.size() - distinct, "");
        line("Orders with OrderCancelled before OrderPlaced:", outOfOrder, "");
        line("Cancelled orders with an open invoice:", openButCancelled, "");
        System.out.println();
        if (records.size() == distinct && outOfOrder == 0) {
            System.out.println("RESULT: OK. " + rows + " events in the outbox, " + records.size()
                    + " records on the topic: each published once, every order in order.");
        } else if (records.size() == distinct) {
            System.out.println("RESULT: OUT OF ORDER. " + rows + " events in the outbox, " + records.size()
                    + " records on the topic, each published once, but " + outOfOrder + " orders got OrderCancelled before OrderPlaced.");
        } else {
            System.out.println("RESULT: DUPLICATES. " + rows + " events in the outbox, " + records.size() + " records on the topic: "
                    + (records.size() - distinct) + " published twice" + (outOfOrder > 0 ? ", " + outOfOrder + " orders out of order." : "."));
        }
        System.out.println();
    }

    /** Places n orders with OrderService (and cancels every 10th). Returns false if the outbox stays empty. */
    private static boolean placeIntoTheOutbox(ConfigurableApplicationContext context, int n, boolean cancel) throws Exception {
        OrderService orders = context.getBean(OrderService.class);
        Callers callers = new Callers();
        ExecutorService customers = Executors.newFixedThreadPool(CUSTOMERS);
        try {
            place(customers, order -> {
                orders.placeOrder(order);
                if (cancel && order.id().endsWith("0")) {
                    orders.cancelOrder(order.id());
                }
            }, 1, n, callers);
        } finally {
            customers.shutdown();
        }
        context.getBean(KafkaTemplate.class).flush();
        if (unsent(context.getBean(JdbcTemplate.class)) == 0) {
            System.out.println("The outbox is empty: OrderService.placeOrder does not write to it yet. Do Task 3 first.");
            System.out.println();
            System.out.println("RESULT: NOTHING TO RELAY. " + n + " orders placed, 0 rows in the outbox.");
            System.out.println();
            return false;
        }
        return true;
    }

    private static void pauseForInspect(Options options) throws InterruptedException {
        if (options.pause()) {
            System.out.println("   The relay starts in 20 seconds. Run ./inspect in a second terminal now.");
            Thread.sleep(PAUSE_MILLIS);
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Places orders from..to (inclusive), CUSTOMERS at a time, and waits for all of them. */
    private static void place(ExecutorService customers, Consumer<Order> placeOrder, int from, int to, Callers callers) throws Exception {
        List<Future<?>> placed = new ArrayList<>();
        for (int i = from; i <= to; i++) {
            Order order = new Order(id(i), SKU, 1);
            placed.add(customers.submit(() -> {
                try {
                    placeOrder.accept(order);
                    synchronized (callers) {
                        callers.ok++;
                    }
                } catch (DataIntegrityViolationException e) {
                    synchronized (callers) {
                        callers.rejected++;
                    }
                } catch (RuntimeException e) {
                    synchronized (callers) {
                        callers.errors.add(order.id());
                    }
                }
            }));
        }
        for (Future<?> future : placed) {
            future.get(5, TimeUnit.MINUTES);
        }
    }

    private static void line(String label, Object count, String note) {
        System.out.println(String.format(Locale.ROOT, "  %-48s %s", label, count + (note.isEmpty() ? "" : "   " + note)).stripTrailing());
    }

    private static String id(int i) {
        return String.format("order-%04d", i);
    }

    private static int unsent(JdbcTemplate jdbc) {
        return jdbc.queryForObject("select count(*) from outbox where sent_at is null", Integer.class);
    }

    private static int relayFailures(RelayWorker relay) {
        return relay.stats().values().stream().mapToInt(RelayWorker.Stats::failures).sum();
    }

    private static long millisSince(long nanoTime) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - nanoTime);
    }

    private static boolean waitFor(BooleanSupplier condition, long timeoutSeconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                System.out.println("   (gave up waiting after " + timeoutSeconds + " seconds)");
                return false;
            }
            Thread.sleep(50);
        }
        return true;
    }

    /**
     * Every run starts with an empty orders topic: delete it and create it again, and forget the
     * billing group's offsets. Refuses if another ./demo is still running.
     */
    private static boolean emptyTopic() throws Exception {
        try (Admin admin = Kafka.admin()) {
            Set<String> topics = admin.listTopics().names().get();
            boolean billingExists = admin.listGroups(ListGroupsOptions.forConsumerGroups()).all().get().stream()
                    .anyMatch(group -> group.groupId().equals(BillingListener.GROUP));
            if (billingExists) {
                ConsumerGroupDescription billing = admin.describeConsumerGroups(List.of(BillingListener.GROUP)).all().get()
                        .get(BillingListener.GROUP);
                if (!billing.members().isEmpty()) {
                    System.out.println();
                    System.out.println("The consumer group \"" + BillingListener.GROUP + "\" still has members: another ./demo is running.");
                    System.out.println("Wait for it to finish (or stop it with Ctrl+C) and try again.");
                    return false;
                }
                admin.deleteConsumerGroups(List.of(BillingListener.GROUP)).all().get();
            }
            if (topics.contains(OrderTopic.NAME)) {
                admin.deleteTopics(List.of(OrderTopic.NAME)).all().get();
            }
            for (int attempt = 0; ; attempt++) {
                try {
                    admin.createTopics(List.of(new NewTopic(OrderTopic.NAME, 3, (short) 1))).all().get();
                    return true;
                } catch (java.util.concurrent.ExecutionException e) {
                    // A topic that was just deleted can take a moment to disappear.
                    if (attempt == 50) {
                        throw e;
                    }
                    Thread.sleep(200);
                }
            }
        }
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.LOST;
        int orders = 100;
        boolean pause = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--orders" -> orders = number(value(args, ++i, arg), arg, 10, 2_000);
                case "--pause" -> pause = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        return new Options(scenario, orders, pause);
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
        System.out.println("  --scenario <name>   (default: lost)");
        System.out.println("      lost           the dual write, and Kafka refuses records for a while: orders without an event");
        System.out.println("      ghost          the dual write, and some orders roll back after the send: events without an order");
        System.out.println("      after-commit   the event is sent after the commit (AfterCommitOrderService)");
        System.out.println("      kafka-tx       a Kafka transaction joined to the database transaction (KafkaTransactionOrderService)");
        System.out.println("      outbox         OrderService.placeOrder (your fix) and the outbox relay");
        System.out.println("                     after-commit, kafka-tx and outbox get both: a Kafka outage and orders that roll back");
        System.out.println("      relay-crash    the relay crashes after publishing a batch, before marking it as sent");
        System.out.println("      two-relays     two relays poll the same outbox; every 10th order is also cancelled");
        System.out.println("  --orders <n>        how many orders (default: 100). The outage covers the middle fifth of them");
        System.out.println("  --pause             keep Kafka down for 20 seconds instead of 5 (relay-crash and two-relays:");
        System.out.println("                      wait 20 seconds before the relays start), so you can run ./inspect");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario ghost");
        System.out.println("  ./demo --scenario outbox --pause");
    }

    private Demo() {
    }
}
