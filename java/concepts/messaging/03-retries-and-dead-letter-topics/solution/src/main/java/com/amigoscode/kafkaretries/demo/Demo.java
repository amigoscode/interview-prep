package com.amigoscode.kafkaretries.demo;

import com.amigoscode.kafkaretries.KafkaRetriesApplication;
import com.amigoscode.kafkaretries.dlt.DeadLetterReplayer;
import com.amigoscode.kafkaretries.email.EmailListener;
import com.amigoscode.kafkaretries.email.SimulatedEmailGateway;
import com.amigoscode.kafkaretries.fulfilment.FulfilmentListener;
import com.amigoscode.kafkaretries.fulfilment.FulfilmentLog;
import com.amigoscode.kafkaretries.fulfilment.SimulatedWarehouse;
import com.amigoscode.kafkaretries.lag.ConsumerLag;
import com.amigoscode.kafkaretries.order.EventType;
import com.amigoscode.kafkaretries.order.OrderEvent;
import com.amigoscode.kafkaretries.order.OrderEventDeserializer;
import com.amigoscode.kafkaretries.order.OrderEventPublisher;
import com.amigoscode.kafkaretries.order.OrderTopics;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import org.apache.kafka.clients.admin.Admin;
import org.apache.kafka.clients.admin.ConsumerGroupDescription;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.OffsetAndMetadata;
import org.apache.kafka.common.TopicPartition;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.kafka.config.KafkaListenerEndpointRegistry;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.SendResult;

/**
 * Starts the real application with its consumers stopped, publishes a backlog of order events with
 * one bad event among them (order-0001), starts the consumers and prints what happened to the bad
 * event and to the good events behind it. Run it with ./demo (or .\demo on Windows). ./demo --help
 * lists the flags.
 */
public final class Demo {

    private enum Scenario {
        POISON, INVALID, TIMEOUT, EMAILS, REPLAY;

        String flag() {
            return name().toLowerCase(Locale.ROOT);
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

    private record Options(Scenario scenario, int events, int timeouts, int waitSeconds, boolean pause) {
    }

    /** Where one published event landed. */
    private record Placement(String orderId, EventType type, int partition, long offset) {
    }

    private static final String BAD = "order-0001";

    /** Every consumer group the demo starts. Each run moves them to the end of their topics first. */
    private static final List<String> GROUPS = List.of(FulfilmentListener.GROUP, EmailListener.GROUP,
            EmailListener.ID + "-emails-retry", EmailListener.ID + "-emails-dlt");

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
        if (!Kafka.isUp() || !startFromTheEnd()) {
            return;
        }

        SpringApplication app = new SpringApplication(KafkaRetriesApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        try (ConfigurableApplicationContext context = app.run(
                "--logging.level.root=WARN", "--logging.level.org.apache.kafka=OFF", "--logging.level.org.springframework.kafka=OFF",
                "--fulfilment.auto-startup=false", "--emails.auto-startup=false")) {
            if (options.scenario() == Scenario.REPLAY) {
                runReplay(options, context);
            } else {
                runBacklog(options, context);
            }
            if (options.pause()) {
                System.out.println("The consumers keep running for 30 seconds. Run ./inspect in a second terminal now.");
                Thread.sleep(30_000);
            }
        }
    }

    // ------------------------------------------------------------------ poison, invalid, timeout, emails

    private static void runBacklog(Options options, ConfigurableApplicationContext context) throws Exception {
        OrderEventPublisher publisher = context.getBean(OrderEventPublisher.class);
        FulfilmentLog log = context.getBean(FulfilmentLog.class);
        SimulatedWarehouse warehouse = context.getBean(SimulatedWarehouse.class);
        SimulatedEmailGateway emails = context.getBean(SimulatedEmailGateway.class);
        KafkaListenerEndpointRegistry registry = context.getBean(KafkaListenerEndpointRegistry.class);
        Scenario scenario = options.scenario();
        boolean emailScenario = scenario == Scenario.EMAILS;

        Map<TopicPartition, Long> deadLettersBefore;
        try (Admin admin = Kafka.admin()) {
            deadLettersBefore = Kafka.endOffsets(admin, deadLetterTopic(scenario));
        }

        System.out.println();
        System.out.println("Scenario: " + scenario.flag() + " | events: " + options.events()
                + " | topic: " + OrderTopics.ORDERS + " | consumer group: " + (emailScenario ? EmailListener.GROUP : FulfilmentListener.GROUP));
        System.out.println(describe(options));
        System.out.println("Everything is published while the consumers are stopped, as after a deploy. Then they start.");

        // 1. The bad event first, then the good ones, all keyed by order id.
        if (scenario == Scenario.TIMEOUT) {
            warehouse.timeOut(BAD, options.timeouts());
        }
        if (emailScenario) {
            emails.timeOut(BAD, EventType.PLACED, options.timeouts());
        }
        List<CompletableFuture<SendResult<String, Object>>> sends = new ArrayList<>();
        sends.add(switch (scenario) {
            case POISON -> publisher.publishRaw(BAD, ("{\"orderId\":\"" + BAD + "\",\"sku\":\"SKU-7\",\"qty\":2}").getBytes(StandardCharsets.UTF_8));
            case INVALID -> publisher.publish(OrderEvent.placed(BAD, "SKU-7", 0));
            default -> publisher.publish(OrderEvent.placed(BAD, "SKU-7", 2));
        });
        if (emailScenario) {
            sends.add(publisher.publish(OrderEvent.cancelled(BAD)));
        }
        int goodOrders = options.events() - sends.size();
        for (int i = 2; i <= goodOrders + 1; i++) {
            sends.add(publisher.publish(OrderEvent.placed(String.format("order-%04d", i), "SKU-" + (i % 20 + 1), i % 3 + 1)));
        }
        List<Placement> placements = new ArrayList<>();
        for (CompletableFuture<SendResult<String, Object>> send : sends) {
            SendResult<String, Object> result = send.get(30, TimeUnit.SECONDS);
            Object value = result.getProducerRecord().value();
            EventType type = value instanceof OrderEvent event ? event.type() : EventType.PLACED;
            placements.add(new Placement(result.getProducerRecord().key(), type,
                    result.getRecordMetadata().partition(), result.getRecordMetadata().offset()));
        }
        Placement bad = placements.getFirst();
        Set<String> ids = new HashSet<>(placements.stream().map(Placement::orderId).toList());
        long behind = placements.stream().filter(p -> p.partition() == bad.partition() && p.offset() > bad.offset()).count();
        System.out.println();
        System.out.println("  " + BAD + " went to partition " + bad.partition() + " at offset " + bad.offset()
                + ". " + behind + " more events are behind it on that partition.");

        if (options.pause()) {
            System.out.println();
            System.out.println("Nobody has read these events yet. Run ./inspect in a second terminal now. The consumers start in 20 seconds.");
            Thread.sleep(20_000);
        }

        // 2. Start the consumers and wait until the group has caught up, or give up.
        long failuresBefore = OrderEventDeserializer.failures();
        String group = emailScenario ? EmailListener.GROUP : FulfilmentListener.GROUP;
        for (MessageListenerContainer container : registry.getAllListenerContainers()) {
            if (emailScenario == container.getListenerId().startsWith(EmailListener.ID)) {
                container.start();
            }
        }
        boolean caughtUp = waitFor(() -> lag(group) == 0, options.waitSeconds());
        if (emailScenario && caughtUp) {
            // With retry topics the group is done with orders before the retried email is.
            waitFor(() -> emails.sentFor(Set.of(BAD)).size() == 2
                    || !deadLetters(scenario, deadLettersBefore).isEmpty(), options.waitSeconds());
        }

        // 3. What happened.
        printPartitions(placements, group);
        List<ConsumerRecord<String, byte[]>> dead = deadLetters(scenario, deadLettersBefore);
        if (emailScenario) {
            printEmails(emails, placements, bad, dead, options.timeouts());
        } else {
            long attempts = scenario == Scenario.POISON ? OrderEventDeserializer.failures() - failuresBefore : log.attemptsFor(BAD);
            printFulfilment(scenario, log, ids, placements, bad, behind, attempts, dead, caughtUp, options);
        }
    }

    private static String describe(Options options) {
        return switch (options.scenario()) {
            case POISON -> "The bad event: " + BAD + " arrives as JSON from a producer that changed its format. OrderEventDeserializer cannot read it.";
            case INVALID -> "The bad event: " + BAD + " has quantity 0. OrderValidator throws InvalidOrderException, on every try.";
            case TIMEOUT -> "The bad event: for " + BAD + " the warehouse times out " + options.timeouts() + " time(s), then answers again.";
            case EMAILS -> BAD + " is PLACED, then CANCELLED right after. The first " + options.timeouts()
                    + " try/tries to send its PLACED email time out.";
            case REPLAY -> "";
        };
    }

    private static void printPartitions(List<Placement> placements, String group) {
        System.out.println();
        System.out.println("PARTITIONS OF " + OrderTopics.ORDERS + " (consumer group \"" + group + "\", this run only)");
        List<String[]> rows = Kafka.table("partition", "events published", "committed offset", "end offset", "lag");
        try (Admin admin = Kafka.admin()) {
            for (ConsumerLag.PartitionLag lag : ConsumerLag.of(admin, group, OrderTopics.ORDERS)) {
                int partition = lag.partition().partition();
                long published = placements.stream().filter(p -> p.partition() == partition).count();
                rows.add(new String[] {String.valueOf(partition), String.valueOf(published),
                        lag.committed() == null ? "-" : String.valueOf(lag.committed()), String.valueOf(lag.end()), String.valueOf(lag.lag())});
            }
        }
        Kafka.printTable(rows);
    }

    private static void printFulfilment(Scenario scenario, FulfilmentLog log, Set<String> ids, List<Placement> placements,
                                        Placement bad, long behind, long attempts, List<ConsumerRecord<String, byte[]>> dead,
                                        boolean caughtUp, Options options) {
        List<FulfilmentLog.Done> done = log.doneFor(ids);
        int good = (int) done.stream().filter(d -> !d.orderId().equals(BAD)).count();
        int goodTotal = placements.size() - 1;
        FulfilmentLog.Done badDone = done.stream().filter(d -> d.orderId().equals(BAD)).findFirst().orElse(null);
        long behindDone = done.stream().filter(d -> d.partition() == bad.partition() && d.offset() > bad.offset()).count();
        String what = scenario == Scenario.POISON ? "tries to read it" : "attempts";

        System.out.println();
        System.out.println("WHAT THE FULFILMENT SERVICE DID");
        line("Good events fulfilled", good + " of " + goodTotal);
        line("Good events behind " + BAD + " fulfilled", behindDone + " of " + behind + " (partition " + bad.partition() + ")");
        line(BAD + ", " + what, Kafka.number(attempts)
                + (scenario == Scenario.POISON ? " (in poll(), before any listener is called)" : ""));
        if (badDone != null && scenario == Scenario.TIMEOUT) {
            int index = done.indexOf(badDone);
            long overtook = done.subList(0, index).stream()
                    .filter(d -> d.partition() == bad.partition() && d.offset() > bad.offset()).count();
            line(BAD + " went through on attempt", String.valueOf(badDone.attempt()));
            line("Events behind it fulfilled before that", overtook + " (a blocking retry holds the partition)");
        }
        if (!dead.isEmpty()) {
            ConsumerRecord<String, byte[]> d = dead.getFirst();
            line(BAD + " in " + d.topic(), "partition " + d.partition() + " offset " + d.offset()
                    + ", value " + Kafka.text(d.value(), 50));
        } else if (badDone == null) {
            line(BAD + " in " + OrderTopics.DEAD_LETTERS, "no");
        }
        System.out.println();

        long lagOnBad;
        try (Admin admin = Kafka.admin()) {
            lagOnBad = ConsumerLag.of(admin, FulfilmentListener.GROUP, OrderTopics.ORDERS).get(bad.partition()).lag();
        }
        String attemptWord = attempts == 1 ? " attempt" : " attempts";
        if (!caughtUp && lagOnBad > 0 && badDone == null && dead.isEmpty() && scenario != Scenario.POISON) {
            System.out.println("RESULT: STILL RETRYING. " + BAD + " after " + attempts + attemptWord + " in " + options.waitSeconds()
                    + " s; " + (lagOnBad - 1) + " events wait behind it on partition " + bad.partition() + ". Try --wait 60.");
        } else if (!caughtUp && lagOnBad > 0 && badDone == null && dead.isEmpty()) {
            System.out.println("RESULT: STUCK. 1 poison event, " + (lagOnBad - 1) + " good events waiting behind it on partition "
                    + bad.partition() + " (lag " + lagOnBad + "), " + Kafka.number(attempts) + " " + what + " in " + options.waitSeconds() + " s.");
        } else if (badDone != null) {
            System.out.println("RESULT: OK. " + (good + 1) + " processed, " + BAD + " went through on attempt " + badDone.attempt() + ".");
        } else if (!dead.isEmpty()) {
            System.out.println("RESULT: OK. " + good + " processed, 1 in " + dead.getFirst().topic() + " after " + attempts + attemptWord + ".");
        } else {
            System.out.println("RESULT: LOST. " + good + " processed, 1 event skipped after " + Kafka.number(attempts) + attemptWord
                    + ": it is not in " + OrderTopics.DEAD_LETTERS + ", only in the log.");
        }
        System.out.println();
    }

    private static void printEmails(SimulatedEmailGateway emails, List<Placement> placements, Placement bad,
                                    List<ConsumerRecord<String, byte[]>> dead, int timeouts) {
        Set<String> ids = new HashSet<>(placements.stream().map(Placement::orderId).toList());
        List<SimulatedEmailGateway.Sent> sent = emails.sentFor(ids);
        Map<String, Placement> placedOf = new LinkedHashMap<>();
        placements.stream().filter(p -> p.type() == EventType.PLACED).forEach(p -> placedOf.put(p.orderId(), p));
        long behind = placements.stream().filter(p -> p.partition() == bad.partition() && p.offset() > bad.offset()).count();
        int badIndex = sent.indexOf(new SimulatedEmailGateway.Sent(BAD, EventType.PLACED));
        List<SimulatedEmailGateway.Sent> before = badIndex < 0 ? sent : sent.subList(0, badIndex);
        long overtook = before.stream().filter(s -> {
            Placement p = s.type() == EventType.CANCELLED ? placements.get(1) : placedOf.get(s.orderId());
            return p != null && p.partition() == bad.partition() && p.offset() > bad.offset();
        }).count();
        List<EventType> badEmails = sent.stream().filter(s -> s.orderId().equals(BAD)).map(SimulatedEmailGateway.Sent::type).toList();

        System.out.println();
        System.out.println("WHAT THE EMAIL SERVICE DID");
        line("Emails sent", sent.size() + " of " + placements.size());
        line("Tries to send " + BAD + "'s PLACED email", String.valueOf(emails.attempts(BAD, EventType.PLACED)));
        line("Emails behind it on partition " + bad.partition() + " sent before it", overtook + " of " + behind);
        line("Emails " + BAD + "'s customer got, in order", badEmails.toString());
        if (!dead.isEmpty()) {
            line(BAD + "'s PLACED email in", dead.getFirst().topic() + ", " + dead.size() + (dead.size() == 1 ? " copy" : " copies"));
        }
        System.out.println();
        if (!dead.isEmpty()) {
            if (dead.size() > 1) {
                System.out.println("RESULT: DEAD LETTER LOOP. " + BAD + "'s PLACED email is in " + dead.getFirst().topic() + " " + dead.size()
                        + " times: the DLT handler fails and every failure publishes it to the dead letter topic again.");
            } else {
                System.out.println("RESULT: DEAD LETTER. " + BAD + "'s PLACED email failed " + emails.attempts(BAD, EventType.PLACED)
                        + " times and is in " + dead.getFirst().topic() + "; the " + behind + " emails behind it went out.");
            }
        } else if (badIndex < 0) {
            System.out.println("RESULT: LOST. " + BAD + "'s PLACED email failed " + emails.attempts(BAD, EventType.PLACED)
                    + " times and was skipped; it is in no dead letter topic.");
        } else if (overtook > 0) {
            System.out.println("RESULT: REORDERED. " + BAD + "'s PLACED email went through " + EmailListener.RETRY_TOPIC + "; " + overtook
                    + " emails behind it went out first, " + BAD + "'s CANCELLED among them.");
        } else {
            System.out.println("RESULT: IN ORDER, BLOCKING. " + BAD + "'s PLACED email was retried in place, " + emails.attempts(BAD, EventType.PLACED)
                    + " attempts; the " + behind + " emails behind it on partition " + bad.partition() + " waited for it.");
        }
        System.out.println();
    }

    // ------------------------------------------------------------------ replay

    private static void runReplay(Options options, ConfigurableApplicationContext context) throws Exception {
        DeadLetterReplayer replayer = context.getBean(DeadLetterReplayer.class);
        FulfilmentLog log = context.getBean(FulfilmentLog.class);
        KafkaListenerEndpointRegistry registry = context.getBean(KafkaListenerEndpointRegistry.class);
        String dlt = OrderTopics.DEAD_LETTERS;

        System.out.println();
        System.out.println("Scenario: replay | from: " + dlt + " | to: " + OrderTopics.ORDERS + " | replayer group: " + DeadLetterReplayer.GROUP);
        Map<TopicPartition, Long> dltEnds;
        long waitingBefore;
        try (Admin admin = Kafka.admin()) {
            dltEnds = Kafka.endOffsets(admin, dlt);
            if (dltEnds.isEmpty()) {
                System.out.println();
                System.out.println("RESULT: NOTHING TO REPLAY. " + dlt + " does not exist yet: nothing creates it before Task 3.");
                System.out.println();
                return;
            }
            waitingBefore = ConsumerLag.total(ConsumerLag.of(admin, DeadLetterReplayer.GROUP, dlt));
        }
        System.out.println("Dead letters in " + dlt + ": " + dltEnds.values().stream().mapToLong(Long::longValue).sum()
                + ", not replayed yet (lag of " + DeadLetterReplayer.GROUP + "): " + waitingBefore);
        if (waitingBefore == 0) {
            System.out.println();
            System.out.println("RESULT: NOTHING TO REPLAY. Every dead letter has been replayed already. Try ./demo --scenario timeout --timeouts 5 first.");
            System.out.println();
            return;
        }

        Map<TopicPartition, Long> ordersBefore;
        try (Admin admin = Kafka.admin()) {
            ordersBefore = Kafka.endOffsets(admin, OrderTopics.ORDERS);
        }
        int replayed = replayer.replay(dlt, OrderTopics.ORDERS);
        List<ConsumerRecord<String, byte[]>> sentBack = Kafka.read(OrderTopics.ORDERS, ordersBefore);
        Set<String> keys = new HashSet<>();
        sentBack.forEach(r -> keys.add(r.key()));

        registry.getListenerContainer(FulfilmentListener.ID).start();
        waitFor(() -> lag(FulfilmentListener.GROUP) == 0, options.waitSeconds());
        List<ConsumerRecord<String, byte[]>> deadAgain = Kafka.read(dlt, dltEnds);
        int fulfilled = log.doneFor(keys).size();

        System.out.println();
        System.out.println("REPLAYED");
        List<String[]> rows = Kafka.table("from", "to", "key", "value", "now");
        for (ConsumerRecord<String, byte[]> record : sentBack) {
            var from = record.headers().lastHeader(DeadLetterReplayer.REPLAYED_FROM);
            boolean ok = log.doneFor(Set.of(record.key())).stream().anyMatch(d -> d.offset() == record.offset());
            rows.add(new String[] {from == null ? "?" : new String(from.value(), StandardCharsets.UTF_8),
                    record.topic() + "-" + record.partition() + "@" + record.offset(), record.key(), Kafka.text(record.value(), 40),
                    ok ? "fulfilled" : "failed again"});
        }
        Kafka.printTable(rows);

        long waitingAfter;
        try (Admin admin = Kafka.admin()) {
            waitingAfter = ConsumerLag.total(ConsumerLag.of(admin, DeadLetterReplayer.GROUP, dlt));
        }
        System.out.println();
        System.out.println("  Replayed: " + replayed + ", fulfilled: " + fulfilled + ", back in " + dlt + ": " + deadAgain.size());
        System.out.println("  Dead letters waiting to be replayed now (lag of " + DeadLetterReplayer.GROUP + "): " + waitingAfter
                + (deadAgain.isEmpty() ? "" : " (the " + deadAgain.size() + " that failed again count as new ones)"));
        System.out.println();
        if (waitingAfter <= deadAgain.size() && fulfilled == 0 && deadAgain.size() == replayed) {
            System.out.println("RESULT: NOTHING FIXED. " + replayed + " replayed, all " + replayed + " failed again and went back to " + dlt
                    + ". Fix the cause before you replay.");
        } else if (waitingAfter > deadAgain.size()) {
            System.out.println("RESULT: NOT IDEMPOTENT. " + replayed + " replayed, and the next replay sends them all again: "
                    + DeadLetterReplayer.GROUP + " remembers nothing (" + waitingAfter + " still waiting).");
        } else {
            System.out.println("RESULT: OK. " + replayed + " replayed, " + fulfilled + " fulfilled, " + deadAgain.size()
                    + " failed again and went back to " + dlt + ".");
        }
        System.out.println();
    }

    // ------------------------------------------------------------------ helpers

    private static void line(String label, String value) {
        System.out.printf("  %-48s %s%n", label + ":", value);
    }

    private static String deadLetterTopic(Scenario scenario) {
        return scenario == Scenario.EMAILS ? EmailListener.DEAD_LETTERS : OrderTopics.DEAD_LETTERS;
    }

    /** The dead letters of order-0001 written during this run. */
    private static List<ConsumerRecord<String, byte[]>> deadLetters(Scenario scenario, Map<TopicPartition, Long> before) {
        String topic = deadLetterTopic(scenario);
        try (Admin admin = Kafka.admin()) {
            if (Kafka.endOffsets(admin, topic).isEmpty()) {
                return List.of();
            }
        } catch (Exception e) {
            return List.of();
        }
        return Kafka.read(topic, before).stream().filter(r -> BAD.equals(r.key())).toList();
    }

    private static long lag(String group) {
        try (Admin admin = Kafka.admin()) {
            return ConsumerLag.total(ConsumerLag.of(admin, group, OrderTopics.ORDERS));
        } catch (Exception e) {
            return -1;
        }
    }

    /**
     * Every run starts from a clean state: the demo's consumer groups skip whatever an earlier run
     * left on their topics (a poison event, for example), so they only see the events of this run.
     */
    private static boolean startFromTheEnd() throws Exception {
        try (Admin admin = Kafka.admin()) {
            for (String group : GROUPS) {
                ConsumerGroupDescription description;
                try {
                    description = admin.describeConsumerGroups(List.of(group)).all().get().get(group);
                } catch (java.util.concurrent.ExecutionException e) {
                    if (e.getCause() instanceof org.apache.kafka.common.errors.GroupIdNotFoundException) {
                        description = null; // the group has never existed: nothing to skip
                    } else {
                        throw e;
                    }
                }
                if (description != null && !description.members().isEmpty()) {
                    System.out.println();
                    System.out.println("The consumer group \"" + group + "\" still has members: another ./demo is running.");
                    System.out.println("Wait for it to finish (or stop it with Ctrl+C) and try again.");
                    return false;
                }
                Set<String> topics = new HashSet<>();
                admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get().keySet().forEach(tp -> topics.add(tp.topic()));
                if (group.equals(FulfilmentListener.GROUP) || group.equals(EmailListener.GROUP)) {
                    topics.add(OrderTopics.ORDERS);
                }
                Map<TopicPartition, OffsetAndMetadata> ends = new LinkedHashMap<>();
                for (String topic : topics) {
                    Kafka.endOffsets(admin, topic).forEach((tp, offset) -> ends.put(tp, new OffsetAndMetadata(offset)));
                }
                if (!ends.isEmpty()) {
                    admin.alterConsumerGroupOffsets(group, ends).all().get();
                }
            }
            return true;
        }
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
        Scenario scenario = Scenario.POISON;
        int events = 500;
        int timeouts = 2;
        Integer waitSeconds = null;
        boolean pause = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--events" -> events = number(value(args, ++i, arg), arg, 3, 10_000);
                case "--timeouts" -> timeouts = number(value(args, ++i, arg), arg, 0, 20);
                case "--wait" -> waitSeconds = number(value(args, ++i, arg), arg, 1, 600);
                case "--pause" -> pause = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        // A record nobody can read never gets anywhere: 10 seconds show it. Retries take longer.
        int wait = waitSeconds != null ? waitSeconds : scenario == Scenario.POISON ? 10 : 30;
        return new Options(scenario, events, timeouts, wait, pause);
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
        System.out.println("  --scenario <name>    " + Scenario.names() + " (default: poison)");
        System.out.println("                         poison   order-0001 is JSON the deserializer cannot read");
        System.out.println("                         invalid  order-0001 has quantity 0 and fails validation on every try");
        System.out.println("                         timeout  the warehouse times out --timeouts times for order-0001, then answers");
        System.out.println("                         emails   order-0001 is PLACED then CANCELLED; its PLACED email times out --timeouts times");
        System.out.println("                         replay   send the dead letters in orders-dlt back to orders");
        System.out.println("  --events <n>         how many events to publish, the bad one included (default: 500)");
        System.out.println("  --timeouts <n>       how many times the warehouse or the mail provider times out (default: 2)");
        System.out.println("  --wait <seconds>     how long to wait for the consumers to catch up before giving up");
        System.out.println("                       (default: 10 for poison, 30 for the others)");
        System.out.println("  --pause              wait 20 seconds before the consumers start and 30 seconds after,");
        System.out.println("                       so you can run ./inspect in a second terminal");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario invalid");
        System.out.println("  ./demo --scenario timeout --timeouts 5");
        System.out.println("  ./demo --scenario replay");
    }

    private Demo() {
    }
}
