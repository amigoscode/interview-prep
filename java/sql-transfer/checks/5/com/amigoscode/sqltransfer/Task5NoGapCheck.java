package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 5: One-Statement Transfer, two sessions scripted with TwoSessions. Run with: ./mvnw test -Dcheck=5
 * Uses the Task 1 helpers naiveSteps and writeBalance.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class Task5NoGapCheck {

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

    /** No FOR UPDATE anywhere, still a deadlock: a plain UPDATE holds its row lock until commit. */
    @Test
    void plainUpdatesInOppositeOrderDeadlockToo() throws Exception {
        TwoSessions.run(db, (s1, s2) -> {
            s1.step(c -> Transfers.writeBalance(c, "A", new BigDecimal("90.00")));
            s2.step(c -> Transfers.writeBalance(c, "B", new BigDecimal("10.00")));

            Future<?> s1WantsB = s1.stepAsync(c -> Transfers.writeBalance(c, "B", new BigDecimal("10.00")));
            Future<?> s2WantsA = s2.stepAsync(c -> Transfers.writeBalance(c, "A", new BigDecimal("90.00")));

            assertThat(CheckFutures.failures(s1WantsB, s2WantsA)).as("two UPDATEs in opposite order must deadlock").isGreaterThanOrEqualTo(1);
        });
    }
}
