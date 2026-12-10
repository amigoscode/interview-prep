package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Task 2: Reproduce the Lost Update. Run with: ./mvnw test -Dcheck=2
 * Two sessions scripted with TwoSessions, using the Task 1 helpers readBalance and writeBalance.
 */
@Timeout(value = 30, unit = TimeUnit.SECONDS)
class Task2LostUpdateCheck {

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

    /** Both sessions read 100; session 2 overwrites session 1's write, and B receives both credits. */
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

    /** Same script at REPEATABLE READ: session 2's write fails with SQLSTATE 40001 and nothing is lost. */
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
}
