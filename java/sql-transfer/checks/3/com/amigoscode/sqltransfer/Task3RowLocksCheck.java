package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 3: Pessimistic Locking, two sessions scripted with TwoSessions. Run with: ./mvnw test -Dcheck=3
 * Uses the Task 1 helper writeBalance and the Task 3 helper lockAndRead.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class Task3RowLocksCheck {

    Database db;

    @BeforeEach
    void setUp() {
        db = new Database();
        db.createAccount("A", new BigDecimal("100.00"));
        db.createAccount("B", new BigDecimal("0.00"));
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    /** Session 2's FOR UPDATE waits until session 1 commits, then reads 80, not 100. */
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

    /** Session 1 holds A and wants B, session 2 holds B and wants A: the database fails at least one. */
    @Test
    void oppositeLockOrderDeadlocksAndTheDatabaseKillsOneSession() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> Transfers.lockAndRead(c, "A"));
            s2.step(c -> Transfers.lockAndRead(c, "B"));

            Future<?> s1WantsB = s1.stepAsync(c -> Transfers.lockAndRead(c, "B"));
            Future<?> s2WantsA = s2.stepAsync(c -> Transfers.lockAndRead(c, "A"));

            assertThat(CheckFutures.failures(s1WantsB, s2WantsA)).as("the database must break the cycle by failing at least one side").isGreaterThanOrEqualTo(1);
        });
    }
}
