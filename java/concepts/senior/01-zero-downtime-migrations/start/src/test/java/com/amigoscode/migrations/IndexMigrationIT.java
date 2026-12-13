package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.migrations.deploy.Pod;
import com.amigoscode.migrations.deploy.Probe;
import com.amigoscode.migrations.deploy.Rollout;
import com.amigoscode.migrations.release.Plan;
import com.amigoscode.migrations.support.PostgresTest;
import java.sql.Connection;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Task 5, your fix. v2 of the index plan starts and runs V2__index_customer_email.sql through Spring
 * Boot's Flyway, with your application.properties, while an old transaction has an uncommitted INSERT
 * open. Then the app inserts a customer. Runs once; each check reads one part of the result.
 */
@Tag("task5")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class IndexMigrationIT extends PostgresTest {

    private static final Duration SAFETY_NET = Duration.ofSeconds(20);

    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private boolean writerBlocked;
    private List<Integer> writerBlockedBy = List.of();
    private boolean finished;
    private List<Integer> stillWaitingFor = List.of();
    private Throwable startFailure;
    private String indexValid;

    @BeforeAll
    void startV2WhileTheAppWrites() throws Exception {
        resetDatabase();
        try (Pod v1 = Pod.start(Plan.INDEX.release(1), DB)) {
            v1.create("Ada Lovelace", "ada@example.com");
        }
        execute("insert into customer (name, email) select 'Customer ' || g, 'customer' || g || '@example.com' from generate_series(1, 1000) g");

        try (Connection holder = connect("long-transaction"); Connection writer = connect("app-v1")) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.executeUpdate("insert into customer (name, email) values ('Slow Request', 'slow@example.com')");
            }
            CompletableFuture<Pod> v2 = CompletableFuture.supplyAsync(() -> Pod.start(Plan.INDEX.release(2), DB), threads);
            Probe.waitUntil(() -> v2.isDone() || !Probe.waitingForALock(DB, "app-v2").isEmpty(), SAFETY_NET);

            int writerPid = Probe.pid(writer);
            Future<?> insert = threads.submit(() -> {
                try (Statement statement = writer.createStatement()) {
                    statement.executeUpdate("insert into customer (name, email) values ('New Customer', 'new@example.com')");
                }
                return null;
            });
            Probe.waitUntil(() -> insert.isDone() || !Probe.blockedBy(DB, writerPid).isEmpty(), SAFETY_NET);
            writerBlocked = !insert.isDone();
            writerBlockedBy = Probe.blockedBy(DB, writerPid);

            holder.commit();
            finished = Probe.waitUntil(v2::isDone, SAFETY_NET);
            if (!finished) {
                List<Integer> waiting = Probe.waitingForALock(DB, "app-v2");
                stillWaitingFor = waiting.isEmpty() ? List.of() : Probe.blockedBy(DB, waiting.getFirst());
                Probe.terminate(DB, "app-v2");
            }
            try {
                v2.get(60, TimeUnit.SECONDS).close();
            } catch (ExecutionException e) {
                startFailure = e.getCause();
            }
            insert.get(60, TimeUnit.SECONDS);
        }
        indexValid = text("select indisvalid::text from pg_index where indexrelid = to_regclass('customer_email_idx')");
    }

    @AfterAll
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    @DisplayName("Your V2 index migration lets the app's INSERT through while the index is being built")
    void writersAreNotBlocked() {
        assertThat(writerBlocked).as("the app's INSERT waited for pid " + writerBlockedBy + ", the index build").isFalse();
    }

    @Test
    @DisplayName("Once the old transaction commits, the migration finishes, v2 starts, and customer_email_idx is valid")
    void migrationFinishesWithAValidIndex() {
        assertThat(finished)
                .as("the migration finished after the old transaction committed. It was still waiting, now for pid "
                        + stillWaitingFor + ". Which session is that, and why is it in a transaction?")
                .isTrue();
        assertThat(startFailure == null ? null : Rollout.rootMessage(startFailure)).as("v2 failed to start").isNull();
        assertThat(indexValid).as("customer_email_idx is valid").isEqualTo("true");
    }
}
