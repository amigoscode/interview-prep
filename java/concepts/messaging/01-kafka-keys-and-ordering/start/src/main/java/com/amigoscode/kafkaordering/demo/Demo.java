package com.amigoscode.kafkaordering.demo;

import com.amigoscode.kafkaordering.KafkaOrderingApplication;
import com.amigoscode.kafkaordering.lag.ConsumerLag;
import com.amigoscode.kafkaordering.notification.FakeEmailGateway;
import com.amigoscode.kafkaordering.notification.NotificationListener;
import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.order.OrderEventPublisher;
import com.amigoscode.kafkaordering.order.OrderTopic;
import com.amigoscode.kafkaordering.shipping.OrderTracker;
import com.amigoscode.kafkaordering.shipping.ShippingListener;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.admin.NewPartitions;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.admin.OffsetSpec;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.clients.producer.KafkaProducer;
import org.apache.kafka.clients.producer.Producer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.core.ProducerFactory;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;

/**
 * Starts the real application, publishes the events of many orders while the consumers are
 * stopped, then starts the consumers and prints what they saw. Run it with ./demo (or .\demo on
 * Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private enum Scenario {
        NO_KEY, KEY, EMAILS, RESIZE;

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

    private record Options(Scenario scenario, int orders, Integer concurrency, boolean pause) {
    }

    /** One order and the events the order service publishes for it, in this order. */
    private record PlannedOrder(String id, List<EventType> events) {
    }

    /** Where one published event landed. */
    private record Placement(String orderId, EventType type, int partition, long offset) {
    }

    private static final String RESIZE_TOPIC = "orders-resize";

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
        if (!Kafka.isUp()) {
            return;
        }
        if (options.scenario() != Scenario.RESIZE && !startFromTheEnd()) {
            return;
        }

        List<String> springArgs = new ArrayList<>(List.of(
                "--logging.level.root=WARN",
                "--logging.level.org.apache.kafka=ERROR",
                "--shipping.auto-startup=false",
                "--notifications.auto-startup=false"));
        if (options.concurrency() != null) {
            springArgs.add("--shipping.concurrency=" + options.concurrency());
        }
        SpringApplication app = new SpringApplication(KafkaOrderingApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        try (ConfigurableApplicationContext context = app.run(springArgs.toArray(String[]::new))) {
            if (options.scenario() == Scenario.RESIZE) {
                runResize(options, context);
            } else {
                runOrders(options, context);
            }
        }
    }

    // ------------------------------------------------------------------ no-key, key and emails

    private static void runOrders(Options options, ConfigurableApplicationContext context) throws Exception {
        OrderEventPublisher publisher = context.getBean(OrderEventPublisher.class);
        OrderTracker tracker = context.getBean(OrderTracker.class);
        FakeEmailGateway emails = context.getBean(FakeEmailGateway.class);
        KafkaListenerEndpointRegistry registry = context.getBean(KafkaListenerEndpointRegistry.class);
        int partitions = partitionCount(OrderTopic.NAME);
        String concurrency = context.getEnvironment().getProperty("shipping.concurrency");

        List<PlannedOrder> plan = plan(options.orders());
        List<String> ids = plan.stream().map(PlannedOrder::id).toList();
        int totalEvents = plan.stream().mapToInt(order -> order.events().size()).sum();
        boolean keyed = options.scenario() != Scenario.NO_KEY;

        System.out.println();
        System.out.println("Scenario: " + options.scenario().flag()
                + " | orders: " + options.orders()
                + " | events: " + totalEvents
                + " | topic: " + OrderTopic.NAME + " (" + partitions + " partitions)"
                + " | shipping consumers: " + concurrency);
        System.out.println("Published with " + (keyed ? "OrderEventPublisher.publish(...)" : "OrderEventPublisher.publishWithoutKey(...)")
                + " while the consumers are stopped, as after a deploy or a crash.");
        System.out.println("Then the consumers start and work through the backlog.");

        // 1. Publish everything while nobody consumes.
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        for (PlannedOrder order : plan) {
            for (EventType type : order.events()) {
                OrderEvent event = new OrderEvent(order.id(), type);
                sends.add(keyed ? publisher.publish(event) : publisher.publishWithoutKey(event));
            }
        }
        List<Placement> placements = new ArrayList<>();
        boolean anyKey = false;
        for (CompletableFuture<SendResult<String, String>> send : sends) {
            SendResult<String, String> result = send.get(30, TimeUnit.SECONDS);
            OrderEvent event = OrderEvent.parse(result.getProducerRecord().value());
            anyKey |= result.getProducerRecord().key() != null;
            placements.add(new Placement(event.orderId(), event.type(),
                    result.getRecordMetadata().partition(), result.getRecordMetadata().offset()));
        }
        printPlacements(placements, partitions, anyKey);

        if (options.pause()) {
            System.out.println();
            System.out.println("Nobody has read these events yet, so they are lag. Run ./inspect in a second terminal now.");
            System.out.println("The consumers start in 20 seconds.");
            Thread.sleep(20_000);
        }

        // 2. Start the consumers and wait until they have handled every event.
        registry.getListenerContainer(ShippingListener.ID).start();
        registry.getListenerContainer(NotificationListener.ID).start();
        // Emails are the slow part: up to 5 ms each, one consumer for all partitions.
        long timeoutSeconds = 60 + totalEvents / 200;
        boolean done = waitFor(() -> tracker.receivedCount(ids) >= totalEvents
                && ids.stream().mapToInt(id -> emails.sentFor(id).size()).sum() >= totalEvents, timeoutSeconds);
        if (!done) {
            System.out.println();
            System.out.println("Gave up waiting after " + timeoutSeconds + " seconds: shipping handled " + tracker.receivedCount(ids)
                    + " and notifications " + ids.stream().mapToInt(id -> emails.sentFor(id).size()).sum()
                    + " of " + totalEvents + " events. Is another ./demo still running?");
        }

        printConsumers(registry, tracker.orders(ids));
        if (options.scenario() == Scenario.EMAILS) {
            printEmails(plan, emails);
        } else {
            printShipping(plan, tracker);
        }

        if (options.pause()) {
            System.out.println("The consumers keep running for 30 seconds. Run ./inspect in a second terminal to see");
            System.out.println("the members of each consumer group and the partitions assigned to them.");
            Thread.sleep(30_000);
        }
    }

    /**
     * Every 5th order is cancelled. The rest are paid and shipped. Order ids are zero-padded so they
     * sort nicely in ./inspect.
     */
    private static List<PlannedOrder> plan(int orders) {
        List<PlannedOrder> plan = new ArrayList<>();
        for (int i = 1; i <= orders; i++) {
            List<EventType> events = i % 5 == 0
                    ? List.of(EventType.CREATED, EventType.CANCELLED)
                    : List.of(EventType.CREATED, EventType.PAID, EventType.SHIPPED);
            plan.add(new PlannedOrder(String.format("order-%04d", i), events));
        }
        return plan;
    }

    private static void printPlacements(List<Placement> placements, int partitions, boolean keyed) {
        System.out.println();
        System.out.println("WHERE THE EVENTS WENT" + (keyed ? " (key = order id)" : " (no key)"));
        List<String[]> rows = Kafka.table("partition", "events", "offsets");
        for (int p = 0; p < partitions; p++) {
            int partition = p;
            List<Long> offsets = placements.stream().filter(e -> e.partition() == partition).map(Placement::offset).toList();
            rows.add(new String[] {String.valueOf(p), String.valueOf(offsets.size()),
                    offsets.isEmpty() ? "" : offsets.getFirst() + " to " + offsets.getLast()});
        }
        Kafka.printTable(rows);

        Map<String, List<Placement>> byOrder = new LinkedHashMap<>();
        placements.forEach(e -> byOrder.computeIfAbsent(e.orderId(), id -> new ArrayList<>()).add(e));
        long onOne = byOrder.values().stream().filter(events -> events.stream().map(Placement::partition).distinct().count() == 1).count();
        System.out.println();
        System.out.println("  Orders with all their events on one partition:  " + onOne + " of " + byOrder.size());
        System.out.println("  Orders with events on two or more partitions:   " + (byOrder.size() - onOne) + " of " + byOrder.size());
        byOrder.values().stream().findFirst().ifPresent(events -> {
            StringBuilder line = new StringBuilder("  For example " + events.getFirst().orderId() + ":");
            events.forEach(e -> line.append("  ").append(e.type()).append(" -> partition ").append(e.partition())
                    .append(" offset ").append(e.offset()));
            System.out.println(line);
        });
    }

    private static void printConsumers(KafkaListenerEndpointRegistry registry, List<OrderTracker.OrderView> views) {
        Map<String, Integer> handledByThread = new TreeMap<>();
        views.forEach(view -> view.received().forEach(r -> handledByThread.merge(r.thread(), 1, Integer::sum)));

        System.out.println();
        System.out.println("SHIPPING CONSUMERS (consumer group \"" + ShippingListener.GROUP + "\")");
        List<String[]> rows = Kafka.table("consumer", "thread", "partitions", "events handled");
        MessageListenerContainer container = registry.getListenerContainer(ShippingListener.ID);
        if (container instanceof ConcurrentMessageListenerContainer<?, ?> concurrent) {
            for (MessageListenerContainer child : concurrent.getContainers()) {
                String name = child.getListenerId() == null ? "" : childName(child);
                Set<Integer> assigned = new TreeSet<>();
                if (child.getAssignedPartitions() != null) {
                    child.getAssignedPartitions().forEach(tp -> assigned.add(tp.partition()));
                }
                int handled = handledByThread.entrySet().stream()
                        .filter(e -> e.getKey().startsWith(name + "-C-")).mapToInt(Map.Entry::getValue).sum();
                rows.add(new String[] {name, name + "-C-1",
                        assigned.isEmpty() ? "none (idle)" : assigned.toString(), String.valueOf(handled)});
            }
        }
        Kafka.printTable(rows);
    }

    private static String childName(MessageListenerContainer child) {
        // A child container of the "shipping" container is a bean called shipping-0, shipping-1, ...
        return child instanceof org.springframework.kafka.listener.KafkaMessageListenerContainer<?, ?> k
                ? k.getBeanName() : child.getListenerId();
    }

    private static void printShipping(List<PlannedOrder> plan, OrderTracker tracker) {
        int outOfOrder = 0;
        int wrongStatus = 0;
        String wrongExample = null;
        String outOfOrderExample = null;
        Map<String, Integer> byLabel = new TreeMap<>();
        for (PlannedOrder order : plan) {
            OrderTracker.OrderView view = tracker.order(order.id()).orElse(null);
            if (view == null) {
                continue;
            }
            if (!view.inOrder()) {
                outOfOrder++;
                byLabel.merge(view.firstViolation().label(), 1, Integer::sum);
                if (outOfOrderExample == null) {
                    outOfOrderExample = order.id() + " was published " + order.events() + ", shipping received " + view.types();
                }
            }
            EventType last = order.events().getLast();
            if (!view.status().name().equals(last.name())) {
                wrongStatus++;
                if (wrongExample == null) {
                    wrongExample = order.id() + " ends as " + view.status() + ", but its last event was " + last;
                }
            }
        }

        System.out.println();
        System.out.println("WHAT THE SHIPPING SERVICE SAW");
        System.out.println("  Orders whose events arrived in order:     " + (plan.size() - outOfOrder) + " of " + plan.size());
        System.out.println("  Orders whose events arrived out of order: " + outOfOrder + " of " + plan.size());
        byLabel.forEach((label, count) -> System.out.printf("    %-26s %d%n", label + ":", count));
        if (outOfOrderExample != null) {
            System.out.println("  For example " + outOfOrderExample);
        }
        System.out.println("  Orders left in the wrong status:          " + wrongStatus
                + (wrongExample == null ? "" : " (for example " + wrongExample + ")"));
        System.out.println();
        if (outOfOrder == 0) {
            System.out.println("RESULT: OK. " + plan.size() + " of " + plan.size() + " orders arrived in order.");
        } else {
            int shippedBeforePaid = byLabel.getOrDefault("SHIPPED before PAID", 0);
            System.out.println("RESULT: OUT OF ORDER. " + outOfOrder + " of " + plan.size()
                    + " orders saw their events out of order, " + shippedBeforePaid + " of them SHIPPED before PAID.");
        }
        System.out.println();
    }

    private static void printEmails(List<PlannedOrder> plan, FakeEmailGateway emails) {
        int wrong = 0;
        int shippedBeforePaid = 0;
        String example = null;
        for (PlannedOrder order : plan) {
            List<EventType> sent = emails.sentFor(order.id());
            if (!sent.equals(order.events())) {
                wrong++;
                if (sent.contains(EventType.PAID) && sent.indexOf(EventType.SHIPPED) >= 0
                        && sent.indexOf(EventType.SHIPPED) < sent.indexOf(EventType.PAID)) {
                    shippedBeforePaid++;
                }
                if (example == null) {
                    example = order.id() + " should get " + order.events() + ", got " + sent;
                }
            }
        }
        System.out.println();
        System.out.println("WHAT THE CUSTOMERS GOT (consumer group \"" + NotificationListener.GROUP + "\")");
        System.out.println("  Customers who got their emails in order:     " + (plan.size() - wrong) + " of " + plan.size());
        System.out.println("  Customers who got their emails out of order: " + wrong + " of " + plan.size());
        if (example != null) {
            System.out.println("  For example " + example);
        }
        System.out.println();
        if (wrong == 0) {
            System.out.println("RESULT: OK. " + plan.size() + " of " + plan.size() + " customers got their emails in order.");
        } else {
            System.out.println("RESULT: OUT OF ORDER. " + wrong + " of " + plan.size()
                    + " customers got their emails in the wrong order, " + shippedBeforePaid + " of them SHIPPED before PAID.");
        }
        System.out.println();
    }

    // ------------------------------------------------------------------ resize

    private static void runResize(Options options, ConfigurableApplicationContext context) throws Exception {
        Map<String, Object> config = new LinkedHashMap<>(context.getBean(ProducerFactory.class).getConfigurationProperties());
        recreate(RESIZE_TOPIC, 3);
        List<PlannedOrder> plan = new ArrayList<>();
        for (int i = 1; i <= options.orders(); i++) {
            plan.add(new PlannedOrder(String.format("order-%04d", i), List.of(EventType.CREATED, EventType.PAID, EventType.SHIPPED)));
        }

        System.out.println();
        System.out.println("Scenario: resize | orders: " + plan.size() + " | topic: " + RESIZE_TOPIC + " (3 partitions, then 6)");
        System.out.println("Every event is sent with the order id as key.");

        Map<String, Integer> paidOn = new LinkedHashMap<>();
        Map<String, Integer> shippedOn = new LinkedHashMap<>();
        try (Producer<String, String> producer = new KafkaProducer<>(config)) {
            for (PlannedOrder order : plan) {
                send(producer, order.id(), EventType.CREATED);
                paidOn.put(order.id(), send(producer, order.id(), EventType.PAID).partition());
            }
        }
        System.out.println();
        System.out.println("1. CREATED and PAID sent for " + plan.size() + " orders.");

        try (Admin admin = Kafka.admin()) {
            admin.createPartitions(Map.of(RESIZE_TOPIC, NewPartitions.increaseTo(6))).all().get();
        }
        System.out.println("2. Partitions added: " + RESIZE_TOPIC + " now has " + partitionCount(RESIZE_TOPIC) + ".");

        // A producer that starts now (or a running one, after its next metadata refresh) sees 6 partitions.
        try (Producer<String, String> producer = new KafkaProducer<>(config)) {
            for (PlannedOrder order : plan) {
                shippedOn.put(order.id(), send(producer, order.id(), EventType.SHIPPED).partition());
            }
        }
        List<PlannedOrder> moved = plan.stream().filter(o -> !paidOn.get(o.id()).equals(shippedOn.get(o.id()))).toList();
        System.out.println("3. SHIPPED sent by a producer that knows about the new partitions.");

        System.out.println();
        System.out.println("WHERE SHIPPED WENT, COMPARED WITH PAID");
        Map<String, Integer> moves = new TreeMap<>();
        for (PlannedOrder order : plan) {
            moves.merge("partition " + paidOn.get(order.id()) + " -> " + shippedOn.get(order.id()), 1, Integer::sum);
        }
        List<String[]> rows = Kafka.table("PAID on -> SHIPPED on", "orders");
        moves.forEach((move, count) -> rows.add(new String[] {move, String.valueOf(count)}));
        Kafka.printTable(rows);
        if (!moved.isEmpty()) {
            PlannedOrder example = moved.getFirst();
            System.out.println();
            System.out.println("  For example " + example.id() + ": CREATED and PAID are on partition " + paidOn.get(example.id())
                    + ", SHIPPED is on partition " + shippedOn.get(example.id()) + ".");
            System.out.println("  Two partitions means two consumers, and nothing orders one against the other.");
        }
        System.out.println();
        System.out.println("  A producer that was already running keeps the old partition count until it refreshes its");
        System.out.println("  metadata (metadata.max.age.ms = " + new ProducerConfig(config).getLong(ProducerConfig.METADATA_MAX_AGE_CONFIG)
                + "). Then its keys move too, in the middle of live traffic.");
        System.out.println();
        System.out.println("RESULT: SPLIT. " + moved.size() + " of " + plan.size()
                + " orders have events on two partitions after going from 3 to 6 partitions.");
        System.out.println();
    }

    private static RecordMetadata send(Producer<String, String> producer, String orderId, EventType type) throws Exception {
        return producer.send(new ProducerRecord<>(RESIZE_TOPIC, orderId, new OrderEvent(orderId, type).toValue())).get(30, TimeUnit.SECONDS);
    }

    private static void recreate(String topic, int partitions) throws Exception {
        try (Admin admin = Kafka.admin()) {
            if (admin.listTopics().names().get().contains(topic)) {
                admin.deleteTopics(List.of(topic)).all().get();
            }
            for (int attempt = 0; ; attempt++) {
                try {
                    admin.createTopics(List.of(new NewTopic(topic, partitions, (short) 1))).all().get();
                    return;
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

    // ------------------------------------------------------------------ helpers

    /**
     * Every run starts from a clean state: the shipping and notification groups skip whatever an
     * earlier run left on the topic, so they only see the events of this run.
     */
    private static boolean startFromTheEnd() throws Exception {
        try (Admin admin = Kafka.admin()) {
            if (!admin.listTopics().names().get().contains(OrderTopic.NAME)) {
                return true;
            }
            Map<TopicPartition, OffsetSpec> latest = new LinkedHashMap<>();
            for (int p = 0; p < partitionCount(OrderTopic.NAME); p++) {
                latest.put(new TopicPartition(OrderTopic.NAME, p), OffsetSpec.latest());
            }
            Map<TopicPartition, OffsetAndMetadata> ends = new LinkedHashMap<>();
            admin.listOffsets(latest).all().get().forEach((tp, info) -> ends.put(tp, new OffsetAndMetadata(info.offset())));
            for (String group : List.of(ShippingListener.GROUP, NotificationListener.GROUP)) {
                ConsumerGroupDescription description = admin.describeConsumerGroups(List.of(group)).all().get().get(group);
                if (description != null && !description.members().isEmpty()) {
                    System.out.println();
                    System.out.println("The consumer group \"" + group + "\" still has members: another ./demo is running.");
                    System.out.println("Wait for it to finish (or stop it with Ctrl+C) and try again.");
                    return false;
                }
                admin.alterConsumerGroupOffsets(group, ends).all().get();
            }
            return true;
        }
    }

    private static int partitionCount(String topic) throws Exception {
        try (Admin admin = Kafka.admin()) {
            return admin.describeTopics(List.of(topic)).allTopicNames().get().get(topic).partitions().size();
        }
    }

    private static boolean waitFor(BooleanSupplier condition, long timeoutSeconds) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                return false;
            }
            Thread.sleep(50);
        }
        return true;
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.NO_KEY;
        int orders = 100;
        Integer concurrency = null;
        boolean pause = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--orders" -> orders = number(value(args, ++i, arg), arg, 1, 10_000);
                case "--concurrency" -> concurrency = number(value(args, ++i, arg), arg, 1, 20);
                case "--pause" -> pause = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        return new Options(scenario, orders, concurrency, pause);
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
        System.out.println("  --scenario <name>    " + Scenario.names() + " (default: no-key)");
        System.out.println("                         no-key  events published without a key (OrderEventPublisher.publishWithoutKey)");
        System.out.println("                         key     events published with OrderEventPublisher.publish (your fix goes there)");
        System.out.println("                         emails  same as key, and shows the order in which customers got their emails");
        System.out.println("                         resize  keyed events, and partitions are added half way through");
        System.out.println("  --orders <n>         how many orders (default: 100). Every 5th order is cancelled, the rest are shipped");
        System.out.println("  --concurrency <n>    how many consumers the shipping service runs (default: shipping.concurrency)");
        System.out.println("  --pause              wait 20 seconds before the consumers start and 30 seconds after they finish,");
        System.out.println("                       so you can run ./inspect in a second terminal");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario key");
        System.out.println("  ./demo --scenario key --concurrency 5 --pause");
    }

    private Demo() {
    }
}
