package com.amigoscode.migrations;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.migrations.deploy.Pod;
import com.amigoscode.migrations.deploy.Probe;
import com.amigoscode.migrations.deploy.Rollout;
import com.amigoscode.migrations.release.LockTimeoutRetry;
import com.amigoscode.migrations.release.Plan;
import com.amigoscode.migrations.support.PostgresTest;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

/**
 * Task 4, your fix. v2 of the lock-queue plan starts and runs V2__add_loyalty_points.sql while an old
 * transaction has the customer table open. The test's listener plays the old transaction finishing: it
 * ends it right after the first failed attempt. Runs once; each check reads one part of the result.
 */
@Tag("task4")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class LockTimeoutRetryIT extends PostgresTest {

    private static final Duration SAFETY_NET = Duration.ofSeconds(20);

    // Not the common ForkJoinPool: its threads do not see the classes when run through ./check (exec:java).
    private final ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
    private final List<Throwable> failedAttempts = new CopyOnWriteArrayList<>();
    private boolean stillWaiting;
    private Throwable startFailure;
    private List<String> history = List.of();

    @BeforeAll
    void startV2WhileATransactionHoldsTheTable() throws Exception {
        resetDatabase();
        try (Pod v1 = Pod.start(Plan.LOCK_QUEUE.release(1), DB)) {
            v1.create("Ada Lovelace", "ada@example.com");
        }
        try (Connection holder = connect("long-transaction")) {
            holder.setAutoCommit(false);
            try (Statement statement = holder.createStatement()) {
                statement.executeQuery("select count(*) from customer").close();
            }
            LockTimeoutRetry.Listener endTheOldTransaction = (failedAttempt, failure) -> {
                failedAttempts.add(failure);
                if (failedAttempt == 1) {
                    rollback(holder);
                }
            };
            CompletableFuture<Pod> v2 = CompletableFuture.supplyAsync(
                    () -> Pod.start(Plan.LOCK_QUEUE.release(2), DB, Map.of("endTheOldTransaction", endTheOldTransaction)),
                    threads);
            stillWaiting = !Probe.waitUntil(() -> v2.isDone() || !failedAttempts.isEmpty(), SAFETY_NET);
            if (stillWaiting) {
                holder.rollback();
            }
            try {
                v2.get(60, TimeUnit.SECONDS).close();
            } catch (ExecutionException e) {
                startFailure = e.getCause();
            }
            holder.rollback();
        }
        history = Rollout.appliedMigrations(DB);
    }

    @AfterAll
    void stopThreads() {
        threads.shutdownNow();
    }

    @Test
    @DisplayName("Your V2 migration gives up with lock_not_available (55P03) while an old transaction has the table open, instead of waiting")
    void givesUpOnLockTimeout() {
        assertThat(stillWaiting)
                .as(SAFETY_NET.toSeconds() + " seconds after it started, the migration was still waiting for its lock, and every query on customer behind it")
                .isFalse();
        Throwable firstFailure = !failedAttempts.isEmpty() ? failedAttempts.getFirst() : startFailure;
        assertThat(firstFailure).as("the first attempt's failure").isNotNull();
        assertThat(LockTimeoutRetry.isLockTimeout(firstFailure)).as("SQLSTATE 55P03 in: " + Rollout.rootMessage(firstFailure)).isTrue();
    }

    @Test
    @DisplayName("LockTimeoutRetry tries again: attempt 1 times out, the old transaction ends, attempt 2 applies V2 and v2 starts")
    void retriesAndSucceeds() {
        assertThat(startFailure == null ? null : Rollout.rootMessage(startFailure)).as("v2 failed to start").isNull();
        assertThat(failedAttempts).as("attempts that timed out before the one that worked").hasSize(1);
        assertThat(history).as("Flyway history").containsExactly("V1 create customer", "V2 add loyalty points");
    }

    private static void rollback(Connection connection) {
        try {
            connection.rollback();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }
}
