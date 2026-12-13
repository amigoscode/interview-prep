package com.amigoscode.scheduling.demo;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.deploy.Db;
import com.amigoscode.scheduling.deploy.Gate;
import com.amigoscode.scheduling.deploy.Instance;
import com.amigoscode.scheduling.deploy.Report;
import com.amigoscode.scheduling.deploy.Rounds;
import com.amigoscode.scheduling.queue.ReminderQueue;
import java.sql.Connection;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;

/**
 * Starts several instances of the billing service against one database and makes their reminder jobs run
 * in an exact order. Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final Set<String> SCENARIOS = Set.of("no-lock", "shedlock", "advisory-session", "advisory",
            "lock-expiry", "queue", "queue-crash", "missed-run");

    /** Monday 6 July 2026. In July London is on summer time, an hour ahead of UTC. */
    private static final LocalDate MONDAY = LocalDate.of(2026, 7, 6);
    private static final LocalTime NINE = LocalTime.of(9, 0);

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("EEE d MMM", Locale.UK);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.UK);
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH:mm", Locale.UK);

    private record Options(String scenario, int instances, int invoices, String write, int batch, boolean oneByOne,
                           int pauseSeconds) {
    }

    private final Options options;
    private final Db db = Db.fromEnvironment();
    private final Report report = new Report(db);

    private Demo(Options options) {
        this.options = options;
    }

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
        // Like most servers and containers, the instances run in UTC. Only the job's own settings say London.
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC));
        Demo demo = new Demo(options);
        if (!demo.db.isUp()) {
            return;
        }
        demo.db.reset();
        switch (options.scenario()) {
            case "no-lock" -> demo.noLock();
            case "shedlock" -> demo.shedLock();
            case "advisory-session", "advisory" -> demo.advisory(options.scenario());
            case "lock-expiry" -> demo.lockExpiry();
            case "queue" -> demo.queue();
            case "queue-crash" -> demo.queueCrash();
            case "missed-run" -> demo.missedRun();
            default -> throw new IllegalStateException(options.scenario());
        }
        System.exit(0);
    }

    // ---------------------------------------------------------------- Task 1

    private void noLock() throws Exception {
        String write = options.write() == null ? "check-then-act" : options.write();
        header("no-lock. The reminder job as it was written for one instance, now on " + options.instances() + " instances.",
                "Each instance runs the job on its own schedule. Write: " + write + ".");
        db.addInvoices(options.invoices(), MONDAY.minusDays(1));
        try (Cluster cluster = start("no-lock", Map.of("app.reminders.write", write), MONDAY.atTime(6, 0))) {
            cluster.at(MONDAY.atTime(NINE));
            if (options.oneByOne()) {
                say("It is " + when(cluster) + ". The ticks do NOT overlap: each run finishes before the next instance ticks.");
                say("(One instance's clock is a little ahead of another's, and the job is quick.)");
                System.out.println();
                cluster.ticksOneByOne();
            } else {
                say("It is " + when(cluster) + ". The cron fires on every instance at the same moment.");
                System.out.println();
                cluster.overlappingTicks();
            }
            printEvents(cluster);
            pause();
            int ran = cluster.entered().size();
            summary(cluster, !options.oneByOne() && ran > 1 ? ran + " instances ran the job at the same time" : null);
        }
    }

    // ---------------------------------------------------------------- Task 2

    private void shedLock() throws Exception {
        header("shedlock. Only the instance that gets the ShedLock lock runs the job.",
                "@SchedulerLock(name = \"invoice-reminders\", lockAtMostFor = \"50m\", lockAtLeastFor = \"5m\")");
        db.addInvoices(options.invoices(), MONDAY.minusDays(1));
        try (Cluster cluster = start("shedlock", writeOverride(), MONDAY.atTime(6, 0))) {
            cluster.at(MONDAY.atTime(NINE));
            say("It is " + when(cluster) + ". The cron fires on every instance at the same moment.");
            System.out.println();
            cluster.overlappingTicks();
            printEvents(cluster);
            System.out.println();
            printShedLock("The shedlock table after the run:", cluster);

            cluster.clock().advance(java.time.Duration.ofSeconds(2));
            cluster.gate().clear();
            Instance late = cluster.instance(Math.min(2, cluster.instances().size()));
            System.out.println();
            say("It is " + when(cluster) + ". " + late.name() + "'s clock is 2 seconds behind, so its tick fires now,");
            say("after the run has finished.");
            Cluster.join(late.tick());
            say("  " + late.name() + (cluster.gate().hasEntered(late.name())
                    ? "  got in and ran the job AGAIN: the lock was already free"
                    : "  did not get in: lock_until is still in the future (lockAtLeastFor)"));
            pause();
            summary(cluster);
        }
    }

    // ---------------------------------------------------------------- Task 3

    private void advisory(String strategy) throws Exception {
        requireTwoInstances();
        boolean session = strategy.equals("advisory-session");
        header(strategy + ". Only the instance that gets the Postgres advisory lock runs the job.",
                session ? "select pg_try_advisory_lock(7001), through JdbcClient and the connection pool. Unlock at the end."
                        : "select pg_try_advisory_xact_lock(7001), on one connection held for the whole run.");
        db.addInvoices(options.invoices(), MONDAY.minusDays(1));
        try (Cluster cluster = start(strategy, writeOverride(), MONDAY.atTime(6, 0))) {
            cluster.at(MONDAY.atTime(NINE));
            Instance first = cluster.instance(1);
            say("It is " + when(cluster) + ". The cron fires on every instance at the same moment.");
            say("The mail server is slow today: instance-1's run will take over an hour.");
            System.out.println();
            cluster.gate().clear();
            CompletableFuture<Void> firstRun = cluster.startHeld(first);
            List<CompletableFuture<Void>> runs = new ArrayList<>(List.of(firstRun));
            for (Instance other : cluster.instances().subList(1, cluster.instances().size())) {
                runs.add(cluster.tickWhileHeld(other));
            }
            printEvents(cluster);
            System.out.println();
            printAdvisoryLocks("The advisory lock in pg_locks, while instance-1 sends:");

            cluster.at(MONDAY.atTime(9, 30));
            System.out.println();
            say("It is " + when(cluster) + ". instance-1's pool retires its idle connections (HikariCP closes a");
            say("connection after maxLifetime, 30 minutes by default; a network blip closes them all).");
            List<Integer> idle = report.idleConnections(first.name());
            first.retireIdleConnections();
            report.awaitGone(idle);
            printAdvisoryLocks("The advisory lock in pg_locks now:");

            cluster.at(MONDAY.atTime(10, 0));
            System.out.println();
            say("It is " + when(cluster) + ". instance-1 is still sending. The 10:00 tick fires on the other instances.");
            int before = cluster.entered().size();
            for (Instance other : cluster.instances().subList(1, cluster.instances().size())) {
                runs.add(cluster.tickWhileHeld(other));
            }
            for (Instance other : cluster.instances().subList(1, cluster.instances().size())) {
                say("  " + other.name() + (cluster.gate().hasEntered(other.name())
                        ? "  got in, loaded " + cluster.gate().entered(other.name()).join() + " invoices to remind"
                        : "  did not get in: the lock is held"));
            }
            pause();
            cluster.release(runs);
            System.out.println();
            say("Every run has finished.");
            Boolean released = cluster.gate().lockReleased(first.name());
            if (Boolean.FALSE.equals(released)) {
                say("  instance-1  pg_advisory_unlock returned false: the connection it ran on does not hold the lock");
            } else if (Boolean.TRUE.equals(released)) {
                say("  instance-1  released the lock");
            }
            printAdvisoryLocks("Advisory locks left in pg_locks:");
            summary(cluster, cluster.entered().size() > before ? "2 instances ran the job at the same time" : null);
        }
    }

    // ---------------------------------------------------------------- Task 4

    private void lockExpiry() throws Exception {
        requireTwoInstances();
        header("lock-expiry. ShedLock, and a run that takes longer than lockAtMostFor (50 minutes).",
                "Write: " + writeName() + ".");
        if (report.count("select count(*) from pg_tables where schemaname = 'public' and tablename = 'shedlock'") == 0) {
            System.out.println("This scenario is about ShedLock's lockAtMostFor. Do Task 2 first: there is no shedlock table yet.");
            return;
        }
        db.addInvoices(options.invoices(), MONDAY.minusDays(1));
        try (Cluster cluster = start("shedlock", writeOverride(), MONDAY.atTime(6, 0))) {
            cluster.at(MONDAY.atTime(NINE));
            Instance first = cluster.instance(1);
            say("It is " + when(cluster) + ". The cron fires on every instance at the same moment.");
            say("The mail server is slow today: instance-1's run will take over an hour.");
            System.out.println();
            cluster.gate().clear();
            List<CompletableFuture<Void>> runs = new ArrayList<>(List.of(cluster.startHeld(first)));
            for (Instance other : cluster.instances().subList(1, cluster.instances().size())) {
                runs.add(cluster.tickWhileHeld(other));
            }
            printEvents(cluster);
            System.out.println();
            printShedLock("The shedlock table while instance-1 sends:", cluster);

            cluster.at(MONDAY.atTime(10, 0));
            System.out.println();
            say("It is " + when(cluster) + ". instance-1 is still sending. lock_until (09:50) has passed.");
            say("The 10:00 tick fires on the other instances.");
            for (Instance other : cluster.instances().subList(1, cluster.instances().size())) {
                runs.add(cluster.tickWhileHeld(other));
                say("  " + other.name() + (cluster.gate().hasEntered(other.name())
                        ? "  got in, loaded " + cluster.gate().entered(other.name()).join() + " invoices to remind"
                        : "  did not get in: the lock is held"));
            }
            System.out.println();
            printShedLock("The shedlock table now:", cluster);
            pause();
            cluster.release(runs);
            System.out.println();
            say("Every run has finished. ShedLock's unlock only touches a row this instance still holds");
            say("(where locked_by = 'instance-1'), so instance-1's unlock left instance-2's lock alone.");
            System.out.println();
            printShedLock("The shedlock table after both runs:", cluster);
            int ran = cluster.entered().size();
            summary(cluster, ran > 1 ? ran + " instances ran the job at the same time" : null);
        }
    }

    // ---------------------------------------------------------------- Task 5

    private void queue() throws Exception {
        header("queue. No leader: every instance takes tasks from a shared queue.",
                "Each worker claims " + options.batch() + " task(s) at a time. Write: one task, one reminder.");
        db.addInvoices(options.invoices(), MONDAY.minusDays(1));
        Rounds rounds = new Rounds(options.instances());
        try (Cluster cluster = start("queue", Map.of("app.queue.batch-size", String.valueOf(options.batch())),
                MONDAY.atTime(6, 0), rounds)) {
            cluster.at(MONDAY.atTime(NINE));
            say("It is " + when(cluster) + ". The cron fires on every instance at the same moment.");
            say("Every instance adds the overdue invoices to the queue, then claims and sends until none are left.");
            say("The workers claim in rounds: every SELECT runs while the others' claimed rows are still locked.");
            cluster.ticksAtOnce();
            if (rounds.calledOff()) {
                say("(The rounds were called off: a worker waited more than 10 seconds for another one's row lock.)");
            }
            System.out.println();
            printQueue();
            pause();
            queueSummary(cluster);
        }
    }

    private void queueCrash() throws Exception {
        requireTwoInstances();
        header("queue-crash. A worker claims tasks and dies before it finishes them.",
                "Each worker claims " + options.batch() + " task(s) at a time. A claim is a lease of 5 minutes.");
        db.addInvoices(options.invoices(), MONDAY.minusDays(1));
        Rounds rounds = new Rounds(options.instances() - 1);
        try (Cluster cluster = start("queue", Map.of("app.queue.batch-size", String.valueOf(options.batch())),
                MONDAY.atTime(6, 0), rounds)) {
            cluster.at(MONDAY.atTime(NINE));
            Instance doomed = cluster.instances().getLast();
            say("It is " + when(cluster) + ". " + doomed.name() + " ticks first. It adds the overdue invoices to the queue,");
            say("claims " + options.batch() + " task(s), and is killed (out of memory) before it sends anything.");
            ReminderQueue doomedQueue = doomed.context().getBean(ReminderQueue.class);
            doomedQueue.enqueueOverdue(MONDAY);
            int claimed = doomedQueue.claim(options.batch()).size();
            doomed.close();
            say("  " + doomed.name() + "  claimed " + claimed + ", then stopped");
            List<Instance> alive = cluster.instances().subList(0, cluster.instances().size() - 1);
            System.out.println();
            say("The other instances tick and drain the queue.");
            List<CompletableFuture<Void>> runs = alive.stream().map(Instance::tick).toList();
            runs.forEach(Cluster::join);
            System.out.println();
            printQueue();

            cluster.at(MONDAY.atTime(10, 0));
            System.out.println();
            say("It is " + when(cluster) + ". The 10:00 tick. The claims " + doomed.name() + " made at 09:00 are an hour old.");
            alive.stream().map(Instance::tick).toList().forEach(Cluster::join);
            System.out.println();
            printQueue();
            pause();
            queueSummaryAfterCrash(doomed.name());
        }
    }

    // ---------------------------------------------------------------- Task 6

    private void missedRun() throws Exception {
        int perDay = Math.max(1, options.invoices() / 3);
        header("missed-run. One instance, three days, and no run at all on Tuesday.",
                "The servers run in UTC. The business, and the job's app.reminders.zone, are in London.");
        LocalDate sunday = MONDAY.minusDays(1);
        LocalDate tuesday = MONDAY.plusDays(1);
        LocalDate wednesday = MONDAY.plusDays(2);
        db.addInvoices(perDay, sunday);
        db.addInvoices(perDay, MONDAY);
        db.addInvoices(perDay, tuesday);
        say(perDay + " invoices fell due on each of " + day(sunday) + ", " + day(MONDAY) + " and " + day(tuesday) + ".");
        System.out.println();

        Map<String, String> properties = Map.of("app.reminders.write", writeName());
        try (Cluster cluster = start(1, "no-lock", properties, MONDAY.atTime(6, 0))) {
            Instance monday = cluster.instance(1);
            say("The cron is \"" + monday.cron() + "\": on the hour, 09:00 to 17:00.");
            Instant firstRun = monday.nextRun(cluster.clock().instant());
            Instant lastRun = firstRun;
            int runs = 1;
            for (Instant next = monday.nextRun(firstRun); day(next).equals(day(MONDAY)); next = monday.nextRun(next)) {
                lastRun = next;
                runs++;
            }
            say("instance-1 started at " + day(MONDAY) + " 06:00 London. Its runs today: " + runs + ", the first at "
                    + londonAndUtc(firstRun) + ",");
            say("the last at " + londonAndUtc(lastRun) + ".");
            cluster.clock().set(firstRun);
            Cluster.join(monday.tick());
            say("  " + day(MONDAY) + " " + londonTime(firstRun) + "  the job runs and sends " + report.reminders() + " reminders");
        }
        System.out.println();
        say(day(tuesday) + ": a failed deploy. No instance is up all day. No run happens.");
        System.out.println();
        try (Cluster cluster = start(1, "no-lock", properties, wednesday.atTime(8, 0))) {
            Instance restarted = cluster.instance(1);
            Instant next = restarted.nextRun(cluster.clock().instant());
            say(day(wednesday) + ": the deploy is fixed. instance-1 starts at 08:00 London. Its next run: " + day(next) + " "
                    + londonAndUtc(next) + ".");
            say("Spring keeps no record of runs. It does not know Tuesday was missed, and does not catch up.");
            int before = report.reminders();
            cluster.clock().set(next);
            Cluster.join(restarted.tick());
            say("  " + day(next) + " " + londonTime(next) + "  the job runs and sends " + (report.reminders() - before) + " reminders");
        }
        pause();
        System.out.println();
        int[] perDue = new int[3];
        LocalDate[] dues = {sunday, MONDAY, tuesday};
        System.out.println("Invoices and reminders, by the day the invoice fell due:");
        for (int i = 0; i < 3; i++) {
            perDue[i] = report.count("select count(distinct o.invoice_id) from email_outbox o join invoice i on i.id = o.invoice_id"
                    + " where i.due_date = '" + dues[i] + "'");
            System.out.printf("  due %-12s %3d invoices, %3d reminded%n", day(dues[i]), perDay, perDue[i]);
        }
        int notReminded = report.count("select count(*) from invoice where due_date < '" + wednesday
                + "' and id not in (select invoice_id from email_outbox)");
        int duplicates = report.duplicates();
        System.out.println();
        if (duplicates > 0) {
            System.out.println("RESULT: DUPLICATED. " + duplicates + " reminders were sent twice.");
        } else if (notReminded > 0) {
            System.out.println("RESULT: MISSED. " + notReminded + " overdue invoices never got a reminder (the ones Tuesday's run would have sent).");
        } else {
            System.out.println("RESULT: OK. every overdue invoice got exactly one reminder, Tuesday's included.");
        }
    }

    // ---------------------------------------------------------------- output

    private Cluster start(String strategy, Map<String, String> properties, LocalDateTime londonTime) {
        return start(options.instances(), strategy, properties, londonTime);
    }

    private Cluster start(int count, String strategy, Map<String, String> properties, LocalDateTime londonTime) {
        return Cluster.start(db, count, strategy, properties, londonTime, null);
    }

    private Cluster start(String strategy, Map<String, String> properties, LocalDateTime londonTime, Rounds rounds) {
        return Cluster.start(db, options.instances(), strategy, properties, londonTime, rounds);
    }

    private Map<String, String> writeOverride() {
        return Map.of("app.reminders.write", writeName());
    }

    private String writeName() {
        return options.write() == null ? "conditional" : options.write();
    }

    private void requireTwoInstances() {
        if (options.instances() < 2) {
            throw new IllegalArgumentException("--scenario " + options.scenario() + " needs at least 2 instances");
        }
    }

    private void header(String what, String detail) {
        System.out.println();
        System.out.println("Scenario: " + what);
        System.out.println(detail);
        if (!options.scenario().equals("missed-run")) {
            System.out.println(options.instances() + (options.instances() == 1 ? " instance, " : " instances, ") + options.invoices() + " customers, each with one unpaid invoice that fell due on "
                    + day(MONDAY.minusDays(1)) + ".");
            System.out.println("Cron: 0 0 9-17 * * *, every hour from 09:00 to 17:00, London time.");
        }
        System.out.println();
    }

    private static void say(String line) {
        System.out.println(line);
    }

    private static String when(Cluster cluster) {
        Instant now = cluster.clock().instant();
        return day(now) + " " + now.atZone(Cluster.LONDON).format(TIME) + " in London";
    }

    private static String day(Instant instant) {
        return day(instant.atZone(Cluster.LONDON).toLocalDate());
    }

    private static String day(LocalDate date) {
        return date.format(DAY);
    }

    private static String londonTime(Instant instant) {
        return instant.atZone(Cluster.LONDON).format(HOUR);
    }

    private static String londonAndUtc(Instant instant) {
        return londonTime(instant) + " London (" + instant.atZone(ZoneOffset.UTC).format(HOUR) + " UTC)";
    }

    private static void printEvents(Cluster cluster) {
        for (Gate.Event event : cluster.gate().events()) {
            say("  " + event.instance() + "  " + event.what());
        }
        for (Instance instance : cluster.instances()) {
            if (!cluster.gate().hasEntered(instance.name())) {
                say("  " + instance.name() + "  did not get in: the lock is held");
            }
        }
    }

    private void printShedLock(String title, Cluster cluster) {
        say(title);
        if (report.count("select count(*) from pg_tables where schemaname = 'public' and tablename = 'shedlock'") == 0) {
            say("  (there is no shedlock table: Task 2 adds it to schema.sql)");
            return;
        }
        report.shedLock("invoice-reminders").ifPresentOrElse(row -> {
            Instant now = cluster.clock().instant();
            say("  name               locked_by   locked_at  lock_until  (London time)");
            say(String.format("  %-18s %-11s %-10s %-11s %s", row.name(), row.lockedBy(),
                    row.lockedAt().atZone(Cluster.LONDON).format(TIME), row.lockUntil().atZone(Cluster.LONDON).format(TIME),
                    row.lockUntil().isAfter(now) ? "held: lock_until is in the future" : "free: lock_until has passed"));
        }, () -> say("  (no row: ShedLock is not taking a lock. Is @SchedulerLock on the job?)"));
    }

    private void printAdvisoryLocks(String title) {
        say(title);
        List<Report.AdvisoryLock> locks = report.advisoryLocks();
        if (locks.isEmpty()) {
            say("  (none)");
            return;
        }
        say("  pid    holder      granted  session state");
        for (Report.AdvisoryLock lock : locks) {
            say(String.format("  %-6d %-11s %-8s %s", lock.pid(), lock.holder(), lock.granted(), lock.sessionState()));
        }
    }

    private void printQueue() throws Exception {
        say("reminder_task, by state and claimed_by:");
        try (Connection connection = db.connect("demo")) {
            Table.print(connection, """
                    select state, coalesce(claimed_by, '') as claimed_by, count(*) as tasks, max(attempts) as max_attempts
                      from reminder_task group by state, claimed_by order by state, claimed_by
                    """);
        }
    }

    private void summary(Cluster cluster) {
        summary(cluster, null);
    }

    private void summary(Cluster cluster, String overlap) {
        int overdue = report.overdueInvoices(MONDAY);
        int reminders = report.reminders();
        int duplicates = report.duplicates();
        Map<String, Integer> bySender = report.remindersBySender();
        System.out.println();
        System.out.println("Overdue invoices:                   " + overdue);
        System.out.println("Reminders sent:                     " + reminders);
        bySender.forEach((sender, count) -> System.out.printf("  by %-12s                    %d%n", sender + ":", count));
        System.out.println("Customers reminded more than once:  "
                + report.count("select count(*) from (select customer_id from email_outbox group by customer_id having count(*) > 1) d")
                + " of " + overdue);
        System.out.println();
        String counts = instances(cluster) + ", " + overdue + " overdue invoices, " + reminders + " reminders";
        if (duplicates > 0) {
            System.out.println("RESULT: DUPLICATED. " + counts + (overlap == null ? "" : " (" + overlap + ")"));
        } else if (reminders < overdue) {
            System.out.println("RESULT: MISSED. " + counts + ": " + (overdue - reminders) + " customers got no reminder");
        } else if (overlap != null) {
            System.out.println("RESULT: OK. " + counts + ". " + overlap + ", and the conditional write stopped the duplicates.");
        } else {
            String senders = String.join(", ", bySender.keySet());
            List<String> skipped = cluster.instances().stream().map(Instance::name)
                    .filter(name -> !bySender.containsKey(name)).toList();
            System.out.println("RESULT: OK. " + counts + ", sent by " + senders
                    + (skipped.isEmpty() ? "" : " (" + String.join(" and ", skipped) + " sent none)"));
        }
    }

    private void queueSummary(Cluster cluster) {
        int overdue = report.overdueInvoices(MONDAY);
        int reminders = report.reminders();
        int duplicates = report.duplicates();
        String split = cluster.instances().stream()
                .map(instance -> String.valueOf(report.remindersBySender().getOrDefault(instance.name(), 0)))
                .collect(Collectors.joining("/"));
        System.out.println();
        System.out.println("Reminders sent:   " + reminders + " (" + duplicates + " duplicates)");
        System.out.println("Work split:       " + split + "  (instance-1/instance-2/...)");
        System.out.println();
        String counts = instances(cluster) + ", " + reminders + " reminders, work split " + split;
        if (duplicates > 0) {
            System.out.println("RESULT: DUPLICATED. " + counts + ", " + duplicates + " duplicates");
        } else if (reminders < overdue) {
            System.out.println("RESULT: MISSED. " + counts + ": " + (overdue - reminders) + " customers got no reminder");
        } else {
            System.out.println("RESULT: OK. " + counts);
        }
    }

    private static String instances(Cluster cluster) {
        int count = cluster.instances().size();
        return count + (count == 1 ? " instance" : " instances");
    }

    private void queueSummaryAfterCrash(String doomed) {
        int overdue = report.overdueInvoices(MONDAY);
        int reminders = report.reminders();
        int duplicates = report.duplicates();
        int stuck = report.count("select count(*) from reminder_task where state = 'CLAIMED'");
        System.out.println();
        if (duplicates > 0) {
            System.out.println("RESULT: DUPLICATED. " + reminders + " reminders for " + overdue + " overdue invoices, " + duplicates + " duplicates");
        } else if (stuck > 0) {
            System.out.println("RESULT: STUCK. " + reminders + " of " + overdue + " reminders sent. " + stuck
                    + " tasks are still claimed by " + doomed + ", which no longer exists.");
        } else {
            System.out.println("RESULT: OK. " + reminders + " of " + overdue + " reminders sent, 0 duplicates. "
                    + doomed + "'s tasks were claimed again once their lease ran out.");
        }
    }

    private void pause() throws InterruptedException {
        if (options.pauseSeconds() > 0) {
            System.out.println();
            System.out.println("Paused for " + options.pauseSeconds() + " seconds. Run ./inspect in another terminal now.");
            Thread.sleep(options.pauseSeconds() * 1000L);
        }
    }

    // ---------------------------------------------------------------- flags

    private static Options parse(String[] args) {
        String scenario = "no-lock";
        int instances = 3;
        int invoices = 50;
        String write = null;
        int batch = 5;
        boolean oneByOne = false;
        int pause = 0;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> {
                    scenario = value(args, ++i, "--scenario");
                    if (!SCENARIOS.contains(scenario)) {
                        throw new IllegalArgumentException("Unknown scenario: " + scenario);
                    }
                }
                case "--instances" -> instances = number(value(args, ++i, "--instances"), "--instances", 1, 9);
                case "--invoices" -> invoices = number(value(args, ++i, "--invoices"), "--invoices", 1, 10_000);
                case "--write" -> {
                    write = value(args, ++i, "--write");
                    if (!write.equals("conditional") && !write.equals("check-then-act")) {
                        throw new IllegalArgumentException("--write must be conditional or check-then-act, got: " + write);
                    }
                }
                case "--batch" -> batch = number(value(args, ++i, "--batch"), "--batch", 1, 1000);
                case "--one-by-one" -> oneByOne = true;
                case "--pause" -> pause = 30;
                default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
            }
        }
        if (instances < 2 && Set.of("advisory-session", "advisory", "lock-expiry", "queue-crash").contains(scenario)) {
            throw new IllegalArgumentException("--scenario " + scenario + " needs at least 2 instances");
        }
        return new Options(scenario, instances, invoices, write, batch, oneByOne, pause);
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
        System.out.println("  --scenario <name>   which story to run (default: no-lock)");
        System.out.println("      no-lock           Task 1: every instance runs the job");
        System.out.println("      shedlock          Task 2: one runner, elected with ShedLock");
        System.out.println("      advisory-session  Task 3: a session-level advisory lock and a connection pool (stays broken)");
        System.out.println("      advisory          Task 3: a transaction-level advisory lock on a held connection");
        System.out.println("      lock-expiry       Task 4: the run outlives lockAtMostFor");
        System.out.println("      queue             Task 5: every instance takes work from a queue (FOR UPDATE SKIP LOCKED)");
        System.out.println("      queue-crash       Task 5: a worker dies holding claimed tasks");
        System.out.println("      missed-run        Task 6: time zones, and a day with no run (always one instance)");
        System.out.println("  --instances <n>     how many instances run the job (default: 3)");
        System.out.println("  --invoices <n>      how many customers have an overdue invoice (default: 50)");
        System.out.println("  --write <how>       conditional | check-then-act (default: check-then-act for no-lock,");
        System.out.println("                      conditional for the rest)");
        System.out.println("  --batch <n>         queue scenarios: tasks a worker claims at once (default: 5)");
        System.out.println("  --one-by-one        no-lock: each tick starts after the previous run has finished");
        System.out.println("  --pause             hold the end of the scenario for 30 seconds, for ./inspect");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario shedlock");
        System.out.println("  ./demo --scenario queue --batch 1");
        System.out.println("  ./demo --scenario no-lock --write conditional");
    }
}
