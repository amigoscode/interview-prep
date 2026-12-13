package com.amigoscode.sqsdlq.demo;

import com.amigoscode.sqsdlq.SqsDlqApplication;
import com.amigoscode.sqsdlq.account.AccountEvent;
import com.amigoscode.sqsdlq.account.EventJson;
import com.amigoscode.sqsdlq.account.QuickFraudCheck;
import com.amigoscode.sqsdlq.sqs.DeadLetterAlarm;
import com.amigoscode.sqsdlq.sqs.DeadLetters;
import com.amigoscode.sqsdlq.sqs.EventPublisher;
import com.amigoscode.sqsdlq.sqs.EventQueue;
import com.amigoscode.sqsdlq.sqs.QueueStats;
import com.amigoscode.sqsdlq.sqs.QueueType;
import com.amigoscode.sqsdlq.sqs.Queues;
import com.amigoscode.sqsdlq.worker.EventWorker;
import com.amigoscode.sqsdlq.worker.WorkerFactory;
import com.amigoscode.sqsdlq.worker.WorkerGroup;
import com.amigoscode.sqsdlq.worker.WorkerSettings;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the application, sends account events to new queues, runs several workers against them and
 * prints what happened. Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private enum Scenario { POISON, REDRIVE, ORDERING }

    private record Options(Scenario scenario, QueueType queueType, int events, int workers, int seconds,
                           int visibilityTimeout, boolean verbose) {
    }

    /** In the poison scenario: the event whose body is cut off, and the deposit paid in at a branch. */
    private static final int MALFORMED = 2;
    private static final int BRANCH_DEPOSIT = 9;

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
        if (!Services.areUp()) {
            return;
        }

        SpringApplication app = new SpringApplication(SqsDlqApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        app.setWebApplicationType(WebApplicationType.NONE);
        // The poison scenario prints a table every second instead of one line per failure.
        boolean workerLines = options.verbose() || options.scenario() != Scenario.POISON;
        String[] springArgs = {
                "--logging.level.root=WARN",
                "--logging.level.com.amigoscode.sqsdlq.worker=" + (workerLines ? "INFO" : "WARN"),
                "--logging.pattern.console=  %d{HH:mm:ss.SSS}  %msg%n"};
        try (ConfigurableApplicationContext context = app.run(springArgs)) {
            new Run(options, context).execute();
        }
    }

    /** One run of the demo. */
    private static final class Run {

        private final Options options;
        private final Queues queues;
        private final EventPublisher publisher;
        private final DeadLetters deadLetters;
        private final DeadLetterAlarm alarm;
        private final WorkerFactory workerFactory;
        private final QuickFraudCheck fraudCheck;
        private final JdbcTemplate jdbc;
        private final long startedAt = System.nanoTime();
        private EventQueue queue;

        Run(Options options, ConfigurableApplicationContext context) {
            this.options = options;
            this.queues = context.getBean(Queues.class);
            this.publisher = context.getBean(EventPublisher.class);
            this.deadLetters = context.getBean(DeadLetters.class);
            this.alarm = context.getBean(DeadLetterAlarm.class);
            this.workerFactory = context.getBean(WorkerFactory.class);
            this.fraudCheck = context.getBean(QuickFraudCheck.class);
            this.jdbc = context.getBean(JdbcTemplate.class);
        }

        void execute() throws InterruptedException {
            try {
                queue = queues.newDemoQueue(options.queueType(), options.visibilityTimeout());
            } catch (UnsupportedOperationException e) {
                System.out.println();
                System.out.println(e.getMessage());
                System.out.println();
                return;
            }
            System.out.println();
            System.out.println("Scenario: " + lower(options.scenario()) + " | queue: " + lower(options.queueType())
                    + (options.scenario() == Scenario.REDRIVE ? "" : " | events: " + options.events())
                    + " | workers: " + options.workers()
                    + " | visibility timeout: " + options.visibilityTimeout() + " s");
            switch (options.scenario()) {
                case POISON -> poison();
                case REDRIVE -> redrive();
                case ORDERING -> ordering();
            }
            System.out.println();
        }

        // ---------------------------------------------------------------- poison

        private void poison() throws InterruptedException {
            String malformed = eventId(MALFORMED);
            String branch = eventId(BRANCH_DEPOSIT);
            System.out.println("Two of the " + options.events() + " events always fail: " + malformed
                    + " was cut off half way (not valid JSON), " + branch + " is a deposit paid in at a branch (no reference).");
            System.out.println(redrivePolicyLine());
            long sendEvery = Math.max(20, 4000 / options.events());
            List<EventWorker> workers = workers();
            System.out.println("A producer sends one event every " + sendEvery + " ms, 5 accounts, 100 each. Every second:");
            System.out.println();
            System.out.printf(Locale.ROOT, "  %6s  %5s  %8s  %18s  %18s  %13s  %11s%n",
                    "time", "sent", "applied", malformed + " receives", branch + " receives", "in the queue", "in the DLQ");

            Map<String, Long> sentAt = new LinkedHashMap<>();
            Thread producer = Thread.ofPlatform().daemon().start(() -> {
                for (int n = 1; n <= options.events(); n++) {
                    String id = eventId(n);
                    String accountId = account((n - 1) % 5 + 1);
                    if (n == MALFORMED) {
                        publisher.publishRaw(queue, "{\"eventId\":\"" + id + "\",\"accountId\":\"" + accountId
                                + "\",\"type\":\"DEPOSIT\",\"amou", accountId, id);
                    } else if (n == BRANCH_DEPOSIT) {
                        publisher.publish(queue, AccountEvent.branchDeposit(id, accountId, 100));
                    } else {
                        publisher.publish(queue, AccountEvent.deposit(id, accountId, 100));
                    }
                    synchronized (sentAt) {
                        sentAt.put(id, millis());
                    }
                    sleep(sendEvery);
                }
            });

            long deadline = System.nanoTime() + options.seconds() * 1_000_000_000L;
            long nextLine = 1000;
            QueueStats source;
            QueueStats dlq;
            Map<String, Integer> failing;
            int applied;
            int quietChecks = 0;
            try (WorkerGroup ignored = WorkerGroup.start(workers)) {
                while (System.nanoTime() < deadline) {
                    Thread.sleep(50);
                    if (millis() >= nextLine) {
                        QueueStats now = queues.stats(queue.url());
                        int sent;
                        synchronized (sentAt) {
                            sent = sentAt.size();
                        }
                        System.out.printf(Locale.ROOT, "  %4d s  %5d  %8d  %18d  %18d  %13d  %11d%n",
                                nextLine / 1000, sent, applied(), attempts(malformed), attempts(branch),
                                now.visible() + now.notVisible(), queues.stats(queue.deadLetterUrl()).total());
                        nextLine += 1000;
                    }
                    boolean quiet = !producer.isAlive() && queues.stats(queue.url()).isEmpty() && running() == 0;
                    quietChecks = quiet ? quietChecks + 1 : 0;
                    if (quietChecks >= 10) {
                        break;
                    }
                }
                // Read the numbers before the workers stop: a worker that is still polling would add to them.
                source = queues.stats(queue.url());
                dlq = queues.stats(queue.deadLetterUrl());
                failing = failedEvents();
                applied = applied();
            }

            System.out.println();
            System.out.println("Events sent:              " + options.events());
            System.out.println("Applied:                  " + applied);
            System.out.println("Failed attempts:          " + failing.values().stream().mapToInt(Integer::intValue).sum()
                    + (failing.isEmpty() ? "" : " " + describe(failing) + ". Each one a receive, a transaction and a log line, for nothing."));
            System.out.println("Source queue now:         " + source.visible() + " waiting, " + source.notVisible() + " in flight");
            System.out.println("Dead-letter queue now:    " + dlq.total());
            System.out.println("Balances:                 " + balances());
            if (queue.fifo()) {
                printWaitBehindPoison(sentAt);
            }
            System.out.println();

            List<String> stillThere = failingStillInTheQueue(failing, source);
            if (!stillThere.isEmpty()) {
                List<Integer> counts = stillThere.stream().map(failing::get).toList();
                String times = counts.stream().distinct().count() == 1
                        ? counts.getFirst() + " times" + (counts.size() > 1 ? " each" : "")
                        : String.join(" and ", counts.stream().map(String::valueOf).toList()) + " times";
                System.out.println("RESULT: POISON. " + stillThere.size() + (stillThere.size() == 1 ? " message" : " messages")
                        + " received " + times + ", still in the queue. " + applied + " of " + options.events()
                        + " events applied.");
            } else {
                Set<Integer> receives = new LinkedHashSet<>(failing.values());
                String after = dlq.total() == 0 ? "" : " after " + String.join(" or ", receives.stream().map(String::valueOf).toList())
                        + " receives";
                System.out.println("RESULT: OK. " + applied + " processed, " + dlq.total() + " in the DLQ" + after + ".");
            }
        }

        /** The failing events that are still in the source queue, judged by what the queue still holds. */
        private List<String> failingStillInTheQueue(Map<String, Integer> failing, QueueStats source) {
            if (source.isEmpty()) {
                return List.of();
            }
            List<String> inDeadLetterQueue = deadLetterLabels();
            return failing.keySet().stream().filter(label -> !inDeadLetterQueue.contains(label)).toList();
        }

        private void printWaitBehindPoison(Map<String, Long> sentAt) {
            String poisonAccount = account((MALFORMED - 1) % 5 + 1);
            String next = eventId(MALFORMED + 5);
            Long sent;
            synchronized (sentAt) {
                sent = sentAt.get(next);
            }
            List<Long> firstTry = jdbc.queryForList("""
                    select round(extract(epoch from (min(started_at) - (select min(started_at) from event_attempt))) * 1000)::bigint
                      from event_attempt where label = ? having count(*) > 0
                    """, Long.class, next);
            if (sent != null && !firstTry.isEmpty()) {
                System.out.println("FIFO:                     " + poisonAccount + "'s next event, " + next + ", was sent at +"
                        + sent + " ms and first tried at +" + firstTry.getFirst() + " ms, after " + eventId(MALFORMED)
                        + " had left the group.");
            }
        }

        // ---------------------------------------------------------------- redrive

        private void redrive() throws InterruptedException {
            AccountEvent first = AccountEvent.branchDeposit("EVT-0101", "ACC-11", 250);
            AccountEvent second = AccountEvent.branchDeposit("EVT-0102", "ACC-12", 75);
            System.out.println(redrivePolicyLine());
            System.out.println();
            System.out.println("Last night, before the fix, two deposits paid in at a branch (no reference) failed and went");
            System.out.println("to the dead-letter queue. The demo puts them there directly:");
            System.out.println("  " + first.eventId() + "  " + first.accountId() + "  " + first.amount());
            System.out.println("  " + second.eventId() + "  " + second.accountId() + "  " + second.amount());
            publisher.publish(queue.deadLetterQueue(), first);
            publisher.publish(queue.deadLetterQueue(), second);
            System.out.println("This morning a colleague copied " + first.eventId() + " back into the main queue by hand, from the console.");
            publisher.publish(queue, first);

            DeadLetterAlarm.State before = alarm.check(queue);
            System.out.println();
            System.out.println("Dead-letter queue: " + queues.stats(queue.deadLetterUrl()).total() + " messages. Alarm: " + before.level());
            System.out.println("Workers start.");
            try (WorkerGroup ignored = WorkerGroup.start(workers())) {
                waitFor(() -> attemptsFinished(first.eventId()) >= 1, 10);
                int sentBack = deadLetters.redrive(queue);
                log("redrive started (DeadLetters.redrive): " + sentBack + " messages sent back");
                Thread.sleep(500);
                waitUntilQuiet();
            }

            QueueStats dlq = queues.stats(queue.deadLetterUrl());
            DeadLetterAlarm.State after = alarm.check(queue);
            System.out.println();
            System.out.println("After the redrive:");
            System.out.println("  event     account  amount  applied  balance");
            int notApplied = 0;
            List<String> twice = new ArrayList<>();
            for (AccountEvent event : List.of(first, second)) {
                int applied = applied(event.eventId());
                notApplied += applied == 0 ? 1 : 0;
                if (applied > 1) {
                    twice.add(event.eventId() + " applied " + applied + " times: " + event.accountId() + " has "
                            + balance(event.accountId()) + ", expected " + event.amount());
                }
                System.out.printf(Locale.ROOT, "  %-8s  %-7s  %6d  %7s  %7d%n", event.eventId(), event.accountId(), event.amount(),
                        applied + (applied == 1 ? " time" : " times"), balance(event.accountId()));
            }
            int skipped = jdbc.queryForObject("select count(*) from event_attempt where outcome = 'SKIPPED_DUPLICATE'", Integer.class);
            System.out.println("Skipped as duplicates:    " + skipped);
            System.out.println("Failed attempts:          " + jdbc.queryForObject(
                    "select count(*) from event_attempt where outcome = 'FAILED'", Integer.class));
            System.out.println("Dead-letter queue now:    " + dlq.visible() + " visible, " + dlq.notVisible() + " in flight. Alarm: " + after.level());
            System.out.println();

            boolean ok = true;
            if (notApplied > 0) {
                ok = false;
                System.out.println("RESULT: STILL FAILING. " + (2 - notApplied) + " of 2 redriven events applied. Fix the bug before you redrive.");
            }
            for (String line : twice) {
                ok = false;
                System.out.println("RESULT: DUPLICATE. " + line + ".");
            }
            if (dlq.total() > 0) {
                ok = false;
                System.out.println("RESULT: DLQ NOT EMPTY. " + dlq.total() + " messages still in the dead-letter queue after the redrive.");
            }
            if (before.level() == DeadLetterAlarm.Level.OK && before.messages() > 0) {
                ok = false;
                System.out.println("RESULT: MISSED ALARM. " + before.messages() + " messages sat in the dead-letter queue and the alarm said OK.");
            }
            if (ok) {
                System.out.println("RESULT: OK. 2 events redriven and applied once each (" + skipped
                        + " duplicate skipped). DLQ empty, alarm back to " + after.level() + ".");
            }
        }

        // ---------------------------------------------------------------- ordering

        private void ordering() throws InterruptedException {
            int accounts = options.events() / 2;
            Set<String> timeOut = new LinkedHashSet<>();
            List<String> timeOutAccounts = new ArrayList<>();
            for (int a = 1; a <= accounts; a += 3) {
                timeOut.add(eventId(2 * a - 1));
                timeOutAccounts.add(account(a));
            }
            fraudCheck.timeOutOnFirstAttempt(timeOut);
            System.out.println("Every account gets a deposit of 100, then a withdrawal of 60, sent in that order. Every balance should end at 40.");
            System.out.println("The fraud check times out on the first attempt of " + timeOut.size() + " deposits ("
                    + String.join(", ", timeOutAccounts) + "). They are retried after the visibility timeout.");
            System.out.println();
            for (int a = 1; a <= accounts; a++) {
                publisher.publish(queue, AccountEvent.deposit(eventId(2 * a - 1), account(a), 100));
                publisher.publish(queue, AccountEvent.withdraw(eventId(2 * a), account(a), 60));
            }
            try (WorkerGroup ignored = WorkerGroup.start(workers())) {
                waitUntilQuiet();
            }

            List<Map<String, Object>> wrong = jdbc.queryForList("""
                    select a.id as account,
                           (select string_agg(e.type || ' ' || e.amount || ' ' || e.outcome, ', ' order by e.id)
                              from ledger_entry e where e.account_id = a.id) as history,
                           a.balance
                      from account a
                     where (select min(id) from ledger_entry where account_id = a.id and type = 'WITHDRAW')
                         < (select min(id) from ledger_entry where account_id = a.id and type = 'DEPOSIT')
                     order by a.id
                    """);
            int declined = jdbc.queryForObject("select count(*) from ledger_entry where outcome = 'DECLINED'", Integer.class);
            int at40 = jdbc.queryForObject("select count(*) from account where balance = 40", Integer.class);
            System.out.println();
            if (wrong.isEmpty()) {
                System.out.println("Every account saw its deposit before its withdrawal.");
            } else {
                System.out.println("Accounts that saw the withdrawal before the deposit (ledger_entry, in the order handled):");
                System.out.println("  account  handled in this order                       balance");
                for (Map<String, Object> row : wrong) {
                    System.out.printf(Locale.ROOT, "  %-7s  %-42s  %7s%n", row.get("account"), row.get("history"), row.get("balance"));
                }
            }
            int retried = jdbc.queryForObject("select count(*) from event_attempt where outcome = 'FAILED'", Integer.class);
            System.out.println();
            System.out.println("Accounts:                 " + accounts);
            System.out.println("Deposits retried:         " + retried);
            System.out.println("Withdrawals declined:     " + declined);
            System.out.println("Balances at 40:           " + at40 + " of " + accounts);
            System.out.println();
            if (!wrong.isEmpty()) {
                System.out.println("RESULT: OUT OF ORDER. " + wrong.size() + " of " + accounts + " accounts saw withdraw before deposit. "
                        + declined + " withdrawals declined; those balances are 100, not 40.");
            } else if (at40 == accounts) {
                System.out.println("RESULT: OK. " + accounts + " accounts, every withdraw after its deposit, every balance 40. "
                        + retried + " deposits were retried, and their withdrawals waited for them.");
            } else {
                System.out.println("RESULT: WRONG BALANCES. " + (accounts - at40) + " of " + accounts + " balances are not 40.");
            }
        }

        // ---------------------------------------------------------------- helpers

        private List<EventWorker> workers() {
            WorkerSettings settings = WorkerSettings.forQueue(queue);
            List<EventWorker> workers = new ArrayList<>();
            for (int i = 1; i <= options.workers(); i++) {
                workers.add(workerFactory.create("worker-" + i, queue, settings));
            }
            System.out.println("Each worker asks for up to " + settings.maxMessages() + " message(s) per receive (WorkerSettings).");
            if (options.scenario() != Scenario.POISON) {
                System.out.println();
            }
            return workers;
        }

        private String redrivePolicyLine() {
            String policy = queues.attributes(queue.url()).get("RedrivePolicy");
            if (policy == null) {
                return "Redrive policy on \"" + queue.name() + "\": none. A message that keeps failing stays in the queue for ever.";
            }
            return "Redrive policy on \"" + queue.name() + "\": " + policy + ".";
        }

        /** Waits until the source queue is empty and no worker is busy, for a second in a row, or the time is up. */
        private void waitUntilQuiet() throws InterruptedException {
            long deadline = System.nanoTime() + options.seconds() * 1_000_000_000L;
            int quietChecks = 0;
            while (System.nanoTime() < deadline) {
                boolean quiet = queues.stats(queue.url()).isEmpty() && running() == 0;
                quietChecks = quiet ? quietChecks + 1 : 0;
                if (quietChecks >= 10) {
                    return;
                }
                Thread.sleep(100);
            }
        }

        private void waitFor(BooleanSupplier condition, int seconds) throws InterruptedException {
            long deadline = System.nanoTime() + seconds * 1_000_000_000L;
            while (!condition.getAsBoolean() && System.nanoTime() < deadline) {
                Thread.sleep(50);
            }
        }

        private int applied() {
            return jdbc.queryForObject("select count(*) from ledger_entry where outcome = 'APPLIED'", Integer.class);
        }

        private int applied(String eventId) {
            return jdbc.queryForObject("select count(*) from ledger_entry where outcome = 'APPLIED' and event_id = ?", Integer.class, eventId);
        }

        private int attempts(String label) {
            return jdbc.queryForObject("select count(*) from event_attempt where label = ?", Integer.class, label);
        }

        private int attemptsFinished(String label) {
            return jdbc.queryForObject("select count(*) from event_attempt where label = ? and outcome is not null", Integer.class, label);
        }

        private int running() {
            return jdbc.queryForObject("select count(*) from event_attempt where outcome is null", Integer.class);
        }

        private long balance(String accountId) {
            List<Long> balances = jdbc.queryForList("select balance from account where id = ?", Long.class, accountId);
            return balances.isEmpty() ? 0 : balances.getFirst();
        }

        /** Events with at least one failed attempt, and how many times each was received. */
        private Map<String, Integer> failedEvents() {
            Map<String, Integer> failing = new LinkedHashMap<>();
            jdbc.query("""
                    select label, count(*) as receives from event_attempt
                     where label in (select label from event_attempt where outcome = 'FAILED')
                     group by label order by label
                    """, rs -> {
                failing.put(rs.getString("label"), rs.getInt("receives"));
            });
            return failing;
        }

        private List<String> deadLetterLabels() {
            QueueStats dlq = queues.stats(queue.deadLetterUrl());
            if (dlq.total() == 0) {
                return List.of();
            }
            return deadLetters.peek(queue).stream().map(m -> EventJson.label(m.body())).toList();
        }

        private String balances() {
            List<String> parts = jdbc.queryForList("select id || ' ' || balance from account order by id", String.class);
            return parts.isEmpty() ? "none" : String.join("  ", parts);
        }

        private long millis() {
            return (System.nanoTime() - startedAt) / 1_000_000;
        }

        private void log(String message) {
            System.out.printf(Locale.ROOT, "  +%5d ms  %s%n", millis(), message);
        }
    }

    private static String describe(Map<String, Integer> failing) {
        List<String> parts = new ArrayList<>();
        failing.forEach((label, receives) -> parts.add(label + " received " + receives + "x"));
        return "(" + String.join(", ", parts) + ")";
    }

    private static String eventId(int n) {
        return String.format(Locale.ROOT, "EVT-%04d", n);
    }

    private static String account(int n) {
        return String.format(Locale.ROOT, "ACC-%02d", n);
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.POISON;
        QueueType queueType = QueueType.STANDARD;
        Integer events = null;
        int workers = 3;
        Integer seconds = null;
        boolean pause = false;
        boolean verbose = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = choice(Scenario.class, value(args, ++i, arg), arg);
                case "--queue" -> queueType = choice(QueueType.class, value(args, ++i, arg), arg);
                case "--events" -> events = number(value(args, ++i, arg), arg, 10, 200);
                case "--workers" -> workers = number(value(args, ++i, arg), arg, 1, 8);
                case "--seconds" -> seconds = number(value(args, ++i, arg), arg, 3, 120);
                case "--pause" -> pause = true;
                case "--verbose" -> verbose = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        int visibilityTimeout = pause ? 5 : 1;
        return new Options(scenario, queueType,
                events != null ? events : scenario == Scenario.ORDERING ? 40 : scenario == Scenario.REDRIVE ? 3 : 20,
                workers,
                seconds != null ? seconds : (pause ? 5 : 1) * (scenario == Scenario.ORDERING ? 15 : scenario == Scenario.REDRIVE ? 8 : 10),
                visibilityTimeout,
                verbose);
    }

    private static <E extends Enum<E>> E choice(Class<E> type, String value, String option) {
        try {
            return Enum.valueOf(type, value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            List<String> names = new ArrayList<>();
            for (E constant : type.getEnumConstants()) {
                names.add(lower(constant));
            }
            throw new IllegalArgumentException(option + ": unknown value " + value + ". Choose one of: " + String.join(" | ", names));
        }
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
        System.out.println("  --scenario <name>   poison | redrive | ordering (default: poison)");
        System.out.println("      poison      20 deposits; one is not valid JSON, one has no reference. Watch the receive counts");
        System.out.println("      redrive     two events wait in the dead-letter queue; send them back and see what happens");
        System.out.println("      ordering    20 accounts, deposit 100 then withdraw 60 each; 7 deposits fail once");
        System.out.println("  --queue <type>      standard | fifo (default: standard)");
        System.out.println("  --events <n>        how many events to send, 10 to 200 (default: poison 20, ordering 40 = 20 accounts)");
        System.out.println("  --workers <n>       how many workers poll the queue (default: 3)");
        System.out.println("  --seconds <n>       stop after this long if the queue never empties (default: poison 10, redrive 8, ordering 15)");
        System.out.println("  --pause             visibility timeout 5 s instead of 1 s: time to run ./inspect");
        System.out.println("  --verbose           in the poison scenario, also print every failed attempt");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario redrive");
        System.out.println("  ./demo --scenario ordering --queue fifo");
        System.out.println("  ./demo --queue fifo --pause");
    }

    private Demo() {
    }
}
