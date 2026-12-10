package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 4: Optimistic Locking, two sessions scripted with TwoSessions. Run with: ./mvnw test -Dcheck=4
 * Uses readVersioned, writeIfVersion and the Transfers(db, maxOptimisticAttempts) constructor.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class Task4VersionConflictCheck {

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

    /** Both sessions read version 0. Session 1's conditional update wins; session 2's matches 0 rows. */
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
     * Session 1 has moved A from version 0 to 1 but not committed. transferOptimistic's
     * UPDATE ... WHERE version = 0 waits on the row lock, matches 0 rows after the commit, and retries.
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
}
