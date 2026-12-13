package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.migrations.backfill.Backfill;
import com.amigoscode.migrations.deploy.Probe;
import com.amigoscode.migrations.support.PauseAt;
import com.amigoscode.migrations.support.PostgresTest;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 3. Backfill runs against 1,000 customers that have a name and no full_name yet. */
@Tag("task3")
class BackfillIT extends PostgresTest {

    private static final int ROWS = 1000;
    private static final int BATCH_SIZE = 100;
    private static final Duration SAFETY_NET = Duration.ofSeconds(30);

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();

    @BeforeEach
    void customersWithoutAFullName() throws Exception {
        resetDatabase();
        execute("create table customer (id bigserial primary key, name text not null, email text not null, full_name text)");
        execute("insert into customer (name, email) select 'Customer ' || g, 'customer' || g || '@example.com' from generate_series(1, " + ROWS + ") g");
    }

    private PauseAt pause;

    @AfterEach
    void letTheBackfillFinish() {
        if (pause != null) {
            pause.release();
        }
        threads.shutdownNow();
    }

    @Test
    @DisplayName("Batches of 100: while batch 3 is still open, other sessions already see batches 1 and 2 committed (200 rows)")
    void commitsAfterEveryBatch() throws Exception {
        pause = new PauseAt(3);
        try (Connection backfill = connect("backfill")) {
            Future<Backfill.Result> run = threads.submit(() -> Backfill.run(backfill, BATCH_SIZE, pause));
            Probe.waitUntil(() -> pause.reached() || run.isDone(), SAFETY_NET);
            boolean pausedInBatch3 = pause.reached();
            long visible = count("select count(*) from customer where full_name is not null");
            pause.release();
            Backfill.Result result = run.get(60, TimeUnit.SECONDS);

            assertThat(pausedInBatch3).as("the backfill reached batch 3. It ran " + pause.batchesSeen() + " batch(es) in total").isTrue();
            assertThat(visible).as("rows other sessions see filled while batch 3 is open").isEqualTo(200);
            assertThat(result.batches()).as("batches for 1,000 rows").isEqualTo(10);
        }
    }

    @Test
    @DisplayName("While the backfill is paused in batch 1, the app can still update a customer the backfill has not reached yet")
    void writersAreNotBlocked() throws Exception {
        pause = new PauseAt(1);
        try (Connection backfill = connect("backfill"); Connection writer = connect("app-v2")) {
            Future<Backfill.Result> run = threads.submit(() -> Backfill.run(backfill, BATCH_SIZE, pause));
            Probe.waitUntil(() -> pause.reached() || run.isDone(), SAFETY_NET);
            assertThat(pause.reached()).as("the backfill paused in batch 1").isTrue();

            int writerPid = Probe.pid(writer);
            Future<Integer> update = threads.submit(() -> {
                try (Statement statement = writer.createStatement()) {
                    return statement.executeUpdate("update customer set email = 'new@example.com' where id = " + ROWS);
                }
            });
            Probe.waitUntil(() -> update.isDone() || !Probe.blockedBy(DB, writerPid).isEmpty(), SAFETY_NET);
            boolean blocked = !update.isDone();
            List<Integer> blockers = Probe.blockedBy(DB, writerPid);
            pause.release();
            update.get(60, TimeUnit.SECONDS);
            run.get(60, TimeUnit.SECONDS);

            assertThat(blocked)
                    .as("the UPDATE of customer " + ROWS + " waited for pid " + blockers + " (the backfill) while it was paused in batch 1")
                    .isFalse();
        }
    }

    @Test
    @DisplayName("Every customer ends up with a full_name, and a full_name a newer version already wrote is kept")
    void fillsEveryRowAndKeepsNewerValues() throws Exception {
        execute("update customer set full_name = 'Written By v2' where id = 500");
        try (Connection backfill = connect("backfill")) {
            Backfill.run(backfill, BATCH_SIZE, Backfill.Listener.NONE);
        }
        assertThat(count("select count(*) from customer where full_name is null")).as("customers without a full_name").isZero();
        assertThat(text("select full_name from customer where id = 1")).as("customer 1").isEqualTo("Customer 1");
        assertThat(text("select full_name from customer where id = 500")).as("customer 500, written by v2").isEqualTo("Written By v2");
    }

    @Test
    @DisplayName("Running the backfill a second time changes nothing, so it is safe to run again after a crash")
    void secondRunIsANoOp() throws Exception {
        try (Connection backfill = connect("backfill")) {
            Backfill.run(backfill, BATCH_SIZE, Backfill.Listener.NONE);
            Backfill.Result again = Backfill.run(backfill, BATCH_SIZE, Backfill.Listener.NONE);
            assertThat(again.rows()).as("rows changed by the second run").isZero();
        }
    }
}
