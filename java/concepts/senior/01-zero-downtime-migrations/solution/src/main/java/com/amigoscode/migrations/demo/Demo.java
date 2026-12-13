package com.amigoscode.migrations.demo;

import com.amigoscode.migrations.backfill.Backfill;
import com.amigoscode.migrations.deploy.Db;
import com.amigoscode.migrations.deploy.Pod;
import com.amigoscode.migrations.deploy.Probe;
import com.amigoscode.migrations.deploy.Rollout;
import com.amigoscode.migrations.release.LockTimeoutRetry;
import com.amigoscode.migrations.release.Plan;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Runs one scenario against the Postgres from compose.yaml and prints what happened. Every run starts from
 * an empty database. Run it with ./demo (or .\demo on Windows). ./demo --help lists the scenarios.
 */
public final class Demo {

    private static final Duration SAFETY_NET = Duration.ofSeconds(10);

    private record Options(String scenario, int requests, int rows, int batchSize, int pauseSeconds) {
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
        Db db = Db.fromEnvironment();
        if (!isUp(db)) {
            return;
        }
        db.reset();
        System.out.println();
        switch (options.scenario()) {
            case "rename" -> rename(db, options);
            case "expand-contract" -> expandContract(db, options);
            case "backfill" -> backfill(db, options);
            case "lock-queue" -> lockQueue(db, options);
            case "index" -> index(db, options);
            case "invalid-index" -> invalidIndex(db);
            default -> throw new IllegalStateException(options.scenario());
        }
        System.out.println();
        // The thread pools of the stopped app versions are gone; nothing else should keep the JVM alive.
        System.exit(0);
    }

    // ---------------------------------------------------------------------------------------------
    // Task 1: the one-step rename

    private static void rename(Db db, Options options) {
        System.out.println("Scenario: rename. v2 renames customer.name to full_name in one migration.");
        System.out.println("A rolling deploy: v2 starts and migrates while v1 is still serving, then v1 is stopped.");
        System.out.println();
        Rollout.Report report = Rollout.run(Plan.RENAME, db, options.requests(), options.rows(), System.out::println);
        System.out.println();
        if (report.failure() != null || report.deploys().isEmpty() || report.deploys().getFirst().failure() != null) {
            String failure = report.failure() != null ? report.failure()
                    : report.deploys().isEmpty() ? "no deploy ran" : report.deploys().getFirst().failure();
            System.out.println("RESULT: BROKEN. " + failure);
            return;
        }
        Rollout.Deploy deploy = report.deploys().getFirst();
        if (deploy.old().errors() > 0 || deploy.fresh().errors() > 0) {
            System.out.println("RESULT: BROKEN. during the deploy window " + deploy.from() + " failed " + deploy.old().errors()
                    + " of " + deploy.old().requests() + " requests (" + deploy.to() + " failed " + deploy.fresh().errors()
                    + " of " + deploy.fresh().requests() + ").");
        } else {
            System.out.println("RESULT: OK. " + deploy.from() + " 0 errors, " + deploy.to() + " 0 errors during the deploy window.");
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Task 2: expand and contract

    private static void expandContract(Db db, Options options) {
        System.out.println("Scenario: expand-contract. The same rename, split over four deploys.");
        System.out.println("In every deploy window the old and the new version serve side by side and read each other's rows.");
        System.out.println();
        Rollout.Report report = Rollout.run(Plan.EXPAND_CONTRACT, db, options.requests(), options.rows(), System.out::println);
        System.out.println();
        if (report.ok()) {
            System.out.println("RESULT: OK. " + report.deploys().size() + " deploys, migrations V2 to V" + (report.deploys().size() + 1)
                    + ": the old version had 0 errors and the new version 0 errors in every deploy window.");
            return;
        }
        if (report.failure() != null) {
            System.out.println("RESULT: BROKEN. " + report.failure());
            return;
        }
        Rollout.Deploy broken = report.deploys().stream().filter(deploy -> !deploy.ok()).findFirst().orElseThrow();
        System.out.println("RESULT: BROKEN. deploy " + broken.number() + " (" + broken.from() + " -> " + broken.to() + "): " + broken.problem());
    }

    // ---------------------------------------------------------------------------------------------
    // Task 3: the backfill

    private static void backfill(Db db, Options options) throws Exception {
        System.out.println("Scenario: backfill. Fill customer.full_name from name for " + options.rows() + " customers, batch size "
                + options.batchSize() + ".");
        System.out.println("The backfill pauses after its third UPDATE (or after its only one, if it does everything in one),");
        System.out.println("before that UPDATE commits. While it is paused, the app changes the email of customer " + options.rows() + ",");
        System.out.println("a row the backfill has not reached yet.");
        System.out.println();
        try (Connection setup = db.connect("setup"); Statement statement = setup.createStatement()) {
            statement.execute("create table customer (id bigserial primary key, name text not null, email text not null, full_name text)");
            statement.execute("insert into customer (name, email) select 'Customer ' || g, 'customer' || g || '@example.com' "
                    + "from generate_series(1, " + options.rows() + ") g");
        }

        CountDownLatch paused = new CountDownLatch(1);
        CountDownLatch carryOn = new CountDownLatch(1);
        AtomicInteger pausedBatch = new AtomicInteger();
        AtomicInteger pausedBatchRows = new AtomicInteger();
        Backfill.Listener pauseInTheMiddle = (batch, rows) -> {
            if (batch == 3 || rows == options.rows()) {
                pausedBatch.set(batch);
                pausedBatchRows.set(rows);
                paused.countDown();
                carryOn.await();
            }
        };
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        Connection backfillConnection = db.connect("backfill");
        int backfillPid = Probe.pid(backfillConnection);
        Future<Backfill.Result> backfill = threads.submit(() -> Backfill.run(backfillConnection, options.batchSize(), pauseInTheMiddle));
        Probe.waitUntil(() -> paused.getCount() == 0 || backfill.isDone(), SAFETY_NET);
        if (backfill.isDone()) {
            System.out.println("The backfill finished without ever pausing: " + backfill.get());
            return;
        }
        System.out.println("  Backfill (pid " + backfillPid + ") ran UPDATE number " + pausedBatch.get() + ": " + pausedBatchRows.get()
                + " rows changed, not committed yet.");

        Connection writerConnection = db.connect("app-v2");
        int writerPid = Probe.pid(writerConnection);
        Future<Integer> writer = threads.submit(() -> {
            try (Statement statement = writerConnection.createStatement()) {
                return statement.executeUpdate("update customer set email = 'new.address@example.com' where id = " + options.rows());
            }
        });
        Probe.waitUntil(() -> writer.isDone() || !Probe.blockedBy(db, writerPid).isEmpty(), SAFETY_NET);
        boolean writerBlocked = !writer.isDone();
        List<Integer> blockers = Probe.blockedBy(db, writerPid);
        int committed = countBackfilled(db);
        System.out.println("  App (pid " + writerPid + ") runs: update customer set email = ... where id = " + options.rows());
        System.out.println(writerBlocked
                ? "    -> WAITING. pg_blocking_pids says it waits for pid " + blockers + ", the backfill."
                : "    -> done, 1 row updated. It did not wait.");
        System.out.println("  Rows with full_name filled, as other sessions see them right now: " + committed + " of " + options.rows());
        System.out.println();
        try (Connection connection = db.connect("demo")) {
            System.out.println("SESSIONS");
            Table.print(connection, Inspect.SESSIONS);
        }
        pauseForInspect(options);

        carryOn.countDown();
        Backfill.Result result = backfill.get(60, TimeUnit.SECONDS);
        writer.get(60, TimeUnit.SECONDS);
        backfillConnection.close();
        writerConnection.close();
        threads.shutdown();
        System.out.println();
        System.out.println("  Backfill finished: " + result.rows() + " rows in " + result.batches() + " batch"
                + (result.batches() == 1 ? "" : "es") + ", " + result.batches() + " commit" + (result.batches() == 1 ? "" : "s") + ".");
        System.out.println();
        if (writerBlocked) {
            System.out.println("RESULT: BLOCKED. the app's UPDATE of customer " + options.rows() + " waited for the backfill: one transaction held a lock on all "
                    + pausedBatchRows.get() + " rows until its single COMMIT.");
        } else {
            System.out.println("RESULT: OK. the app's UPDATE finished while the backfill was running; " + result.batches()
                    + " batches, each committed before the next, held at most " + options.batchSize() + " row locks at a time.");
        }
    }

    private static int countBackfilled(Db db) throws SQLException {
        try (Connection connection = db.connect("demo");
             Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery("select count(*) from customer where full_name is not null")) {
            result.next();
            return result.getInt(1);
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Task 4: lock queues

    private static void lockQueue(Db db, Options options) throws Exception {
        System.out.println("Scenario: lock-queue. A migration needs an ACCESS EXCLUSIVE lock on customer while an old");
        System.out.println("transaction (a report, a stuck request, an open psql session) still has the table open.");
        System.out.println();
        startAndStop(Plan.LOCK_QUEUE, 1, db);
        loadCustomers(db, options.rows());
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

        System.out.println("Part 1: without lock_timeout");
        Connection holder = openLongTransaction(db);
        Connection migration = db.connect("migration");
        migration.setAutoCommit(false);
        Future<?> alter = threads.submit(() -> {
            try (Statement statement = migration.createStatement()) {
                statement.execute("alter table customer add column note text");
            }
            return null;
        });
        Probe.waitUntil(() -> !Probe.waitingForALock(db, "migration").isEmpty(), SAFETY_NET);
        System.out.println("  migration         runs: alter table customer add column note text         -> waiting");
        Connection reader = db.connect("app-v1");
        int readerPid = Probe.pid(reader);
        Future<?> select = threads.submit(() -> {
            try (Statement statement = reader.createStatement()) {
                statement.executeQuery("select * from customer where id = 1").close();
            }
            return null;
        });
        Probe.waitUntil(() -> select.isDone() || !Probe.blockedBy(db, readerPid).isEmpty(), SAFETY_NET);
        System.out.println("  app-v1            runs: select * from customer where id = 1               -> "
                + (select.isDone() ? "done" : "waiting, behind the migration"));
        System.out.println();
        try (Connection connection = db.connect("demo")) {
            System.out.println("SESSIONS");
            Table.print(connection, Inspect.SESSIONS);
            System.out.println();
            System.out.println("LOCKS");
            Table.print(connection, Inspect.LOCKS);
        }
        pauseForInspect(options);
        holder.rollback();
        alter.get(30, TimeUnit.SECONDS);
        migration.rollback();
        select.get(30, TimeUnit.SECONDS);
        migration.close();
        reader.close();
        System.out.println();
        System.out.println("  The old transaction ended: the ALTER ran, then the SELECT. (Part 1 rolls its ALTER back.)");

        System.out.println();
        System.out.println("Part 2: v2 starts and runs your V2 migration, with the same old transaction open");
        holder = openLongTransaction(db);
        Connection longTransaction = holder;
        AtomicReference<String> attempts = new AtomicReference<>("");
        LockTimeoutRetry.Listener endTheOldTransaction = (failedAttempt, failure) -> {
            attempts.set(attempts.get() + "  attempt " + failedAttempt + " gave up: " + Rollout.rootMessage(failure) + "\n");
            if (failedAttempt == 1) {
                try {
                    longTransaction.rollback();
                } catch (SQLException e) {
                    throw new IllegalStateException(e);
                }
            }
        };
        CompletableFuture<Pod> v2 = CompletableFuture.supplyAsync(
                () -> Pod.start(Plan.LOCK_QUEUE.release(2), db, Map.of("endTheOldTransaction", endTheOldTransaction)), threads);
        Probe.waitUntil(() -> v2.isDone() || !Probe.waitingForALock(db, "app-v2").isEmpty(), SAFETY_NET);
        System.out.println("  app-v2            starts and runs V2: alter table customer add column ...  -> "
                + (v2.isDone() ? "finished" : "waiting"));
        Connection reader2 = db.connect("app-v1");
        int reader2Pid = Probe.pid(reader2);
        Future<?> select2 = threads.submit(() -> {
            try (Statement statement = reader2.createStatement()) {
                statement.executeQuery("select * from customer where id = 1").close();
            }
            return null;
        });
        Probe.waitUntil(() -> select2.isDone() || !Probe.blockedBy(db, reader2Pid).isEmpty(), SAFETY_NET);
        boolean selectQueued = !select2.isDone();
        System.out.println("  app-v1            runs: select * from customer where id = 1               -> "
                + (selectQueued ? "waiting, behind the migration" : "done"));
        boolean settled = Probe.waitUntil(() -> v2.isDone() || !attempts.get().isEmpty(), SAFETY_NET);
        if (!settled) {
            System.out.println("  " + SAFETY_NET.toSeconds() + " seconds later the migration is still waiting, and so is the SELECT.");
            System.out.println("  Nothing will change until the old transaction ends. Ending it now.");
            holder.rollback();
        }
        String outcome;
        try {
            v2.get(60, TimeUnit.SECONDS).close();
            outcome = "started";
        } catch (Exception e) {
            outcome = "did not start: " + Rollout.rootMessage(e);
        }
        boolean selectFinished = Probe.waitUntil(select2::isDone, SAFETY_NET);
        System.out.print(attempts.get());
        System.out.println("  SELECT behind the migration: " + (selectFinished ? "finished" : "still waiting"));
        System.out.println("  v2 " + outcome);
        holder.rollback();
        holder.close();
        reader2.close();
        threads.shutdown();
        System.out.println();
        int tries = attempts.get().isEmpty() ? 1 : (int) attempts.get().lines().count() + 1;
        if (!settled) {
            System.out.println("RESULT: QUEUED. the migration waited for the old transaction, and a plain SELECT waited behind the migration the whole time.");
        } else if (!outcome.equals("started")) {
            System.out.println("RESULT: FAILED. the migration gave up on its lock_timeout and nothing tried again: v2 " + outcome);
        } else {
            System.out.println("RESULT: OK. attempt 1 gave up on lock_timeout (55P03) and let the queued SELECT through; attempt "
                    + tries + " applied V2.");
        }
    }

    private static Connection openLongTransaction(Db db) throws SQLException {
        Connection holder = db.connect("long-transaction");
        holder.setAutoCommit(false);
        try (Statement statement = holder.createStatement()) {
            statement.executeQuery("select count(*) from customer").close();
        }
        System.out.println("  long-transaction  runs: begin; select count(*) from customer;  and stays open");
        return holder;
    }

    // ---------------------------------------------------------------------------------------------
    // Task 5: indexes

    private static void index(Db db, Options options) throws Exception {
        System.out.println("Scenario: index. v2 adds an index on customer.email while the app keeps inserting customers.");
        System.out.println();
        startAndStop(Plan.INDEX, 1, db);
        loadCustomers(db, options.rows());
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

        Connection holder = db.connect("long-transaction");
        holder.setAutoCommit(false);
        try (Statement statement = holder.createStatement()) {
            statement.executeUpdate("insert into customer (name, email) values ('Slow Request', 'slow@example.com')");
        }
        System.out.println("  long-transaction  runs: begin; insert into customer ...;  and stays open");
        CompletableFuture<Pod> v2 = CompletableFuture.supplyAsync(() -> Pod.start(Plan.INDEX.release(2), db), threads);
        Probe.waitUntil(() -> v2.isDone() || !Probe.waitingForALock(db, "app-v2").isEmpty(), SAFETY_NET);
        System.out.println("  app-v2            starts and runs V2 (your index migration)        -> "
                + (v2.isDone() ? "finished" : "waiting for the old transaction"));

        Connection writer = db.connect("app-v1");
        int writerPid = Probe.pid(writer);
        Future<?> insert = threads.submit(() -> {
            try (Statement statement = writer.createStatement()) {
                statement.executeUpdate("insert into customer (name, email) values ('New Customer', 'new@example.com')");
            }
            return null;
        });
        Probe.waitUntil(() -> insert.isDone() || !Probe.blockedBy(db, writerPid).isEmpty(), SAFETY_NET);
        boolean writerBlocked = !insert.isDone();
        System.out.println("  app-v1            runs: insert into customer ...                   -> "
                + (writerBlocked ? "WAITING, blocked by pid " + Probe.blockedBy(db, writerPid) : "done. It did not wait."));
        System.out.println();
        try (Connection connection = db.connect("demo")) {
            System.out.println("SESSIONS");
            Table.print(connection, Inspect.SESSIONS);
            System.out.println();
            System.out.println("LOCKS");
            Table.print(connection, Inspect.LOCKS);
        }
        pauseForInspect(options);

        holder.commit();
        holder.close();
        System.out.println();
        System.out.println("  long-transaction commits.");
        boolean finished = Probe.waitUntil(v2::isDone, SAFETY_NET);
        String stuckOn = "";
        if (!finished) {
            List<Integer> waiting = Probe.waitingForALock(db, "app-v2");
            List<Integer> blockers = waiting.isEmpty() ? List.of() : Probe.blockedBy(db, waiting.getFirst());
            stuckOn = blockers.toString();
            System.out.println("  " + SAFETY_NET.toSeconds() + " seconds later the index build is still waiting, now for pid " + stuckOn + ":");
            try (Connection connection = db.connect("demo")) {
                Table.print(connection, Inspect.SESSIONS);
            }
            System.out.println("  Nobody else is left. It would wait for ever. Ending app-v2's sessions.");
            Probe.terminate(db, "app-v2");
        }
        String outcome;
        try {
            v2.get(60, TimeUnit.SECONDS).close();
            outcome = "started";
        } catch (Exception e) {
            outcome = "did not start: " + Rollout.rootMessage(e);
        }
        insert.get(60, TimeUnit.SECONDS);
        writer.close();
        threads.shutdown();
        System.out.println("  v2 " + outcome);
        System.out.println();
        System.out.println("INDEXES ON customer");
        try (Connection connection = db.connect("demo")) {
            Table.print(connection, Inspect.INDEXES);
        }
        System.out.println();
        if (writerBlocked) {
            System.out.println("RESULT: BLOCKED. the app's INSERT waited behind CREATE INDEX: its SHARE lock lets nobody write until the index is built.");
        } else if (!finished) {
            System.out.println("RESULT: STUCK. CREATE INDEX CONCURRENTLY let writers through, then waited for an open transaction"
                    + " that only Flyway itself had (pid " + stuckOn + ").");
        } else if (!outcome.equals("started")) {
            System.out.println("RESULT: FAILED. v2 " + outcome);
        } else {
            System.out.println("RESULT: OK. the app's INSERT did not wait, and v2 started once the index was built.");
        }
    }

    private static void invalidIndex(Db db) throws Exception {
        System.out.println("Scenario: invalid-index. A unique index built CONCURRENTLY on data that is not unique.");
        System.out.println();
        startAndStop(Plan.INDEX, 1, db);
        loadCustomers(db, 1000);
        try (Connection connection = db.connect("demo"); Statement statement = connection.createStatement()) {
            statement.executeUpdate("insert into customer (name, email) values ('Customer 1 again', 'customer1@example.com')");
            System.out.println("  Two customers share the email customer1@example.com.");
            System.out.println();
            System.out.println("  create unique index concurrently customer_email_key on customer (email);");
            System.out.println("    -> " + run(statement, "create unique index concurrently customer_email_key on customer (email)"));
            System.out.println("  create unique index concurrently if not exists customer_email_key on customer (email);");
            System.out.println("    -> " + run(statement, "create unique index concurrently if not exists customer_email_key on customer (email)"));
            System.out.println("  create unique index concurrently customer_email_key on customer (email);   (a re-run of the same migration)");
            System.out.println("    -> " + run(statement, "create unique index concurrently customer_email_key on customer (email)"));
            System.out.println();
            System.out.println("INDEXES ON customer");
            Table.print(connection, Inspect.INDEXES);
            System.out.println();
            System.out.println("  explain select * from customer where email = 'customer5@example.com';  (with enable_seqscan off)");
            statement.execute("set enable_seqscan = off");
            Table.print(connection, "explain (costs off) select * from customer where email = 'customer5@example.com'");
        }
        System.out.println();
        System.out.println("  The index is left in place for ./inspect. Fix: delete the duplicate, drop index concurrently, build it again.");
        System.out.println();
        System.out.println("RESULT: INVALID INDEX. the failed build left customer_email_key behind with valid = false: it exists, "
                + "the planner ignores it, and IF NOT EXISTS skips it.");
    }

    private static String run(Statement statement, String sql) {
        try {
            statement.execute(sql);
            SQLWarningText warning = SQLWarningText.of(statement);
            statement.clearWarnings();
            return "ok" + warning;
        } catch (SQLException e) {
            return "ERROR " + e.getSQLState() + ": " + e.getMessage().lines().findFirst().orElse("").replace("ERROR: ", "");
        }
    }

    /** "  (NOTICE: ...)" when the last statement printed a notice, otherwise empty. */
    private record SQLWarningText(String text) {

        static SQLWarningText of(Statement statement) throws SQLException {
            return new SQLWarningText(statement.getWarnings() == null ? "" : " (NOTICE: " + statement.getWarnings().getMessage() + ")");
        }

        @Override
        public String toString() {
            return text;
        }
    }

    // ---------------------------------------------------------------------------------------------

    /** Starts a release just to run its migrations, then stops it. */
    private static void startAndStop(Plan plan, int release, Db db) {
        try (Pod ignored = Pod.start(plan.release(release), db)) {
            System.out.println("  v" + release + " starts. Flyway applies V" + release + ".");
        }
    }

    private static void loadCustomers(Db db, int rows) throws SQLException {
        try (Connection connection = db.connect("load");
             PreparedStatement insert = connection.prepareStatement(
                     "insert into customer (name, email) select 'Customer ' || g, 'customer' || g || '@example.com' from generate_series(1, ?) g")) {
            insert.setInt(1, rows);
            insert.executeUpdate();
        }
        System.out.println("  " + rows + " customers loaded.");
        System.out.println();
    }

    private static void pauseForInspect(Options options) throws InterruptedException {
        if (options.pauseSeconds() > 0) {
            System.out.println();
            System.out.println("Paused for " + options.pauseSeconds() + " seconds. Run ./inspect in a second terminal now.");
            Thread.sleep(options.pauseSeconds() * 1000L);
        }
    }

    static boolean isUp(Db db) {
        try (Connection ignored = db.connect("check")) {
            return true;
        } catch (SQLException e) {
            System.out.println();
            System.out.println("Cannot reach Postgres at " + db.url());
            System.out.println("Start it first, from this folder:");
            System.out.println();
            System.out.println("    docker compose up -d");
            System.out.println();
            System.out.println("(" + e.getMessage().lines().findFirst().orElse("") + ")");
            return false;
        }
    }

    private static Options parse(String[] args) {
        String scenario = "rename";
        int requests = 50;
        Integer rows = null;
        int batchSize = 1000;
        int pause = 0;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = scenario(value(args, ++i, arg));
                case "--requests" -> requests = number(value(args, ++i, arg), arg, 3, 1000);
                case "--rows" -> rows = number(value(args, ++i, arg), arg, 1, 1_000_000);
                case "--batch-size" -> batchSize = number(value(args, ++i, arg), arg, 1, 100_000);
                case "--pause" -> pause = 30;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        int defaultRows = scenario.equals("backfill") ? 10_000 : 1000;
        return new Options(scenario, requests, rows == null ? defaultRows : rows, batchSize, pause);
    }

    private static String scenario(String value) {
        List<String> scenarios = List.of("rename", "expand-contract", "backfill", "lock-queue", "index", "invalid-index");
        if (!scenarios.contains(value)) {
            throw new IllegalArgumentException("Unknown scenario: " + value + ". Choose one of " + String.join(", ", scenarios));
        }
        return value;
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
        System.out.println("  --scenario <name>   which change to deploy (default: rename)");
        System.out.println("      rename            Task 1: v2 renames a column while v1 is still serving");
        System.out.println("      expand-contract   Task 2: the same rename over four deploys, v1 to v5");
        System.out.println("      backfill          Task 3: fill a new column while the app writes to the table");
        System.out.println("      lock-queue        Task 4: a migration waits for a lock, and everyone queues behind it");
        System.out.println("      index             Task 5: add an index while the app inserts rows");
        System.out.println("      invalid-index     Task 5: what a failed CREATE INDEX CONCURRENTLY leaves behind");
        System.out.println("  --requests <n>      requests each version gets in a deploy window (default: 50)");
        System.out.println("  --rows <n>          customers in the table (default: 1000; backfill: 10000)");
        System.out.println("  --batch-size <n>    rows per backfill batch (default: 1000)");
        System.out.println("  --pause             hold the interesting moment for 30 seconds, so you can run ./inspect");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario expand-contract");
        System.out.println("  ./demo --scenario lock-queue --pause");
    }

    private Demo() {
    }
}
