package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Two sessions, scripted step by step. Each test is named after what it shows. These are the
 * answers to "which isolation level fixes your transfer" and "pessimistic or optimistic",
 * seen rather than recited.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class AnomaliesTest {

    Database db;
    Transfers transfers;

    @BeforeEach
    void setUp() {
        db = new Database();
        db.createAccount("A", new BigDecimal("100.00"));
        db.createAccount("B", new BigDecimal("0.00"));
        transfers = new Transfers(db);
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    /**
     * Story 2. Both sessions read 100. Session 1 writes 80 and commits. Session 2, still
     * believing the balance is 100, writes 70 and commits. The 20 that session 1 moved has
     * vanished from A, yet B received both amounts: money was created. READ COMMITTED allows
     * this because each statement sees the latest commit, but nothing ties session 2's read
     * to its write.
     */
    @Test
    void naiveTransferLosesAnUpdateUnderReadCommitted() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            AtomicReference<BigDecimal> seen1 = new AtomicReference<>();
            AtomicReference<BigDecimal> seen2 = new AtomicReference<>();
            s1.step(c -> seen1.set(Transfers.readBalance(c, "A")));
            s2.step(c -> seen2.set(Transfers.readBalance(c, "A")));
            assertThat(seen1.get()).isEqualByComparingTo("100.00");
            assertThat(seen2.get()).isEqualByComparingTo("100.00");

            s1.step(c -> { Transfers.writeBalance(c, "A", seen1.get().subtract(new BigDecimal("20"))); Transfers.writeBalance(c, "B", Transfers.readBalance(c, "B").add(new BigDecimal("20"))); c.commit(); });
            s2.step(c -> { Transfers.writeBalance(c, "A", seen2.get().subtract(new BigDecimal("30"))); Transfers.writeBalance(c, "B", Transfers.readBalance(c, "B").add(new BigDecimal("30"))); c.commit(); });
        });

        assertThat(db.balance("A")).isEqualByComparingTo("70.00");   // should be 50
        assertThat(db.balance("B")).isEqualByComparingTo("50.00");   // B got both: 20 created from nothing
    }

    /**
     * Story 3. Session 1 takes the row lock with FOR UPDATE. Session 2's FOR UPDATE blocks
     * until session 1 commits, then reads 80, not 100, and the arithmetic is right.
     */
    @Test
    void forUpdateMakesTheSecondReaderWaitAndSeeTheCommittedValue() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> assertThat(Transfers.lockAndRead(c, "A")).isEqualByComparingTo("100.00"));

            AtomicReference<BigDecimal> seen2 = new AtomicReference<>();
            Future<?> blocked = s2.stepAsync(c -> seen2.set(Transfers.lockAndRead(c, "A")));
            Thread.sleep(300);
            assertThat(blocked.isDone()).as("session 2 must be waiting on the row lock").isFalse();

            s1.step(c -> { Transfers.writeBalance(c, "A", new BigDecimal("80.00")); c.commit(); });
            blocked.get(10, TimeUnit.SECONDS);
            assertThat(seen2.get()).isEqualByComparingTo("80.00");

            s2.step(c -> { Transfers.writeBalance(c, "A", seen2.get().subtract(new BigDecimal("30"))); c.commit(); });
        });

        assertThat(db.balance("A")).isEqualByComparingTo("50.00");
    }

    /**
     * Story 3, the other half. Locks taken in opposite orders: session 1 holds A and wants B,
     * session 2 holds B and wants A. Neither can proceed. The database ends it by failing one
     * of them (H2 raises a deadlock or lock-timeout error; Postgres reports "deadlock detected"
     * within a second). Id-ordered locking prevents this from ever arising.
     */
    @Test
    void oppositeLockOrderDeadlocksAndTheDatabaseKillsOneSession() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> Transfers.lockAndRead(c, "A"));
            s2.step(c -> Transfers.lockAndRead(c, "B"));

            Future<?> s1WantsB = s1.stepAsync(c -> Transfers.lockAndRead(c, "B"));
            Future<?> s2WantsA = s2.stepAsync(c -> Transfers.lockAndRead(c, "A"));

            assertThat(failures(s1WantsB, s2WantsA)).as("the database must break the cycle by failing at least one side").isGreaterThanOrEqualTo(1);
        });
    }

    /**
     * README lesson 1. No FOR UPDATE anywhere, still a deadlock: a plain UPDATE takes the row
     * lock and holds it until commit. This is why the optimistic and one-statement variants also
     * write their two rows in id order.
     */
    @Test
    void plainUpdatesInOppositeOrderDeadlockToo() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> Transfers.writeBalance(c, "A", new BigDecimal("90.00")));
            s2.step(c -> Transfers.writeBalance(c, "B", new BigDecimal("10.00")));

            Future<?> s1WantsB = s1.stepAsync(c -> Transfers.writeBalance(c, "B", new BigDecimal("10.00")));
            Future<?> s2WantsA = s2.stepAsync(c -> Transfers.writeBalance(c, "A", new BigDecimal("90.00")));

            assertThat(failures(s1WantsB, s2WantsA)).as("two UPDATEs in opposite order must deadlock").isGreaterThanOrEqualTo(1);
        });
    }

    /**
     * The answer to "which isolation level fixes it". Same script as the lost update, but at
     * REPEATABLE READ: session 2's write targets a row that changed after its snapshot, so the
     * database refuses it with SQLSTATE 40001 (Postgres: "could not serialize access due to
     * concurrent update"). Nothing is lost; the application must retry the whole transaction.
     */
    @Test
    void repeatableReadTurnsTheLostUpdateIntoASerializationError() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            AtomicReference<BigDecimal> seen1 = new AtomicReference<>();
            AtomicReference<BigDecimal> seen2 = new AtomicReference<>();
            s1.step(c -> { c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); seen1.set(Transfers.readBalance(c, "A")); });
            s2.step(c -> { c.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ); seen2.set(Transfers.readBalance(c, "A")); });

            s1.step(c -> { Transfers.writeBalance(c, "A", seen1.get().subtract(new BigDecimal("20"))); c.commit(); });

            assertThatThrownBy(() -> s2.step(c -> Transfers.writeBalance(c, "A", seen2.get().subtract(new BigDecimal("30")))))
                .isInstanceOf(ExecutionException.class)
                .cause().isInstanceOfSatisfying(SQLException.class, e -> assertThat(e.getSQLState()).isEqualTo("40001"));
        });

        assertThat(db.balance("A")).isEqualByComparingTo("80.00");
    }

    private static int failures(Future<?>... futures) throws Exception {
        int failures = 0;
        for (Future<?> f : futures) {
            try {
                f.get(20, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                assertThat(e.getCause()).isInstanceOf(SQLException.class);
                failures++;
            }
        }
        return failures;
    }

    /**
     * Story 4. Both sessions read version 0. Session 1's conditional update matches and
     * commits (version becomes 1). Session 2's conditional update matches 0 rows: its read is
     * stale, so it rolls back and retries from the top, now seeing 80.
     */
    @Test
    void optimisticVersionCheckRejectsTheStaleWriterWhoThenRetries() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            AtomicReference<Transfers.Versioned> v1 = new AtomicReference<>();
            AtomicReference<Transfers.Versioned> v2 = new AtomicReference<>();
            s1.step(c -> v1.set(Transfers.readVersioned(c, "A")));
            s2.step(c -> v2.set(Transfers.readVersioned(c, "A")));
            assertThat(v1.get().version()).isZero();
            assertThat(v2.get().version()).isZero();

            s1.step(c -> {
                assertThat(Transfers.writeIfVersion(c, "A", new BigDecimal("80.00"), v1.get().version())).isTrue();
                c.commit();
            });
            s2.step(c -> {
                assertThat(Transfers.writeIfVersion(c, "A", new BigDecimal("70.00"), v2.get().version()))
                    .as("stale version must not win").isFalse();
                c.rollback();
            });
        });
        assertThat(db.balance("A")).isEqualByComparingTo("80.00");
    }

    /**
     * Story 4, the full method under a real conflict. Session 1 is a competing writer: it has
     * moved A from version 0 to 1 but not committed. transferOptimistic reads version 0, and its
     * UPDATE ... WHERE version = 0 waits on session 1's row lock. When session 1 commits, the
     * waiting UPDATE re-checks the WHERE, matches 0 rows, and the method retries from the top.
     */
    @Test
    void optimisticTransferRetriesAfterARealConflictAndLandsOnTheRightBalance() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> assertThat(Transfers.writeIfVersion(c, "A", new BigDecimal("80.00"), 0)).isTrue());

            Future<?> transfer = CompletableFuture.runAsync(() -> transfers.transferOptimistic("A", "B", new BigDecimal("30.00")));
            Thread.sleep(300);
            assertThat(transfer.isDone()).as("the conditional UPDATE waits for session 1's row lock").isFalse();

            s1.step(c -> c.commit());
            transfer.get(10, TimeUnit.SECONDS);
        });

        assertThat(db.balance("A")).isEqualByComparingTo("50.00");   // 100 - 20 - 30, nothing lost
        assertThat(db.balance("B")).isEqualByComparingTo("30.00");
    }

    /** Same conflict with a budget of one attempt: the retry is bounded and the failure leaves no trace. */
    @Test
    void optimisticTransferGivesUpAfterItsLastAttempt() throws Exception {
        Transfers oneAttempt = new Transfers(db, 1);
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> assertThat(Transfers.writeIfVersion(c, "A", new BigDecimal("80.00"), 0)).isTrue());

            Future<?> transfer = CompletableFuture.runAsync(() -> oneAttempt.transferOptimistic("A", "B", new BigDecimal("30.00")));
            Thread.sleep(300);
            assertThat(transfer.isDone()).as("the conditional UPDATE waits for session 1's row lock").isFalse();

            s1.step(c -> c.commit());
            assertThatThrownBy(() -> transfer.get(10, TimeUnit.SECONDS))
                .cause().isInstanceOf(IllegalStateException.class).hasMessageContaining("gave up after 1");
        });

        assertThat(db.balance("A")).isEqualByComparingTo("80.00");   // only session 1's write
        assertThat(db.balance("B")).isEqualByComparingTo("0.00");
    }

    /**
     * Story 5. The check lives inside the UPDATE, so there is no gap for anyone to enter.
     * Session 1 has spent 60 of A's 100 but not committed. transferOneStatement's debit waits on
     * the row lock, then re-evaluates "balance >= 60" against the committed 40 and refuses.
     */
    @Test
    void oneStatementTransferHasNoGapToExploit() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> Transfers.naiveSteps(c, "A", "B", new BigDecimal("60.00"))); // uncommitted: A=40 pending

            Future<?> second = CompletableFuture.runAsync(() -> transfers.transferOneStatement("A", "B", new BigDecimal("60.00")));
            Thread.sleep(300);
            assertThat(second.isDone()).as("the debit waits for session 1's row lock").isFalse();

            s1.step(c -> c.commit());
            assertThatThrownBy(() -> second.get(10, TimeUnit.SECONDS))
                .as("A only had 40 left once session 1 committed")
                .cause().isInstanceOf(InsufficientFundsException.class);
        });
        assertThat(db.balance("A")).isEqualByComparingTo("40.00");
        assertThat(db.balance("B")).isEqualByComparingTo("60.00");
    }
}
