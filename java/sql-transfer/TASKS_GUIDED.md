# Guided Tasks — SQL Transfer

The same five tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/sql-transfer` branch, in the order you build
it. Type it rather than paste it if you can: the point is to understand each line well enough to
explain it in an interview. Budget **about two hours** for all five tasks.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/sql-transfer
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the database is wired up. The other is the disabled starter test for Task 1.

**Where things go.** All production code goes in `src/main/java/com/amigoscode/sqltransfer/Transfers.java`.
All tests go in `src/test/java/com/amigoscode/sqltransfer/`, next to `TwoSessions.java`, so they can
use it. When a step says "add to the class", paste the code inside the class, before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total.

---

## Task 1: The Naive Transfer (25 min)

**The idea:** one transaction that reads the sender's balance, checks it, debits the sender, credits
the receiver and commits. If anything fails, roll back so neither side changes.

### Step 1: imports

At the top of `Transfers.java`, below `import java.math.BigDecimal;`:

```java
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
```

### Step 2: three small SQL helpers

Add to the class:

```java
    public static BigDecimal readBalance(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select balance from accounts where id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("no such account: " + id);
                return rs.getBigDecimal(1);
            }
        }
    }

    public static void writeBalance(Connection c, String id, BigDecimal balance) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("update accounts set balance = ? where id = ?")) {
            ps.setBigDecimal(1, balance);
            ps.setString(2, id);
            ps.executeUpdate();
        }
    }

    /**
     * A transfer to the same account is rejected up front. Every variant reads "from" and "to"
     * as two rows; when they are the same row, the second write overwrites the first, and the
     * pessimistic version used to turn A -> A of 30 into A + 30.
     */
    private static void validate(String fromId, String toId, BigDecimal amount) {
        if (fromId == null || toId == null) throw new IllegalArgumentException("account ids are required");
        if (fromId.equals(toId)) throw new IllegalArgumentException("cannot transfer to the same account: " + fromId);
        if (amount == null || amount.signum() <= 0) throw new IllegalArgumentException("amount must be positive");
    }
```

- `readBalance` and `writeBalance` are `public static` and take a `Connection`. Later tasks call
  them from tests, one statement at a time, inside a scripted session. That is how you will make
  a race happen on demand.
- `validate` runs before any SQL. A negative amount would turn "A pays B" into "B pays A" and skip
  the balance check. A transfer to the same account reads one row as both sides, and in Task 3 that
  would create money. Reject both at the door.

### Step 3: the transfer

Replace the `transferNaive` stub with:

```java
    /** Story 1: read, check, debit, credit, commit. Correct alone, wrong under concurrency. */
    public void transferNaive(String fromId, String toId, BigDecimal amount) {
        validate(fromId, toId, amount);
        try (Connection c = db.connect()) {
            try {
                naiveSteps(c, fromId, toId, amount);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    /** The steps as separate methods so the interleaving tests can run them one by one. */
    public static void naiveSteps(Connection c, String fromId, String toId, BigDecimal amount) throws SQLException {
        BigDecimal balance = readBalance(c, fromId);
        if (balance.compareTo(amount) < 0) throw new InsufficientFundsException(fromId);
        writeBalance(c, fromId, balance.subtract(amount));
        writeBalance(c, toId, readBalance(c, toId).add(amount));
    }
```

Three things to notice:

- `db.connect()` gives a session with **autocommit off**. Nothing is saved until `c.commit()`.
- Any exception rolls back, then rethrows. The receiver's row is the one checked last, so if it does
  not exist the sender has **already been debited** inside the transaction. The rollback undoes it.
- `naiveSteps` is a separate `public static` method for the same reason as the helpers: Task 5 runs
  it inside a scripted session.

### Step 4: the tests

Replace the whole of `TransfersTest.java` with:

```java
package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Single-session behaviour of every variant. The anomalies are in AnomaliesTest. */
class TransfersTest {

    Database db;
    Transfers transfers;

    @BeforeEach
    void setUp() {
        db = new Database();
        db.createAccount("A", new BigDecimal("100.00"));
        db.createAccount("B", new BigDecimal("50.00"));
        transfers = new Transfers(db);
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    @Nested
    class Story1Naive {
        @Test void movesMoney() {
            transfers.transferNaive("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            assertThat(db.balance("B")).isEqualByComparingTo("80.00");
        }
        @Test void insufficientFundsRollsBackEverything() {
            assertThatThrownBy(() -> transfers.transferNaive("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
        @Test void unknownAccountRollsBack() {
            assertThatThrownBy(() -> transfers.transferNaive("A", "X", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
        }
    }

    /** The input rules every variant must share. Each row is one variant. */
    enum Variant {
        NAIVE;

        void transfer(Transfers t, String from, String to, BigDecimal amount) {
            switch (this) {
                case NAIVE -> t.transferNaive(from, to, amount);
            }
        }
    }

    @Nested
    class EveryVariant {

        void assertUntouched() {
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }

        /** Same row as "from" and "to": the second write would overwrite the first. */
        @ParameterizedTest @EnumSource(Variant.class)
        void transferToTheSameAccountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "A", new BigDecimal("30.00")))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("same account");
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void zeroAmountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "B", BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
            assertUntouched();
        }

        /** A negative amount would turn A -> B into B -> A and skip the balance check. */
        @ParameterizedTest @EnumSource(Variant.class)
        void negativeAmountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "B", new BigDecimal("-30.00"))).isInstanceOf(IllegalArgumentException.class);
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void nullAmountIsRejected(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "B", null)).isInstanceOf(IllegalArgumentException.class);
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void unknownSenderIsReportedAsUnknownNotAsInsufficientFunds(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "X", "B", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no such account: X");
            assertUntouched();
        }

        /** The receiver's row is the one missing, so for some variants the debit already ran: it must roll back. */
        @ParameterizedTest @EnumSource(Variant.class)
        void unknownReceiverRollsBackTheDebit(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "A", "X", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("no such account: X");
            assertUntouched();
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void transferOfTheWholeBalanceIsAllowed(Variant v) {
            v.transfer(transfers, "B", "A", new BigDecimal("50.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("150.00");
            assertThat(db.balance("B")).isEqualByComparingTo("0.00");
        }

        @ParameterizedTest @EnumSource(Variant.class)
        void oneCentMoreThanTheBalanceIsRefused(Variant v) {
            assertThatThrownBy(() -> v.transfer(transfers, "B", "A", new BigDecimal("50.01")))
                .isInstanceOf(InsufficientFundsException.class);
            assertUntouched();
        }
    }
}
```

`Story1Naive` is the happy path and the two rollbacks. `EveryVariant` is the input rules, written
once: it runs every test once per entry in the `Variant` enum. Today the enum has one entry. Each
later task adds one constant and one `case` line, and gets eight more checks for free.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.316 s -- in com.amigoscode.sqltransfer.TransfersTest$EveryVariant
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.019 s -- in com.amigoscode.sqltransfer.TransfersTest$Story1Naive
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.343 s -- in com.amigoscode.sqltransfer.TransfersTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
```

11 tests: 3 in `Story1Naive`, 8 in `EveryVariant` (8 rules × 1 variant). (The `0` line is the
outer `TransfersTest` class itself: its tests are all in the nested classes.)

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.602 s -- in com.amigoscode.sqltransfer.Task1NaiveTransferCheck
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

The same 11 as your `TransfersTest`: the 3 naive tests and the 8 input rules. The checks for Tasks 3,
4 and 5 run the same 8 rules against their own variant.

### What to take away

- A transaction makes the debit and the credit succeed or fail together. That is atomicity.
- It does **not** stop another transaction from reading the same row in between. That is Task 2.

---

## Task 2: Reproduce the Lost Update (15 min)

No new production code. You are collecting evidence.

### Step 1: the test file

Create `AnomaliesTest.java`:

```java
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
}
```

The imports cover every later task too, so you will not need to touch them again.

`TwoSessions.run(db, (s1, s2) -> ...)` opens two sessions, each on its own thread. `s1.step(...)` runs
one step on session 1 and waits for it to finish. The order of the steps is the order you write
them, every time. That is what makes a race repeatable.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.245 s -- in com.amigoscode.sqltransfer.AnomaliesTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.093 s -- in com.amigoscode.sqltransfer.TransfersTest$EveryVariant
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.015 s -- in com.amigoscode.sqltransfer.TransfersTest$Story1Naive
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.110 s -- in com.amigoscode.sqltransfer.TransfersTest
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
```

### What just happened in the first test

Account A starts at 100, B at 0. Session 1 moves 20, session 2 moves 30.

| Step | Session 1 | Session 2 | A, as committed |
|---|---|---|---|
| 1 | reads A: **100** | | 100 |
| 2 | | reads A: **100** | 100 |
| 3 | writes A = 100 − 20 = 80, B = 0 + 20 = 20, commits | | 80 |
| 4 | | writes A = 100 − 30 = **70**, B = 20 + 30 = 50, commits | 70 |

A should be 50. It is 70. Session 2 computed its new balance **in Java**, from the 100 it read in
step 2, and overwrote session 1's write. B received both credits, so 20 was created from nothing.
This anomaly is a **lost update**.

`READ COMMITTED` (the default in Postgres, and what `Database` sets) allows it: each statement sees
the latest committed data, but nothing ties session 2's read in step 2 to its write in step 4.

### What just happened in the second test

Same script, but both sessions run at `REPEATABLE READ`. At step 4 the database sees that session 2
is about to overwrite a row that changed after session 2's snapshot was taken, and refuses with
SQLSTATE **40001**. H2's message says "Deadlock detected"; Postgres says "could not serialize access
due to concurrent update". Either way nothing is lost: A stays at 80 and session 2 must retry the
whole transaction.

So "which isolation level fixes the lost update?" has a precise answer: `REPEATABLE READ` turns it
into an error your application has to retry. Tasks 3 to 5 fix it at `READ COMMITTED` instead.

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.529 s -- in com.amigoscode.sqltransfer.Task2LostUpdateCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Make it worse (optional, 5 min)

The scripted test shows one lost update. Real threads lose many. Create a throwaway test,
`NaiveUnderThreadsTest.java`:

```java
package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Throwaway: four threads, 200 naive transfers of 1 from A to B. Delete it after Task 2. */
class NaiveUnderThreadsTest {

    @Test
    void naiveTransfersFromFourThreads() throws Exception {
        Database db = new Database();
        db.createAccount("A", new BigDecimal("1000.00"));
        db.createAccount("B", new BigDecimal("1000.00"));
        Transfers transfers = new Transfers(db);

        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 4; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 50; i++) transfers.transferNaive("A", "B", BigDecimal.ONE);
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();

        System.out.println("A = " + db.balance("A") + ", B = " + db.balance("B")
            + ", total = " + db.balance("A").add(db.balance("B")) + " (should be A = 800.00, B = 1200.00, total = 2000.00)");
        db.close();
    }
}
```

```bash
./mvnw test -Dtest=NaiveUnderThreadsTest
```

```
A = 944.00, B = 1200.00, total = 2144.00 (should be A = 800.00, B = 1200.00, total = 2000.00)
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.313 s -- in com.amigoscode.sqltransfer.NaiveUnderThreadsTest
```

200 transfers of 1 should leave A at 800. A says about 940: roughly 140 debits were lost and the
total grew by the same amount. Your number will differ; it will not be 800. B is right because
every transfer locks A's row before reading B, so the B reads happen one at a time.

**Delete `NaiveUnderThreadsTest.java` before you go on.**

---

## Task 3: Pessimistic Locking (25 min)

**The idea:** make the read take a row lock. A second transfer cannot read the balance until the
first one commits, so it can never act on a stale value.

### Step 1: a locking read

Add to the class:

```java
    public static BigDecimal lockAndRead(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select balance from accounts where id = ? for update")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("no such account: " + id);
                return rs.getBigDecimal(1);
            }
        }
    }
```

The only difference from `readBalance` is `for update`. The lock is held until the transaction
commits or rolls back.

### Step 2: the transfer

Replace the `transferPessimistic` stub with:

```java
    /**
     * Story 3: lock both rows first with SELECT ... FOR UPDATE, in id order. The second
     * transaction blocks on the lock until the first commits, then reads the committed value.
     * Id order matters for the same reason as in Java: two transfers in opposite directions
     * would otherwise each hold one row and wait for the other, and the database would have to
     * kill one of them.
     */
    public void transferPessimistic(String fromId, String toId, BigDecimal amount) {
        validate(fromId, toId, amount);
        try (Connection c = db.connect()) {
            try {
                pessimisticSteps(c, fromId, toId, amount);
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    public static void pessimisticSteps(Connection c, String fromId, String toId, BigDecimal amount) throws SQLException {
        String first = fromId.compareTo(toId) < 0 ? fromId : toId;
        String second = first.equals(fromId) ? toId : fromId;
        BigDecimal firstBalance = lockAndRead(c, first);
        BigDecimal secondBalance = lockAndRead(c, second);
        BigDecimal fromBalance = first.equals(fromId) ? firstBalance : secondBalance;
        BigDecimal toBalance = first.equals(fromId) ? secondBalance : firstBalance;
        if (fromBalance.compareTo(amount) < 0) throw new InsufficientFundsException(fromId);
        writeBalance(c, fromId, fromBalance.subtract(amount));
        writeBalance(c, toId, toBalance.add(amount));
    }
```

The rows are locked in **id order**, not from-then-to. Two transfers in opposite directions would
otherwise each lock one row and wait for the other forever. You will watch that happen in Step 4.

### Step 3: run every input rule against it

In `TransfersTest`, add `PESSIMISTIC` to the enum and one `case`:

```java
        NAIVE, PESSIMISTIC;
```

```java
                case PESSIMISTIC -> t.transferPessimistic(from, to, amount);
```

And add this nested class above the `Variant` enum:

```java
    @Nested
    class Story3Pessimistic {
        @Test void movesMoney() {
            transfers.transferPessimistic("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            assertThat(db.balance("B")).isEqualByComparingTo("80.00");
        }
        @Test void insufficientFundsRollsBackEverything() {
            assertThatThrownBy(() -> transfers.transferPessimistic("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
    }
```

### Step 4: the scripted tests

Add to `AnomaliesTest`:

```java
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
```

### Step 5: four real threads

Create `ConcurrentTransfersTest.java`:

```java
package com.amigoscode.sqltransfer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.assertThat;

/** Real threads, not scripted: the safe variants conserve money; the naive one is not run here on purpose. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class ConcurrentTransfersTest {

    Database db;
    Transfers transfers;

    @BeforeEach
    void setUp() {
        db = new Database();
        db.createAccount("A", new BigDecimal("1000.00"));
        db.createAccount("B", new BigDecimal("1000.00"));
        transfers = new Transfers(db);
    }

    @AfterEach
    void tearDown() {
        db.close();
    }

    @Test
    void pessimisticTransfersInBothDirectionsConserveMoney() throws Exception {
        hammer(t -> transfers.transferPessimistic(t.from, t.to, BigDecimal.ONE));
    }

    record Transfer(String from, String to) { }

    private void hammer(Consumer<Transfer> transfer) throws Exception {
        int threads = 4, perThread = 50;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            Transfer direction = t % 2 == 0 ? new Transfer("A", "B") : new Transfer("B", "A");
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < perThread; i++) transfer.accept(direction);
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();

        // Every transfer must succeed (nobody can run dry), and both directions ran the same
        // number of times, so each account ends exactly where it started.
        assertThat(db.balance("A")).isEqualByComparingTo("1000.00");
        assertThat(db.balance("B")).isEqualByComparingTo("1000.00");
    }
}
```

Two threads send A → B, two send B → A, 50 transfers each. Nobody can run dry, so every transfer
must succeed and both accounts must end at exactly 1000.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.650 s -- in com.amigoscode.sqltransfer.AnomaliesTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.118 s -- in com.amigoscode.sqltransfer.ConcurrentTransfersTest
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.121 s -- in com.amigoscode.sqltransfer.TransfersTest$EveryVariant
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.009 s -- in com.amigoscode.sqltransfer.TransfersTest$Story3Pessimistic
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.014 s -- in com.amigoscode.sqltransfer.TransfersTest$Story1Naive
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.146 s -- in com.amigoscode.sqltransfer.TransfersTest
[INFO] Tests run: 26, Failures: 0, Errors: 0, Skipped: 0
```

`AnomaliesTest` takes about 5 seconds now: that is the deadlock test. You will see why below.

### What just happened

**The lock.** Session 1 runs `select ... for update` on A. Session 2 runs the same statement and
**does not return**: the test checks it is still waiting 300 ms later. Session 1 writes 80 and
commits; only then does session 2's read return, with **80**, not 100. Its arithmetic is right and
A ends at 50. No stale read, no lost update.

See it for yourself: remove `for update` from `lockAndRead`'s SQL and run the tests again. Three
tests fail:

```
[ERROR] Failures:
[ERROR]   AnomaliesTest.forUpdateMakesTheSecondReaderWaitAndSeeTheCommittedValue [session 2 must be waiting on the row lock]
Expecting value to be false but was true
[ERROR]   AnomaliesTest.oppositeLockOrderDeadlocksAndTheDatabaseKillsOneSession [the database must break the cycle by failing at least one side]
[ERROR] Errors:
[ERROR]   ConcurrentTransfersTest.pessimisticTransfersInBothDirectionsConserveMoney » Execution java.lang.IllegalStateException: org.h2.jdbc.JdbcSQLTransactionRollbackException: Deadlock detected. The current transaction was rolled back. Details: "ACCOUNTS"
```

(Trimmed: Maven also prints line numbers and stack traces.)

- Session 2's read no longer waits: a plain `SELECT` never waits for a lock.
- The deadlock test finds no deadlock: with no read locks, nobody holds anything.
- The four-thread test **deadlocks at the writes**: with nothing locked up front, the first lock
  each transfer takes is its first `UPDATE`, and that is the from row. Opposite transfers take
  their locks in opposite orders.

Put `for update` back.

**The deadlock.** Session 1 holds A and asks for B. Session 2 holds B and asks for A. Neither can
move. The test catches what the database throws at each side. Print it and you would see:

```
org.h2.jdbc.JdbcSQLTimeoutException: Timeout trying to lock table "ACCOUNTS"
org.h2.jdbc.JdbcSQLTransactionRollbackException: Deadlock detected. The current transaction was rolled back. Details: "ACCOUNTS"
```

H2 is slow to sort this one out: one session gives up when its `LOCK_TIMEOUT` (5 seconds, set in
`Database`) runs out, and the other is told it is in a deadlock. That is the 5 seconds. Postgres
is quicker: after `deadlock_timeout` (1 second by default) it checks who waits for whom,
finds the cycle and aborts one transaction with SQLSTATE `40P01`, "deadlock detected". The
application rolls back and retries. Better: never create the cycle. `pessimisticSteps` always
locks the lower id first, so two transfers can never hold the rows in opposite orders. The
four-thread test proves it: transfers in both directions, no deadlock.

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.821 s -- in com.amigoscode.sqltransfer.Task3PessimisticCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.371 s -- in com.amigoscode.sqltransfer.Task3RowLocksCheck
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- `SELECT ... FOR UPDATE` takes the lock at the read and holds it until commit.
- The second reader waits, then sees the committed value.
- Lock rows in a fixed order (here, by id) or opposite transfers deadlock.
- Cost: transfers on the same account run one at a time, and each waiter holds a connection.

---

## Task 4: Optimistic Locking (30 min)

**The idea:** lock nothing while reading. Each row has a `version`. The write says "update this row
only if it is still at the version I read". If someone else got there first, the update changes 0
rows, and you start again from the top.

### Step 1: a configurable retry budget

Replace the field and constructor at the top of the class with:

```java
    private static final int DEFAULT_MAX_OPTIMISTIC_ATTEMPTS = 20;
    private final Database db;
    private final int maxOptimisticAttempts;

    public Transfers(Database db) {
        this(db, DEFAULT_MAX_OPTIMISTIC_ATTEMPTS);
    }

    /** Lets a test make the optimistic retry give up after a known number of conflicts. */
    Transfers(Database db, int maxOptimisticAttempts) {
        this.db = db;
        this.maxOptimisticAttempts = maxOptimisticAttempts;
    }
```

The second constructor is package-private: only tests (same package) can use it, to make the retry
give up after a known number of attempts.

### Step 2: versioned reads and conditional writes

Add to the class:

```java
    public record Versioned(BigDecimal balance, int version) { }

    public static Versioned readVersioned(Connection c, String id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("select balance, version from accounts where id = ?")) {
            ps.setString(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) throw new IllegalArgumentException("no such account: " + id);
                return new Versioned(rs.getBigDecimal(1), rs.getInt(2));
            }
        }
    }

    public static boolean writeIfVersion(Connection c, String id, BigDecimal balance, int expectedVersion) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "update accounts set balance = ?, version = version + 1 where id = ? and version = ?")) {
            ps.setBigDecimal(1, balance);
            ps.setString(2, id);
            ps.setInt(3, expectedVersion);
            return ps.executeUpdate() == 1;
        }
    }

    /**
     * Without this, four threads hammering the same two rows starve each other: every retry
     * collides again and the loop gives up. Jittered backoff is the standard fix, and the fact
     * that it is needed at all is the real answer to "optimistic or pessimistic?": optimistic
     * locking is for rows that are rarely contended. A hot account belongs under FOR UPDATE.
     */
    private static void backOff(int attempt) {
        try {
            Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(1, 5L * attempt));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted while retrying", e);
        }
    }
```

- `writeIfVersion` returns `true` only if exactly one row matched `id = ? and version = ?`. Zero rows
  means the version moved: someone else committed first.
- `backOff` sleeps a random 1 to 5×attempt milliseconds. You will see why in "Make it break" below.

### Step 3: the transfer

Replace the `transferOptimistic` stub with:

```java
    /**
     * Story 4: no locks held while thinking. Read balance and version, then update only if the
     * version is still the one we read. Zero rows updated means someone else committed first:
     * roll back, back off briefly, and try again from the top, a bounded number of times.
     */
    public void transferOptimistic(String fromId, String toId, BigDecimal amount) {
        validate(fromId, toId, amount);
        for (int attempt = 1; ; attempt++) {
            try (Connection c = db.connect()) {
                try {
                    if (optimisticSteps(c, fromId, toId, amount)) {
                        c.commit();
                        return;
                    }
                    c.rollback();
                    if (attempt >= maxOptimisticAttempts) {
                        throw new IllegalStateException("gave up after " + attempt + " optimistic attempts");
                    }
                    backOff(attempt);
                } catch (Exception e) {
                    c.rollback();
                    throw e;
                }
            } catch (SQLException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    /** One attempt. Returns false when a version check failed and the caller should retry. */
    public static boolean optimisticSteps(Connection c, String fromId, String toId, BigDecimal amount) throws SQLException {
        Versioned from = readVersioned(c, fromId);
        Versioned to = readVersioned(c, toId);
        if (from.balance.compareTo(amount) < 0) throw new InsufficientFundsException(fromId);
        // An UPDATE takes a row lock even without FOR UPDATE, so two transfers in opposite
        // directions deadlock unless every transaction writes the rows in the same order.
        if (fromId.compareTo(toId) < 0) {
            return writeIfVersion(c, fromId, from.balance.subtract(amount), from.version)
                && writeIfVersion(c, toId, to.balance.add(amount), to.version);
        }
        return writeIfVersion(c, toId, to.balance.add(amount), to.version)
            && writeIfVersion(c, fromId, from.balance.subtract(amount), from.version);
    }
```

Three things to notice:

- **Each attempt is a new transaction** with a fresh `connect()`, so it re-reads the current
  balance and version. Retrying inside the failed transaction would reuse the stale values.
- **Only a version conflict is retried.** `InsufficientFundsException` is thrown straight out:
  trying again cannot add money.
- **The rows are still written in id order.** There is no `FOR UPDATE`, but an `UPDATE` locks its
  row until commit, so opposite orders would still deadlock.

### Step 4: tests

In `TransfersTest`, add `OPTIMISTIC` to the enum and its `case`:

```java
        NAIVE, PESSIMISTIC, OPTIMISTIC;
```

```java
                case OPTIMISTIC -> t.transferOptimistic(from, to, amount);
```

Add above the enum:

```java
    @Nested
    class Story4Optimistic {
        @Test void movesMoneyAndBumpsVersions() throws Exception {
            transfers.transferOptimistic("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            try (var c = db.connect()) {
                assertThat(Transfers.readVersioned(c, "A").version()).isEqualTo(1);
                assertThat(Transfers.readVersioned(c, "B").version()).isEqualTo(1);
            }
        }
        @Test void insufficientFundsRollsBackEverything() {
            assertThatThrownBy(() -> transfers.transferOptimistic("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
    }
```

Add to `AnomaliesTest`:

```java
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
```

Add to `ConcurrentTransfersTest`, above `record Transfer`:

```java
    @Test
    void optimisticTransfersInBothDirectionsConserveMoney() throws Exception {
        hammer(t -> transfers.transferOptimistic(t.from, t.to, BigDecimal.ONE));
    }
```

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.213 s -- in com.amigoscode.sqltransfer.AnomaliesTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.201 s -- in com.amigoscode.sqltransfer.ConcurrentTransfersTest
[INFO] Tests run: 24, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.109 s -- in com.amigoscode.sqltransfer.TransfersTest$EveryVariant
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.005 s -- in com.amigoscode.sqltransfer.TransfersTest$Story4Optimistic
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.006 s -- in com.amigoscode.sqltransfer.TransfersTest$Story3Pessimistic
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.008 s -- in com.amigoscode.sqltransfer.TransfersTest$Story1Naive
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.132 s -- in com.amigoscode.sqltransfer.TransfersTest
[INFO] Tests run: 40, Failures: 0, Errors: 0, Skipped: 0
```

### What just happened

**The version check** (first test). Both sessions read A at version 0.

| Step | Session 1 | Session 2 | A (balance, version) |
|---|---|---|---|
| 1 | reads 100, v0 | | 100, v0 |
| 2 | | reads 100, v0 | 100, v0 |
| 3 | `update ... where version = 0`: **1 row**, commits | | 80, v1 |
| 4 | | `update ... where version = 0`: **0 rows** | 80, v1 |

Session 2's stale write simply does not happen. Compare with Task 2, step 4, where it overwrote 80
with 70.

**The real retry** (second test). Session 1 has written A (version 0 → 1) but not committed.
`transferOptimistic` reads version 0, and its `update ... where version = 0` waits on session 1's row
lock. When session 1 commits, the waiting update re-checks its `WHERE`, finds version 1, matches 0
rows, and the method rolls back and starts again. The second attempt reads 80 at version 1 and
lands on 50.

**The limit** (third test). Same conflict, with a budget of one attempt: it gives up with
`gave up after 1 optimistic attempts` and changes nothing. A retry loop without a limit can spin
for ever under load.

### Make it break

Comment out the `backOff(attempt);` line and run `./mvnw test` two or three times:

```
[ERROR] Tests run: 2, Failures: 0, Errors: 1, Skipped: 0 <<< FAILURE! -- in com.amigoscode.sqltransfer.ConcurrentTransfersTest
java.util.concurrent.ExecutionException: java.lang.IllegalStateException: gave up after 20 optimistic attempts
```

It failed 2 of 3 runs on our machine. Four threads hammer the same two rows; without a pause, the
losers retry at the same moment, collide again, and burn all 20 attempts. A random backoff spreads
the retries out.

The fact that you need it at all is the real lesson: **optimistic locking is for rows that are
rarely contended.** A hot account, like a merchant receiving thousands of payments, belongs under
`FOR UPDATE`. That is why ledgers lean pessimistic.

Put `backOff(attempt);` back.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.040 s -- in com.amigoscode.sqltransfer.Task4OptimisticCheck
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.679 s -- in com.amigoscode.sqltransfer.Task4VersionConflictCheck
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- No lock is held between the read and the write. Readers never wait.
- The conflict shows up as `UPDATE ... WHERE version = ?` changing 0 rows.
- The loser retries in a new transaction, with a limit and a jittered backoff.
- Great when conflicts are rare, bad on a hot row.

---

## Task 5: One-Statement Transfer (15 min, bonus)

**The idea:** the bug lives in the gap between the read and the write. For a rule as simple as
"balance must cover the amount", remove the read. Let the database check and subtract in one
statement.

### Step 1: the transfer

Add to the class:

```java
    /**
     * Story 5, bonus: one statement per side, with the balance check inside the UPDATE's WHERE.
     * Safe without an explicit lock because a single UPDATE is atomic: the database locks the
     * row, re-evaluates the WHERE against the current committed value, and applies the change.
     */
    public void transferOneStatement(String fromId, String toId, BigDecimal amount) {
        validate(fromId, toId, amount);
        try (Connection c = db.connect()) {
            try {
                // Same rule as everywhere else: rows are written in id order, because each
                // UPDATE holds its row lock until commit and opposite orders deadlock.
                if (fromId.compareTo(toId) < 0) {
                    debitIfEnough(c, fromId, amount);
                    credit(c, toId, amount);
                } else {
                    credit(c, toId, amount);
                    debitIfEnough(c, fromId, amount);
                }
                c.commit();
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void debitIfEnough(Connection c, String id, BigDecimal amount) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "update accounts set balance = balance - ? where id = ? and balance >= ?")) {
            ps.setBigDecimal(1, amount);
            ps.setString(2, id);
            ps.setBigDecimal(3, amount);
            if (ps.executeUpdate() == 0) {
                // Zero rows means "too poor" or "does not exist": the WHERE cannot tell them apart.
                readBalance(c, id); // throws for an unknown account
                throw new InsufficientFundsException(id);
            }
        }
    }

    private static void credit(Connection c, String id, BigDecimal amount) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("update accounts set balance = balance + ? where id = ?")) {
            ps.setBigDecimal(1, amount);
            ps.setString(2, id);
            if (ps.executeUpdate() == 0) throw new IllegalArgumentException("no such account: " + id);
        }
    }
```

- `balance = balance - ?` is computed by the database from the row's current value, not by Java
  from a value read earlier.
- 0 rows from `debitIfEnough` means "too poor" **or** "no such account": the `WHERE` cannot tell
  them apart. On that unhappy path only, `readBalance` checks which, and throws "no such account"
  for a missing row.
- Rows are written in id order, like every other variant. Here that matters most, because there is
  no `FOR UPDATE` anywhere to remind you that locks are being taken.

### Step 2: tests

In `TransfersTest`, the last enum constant and `case`:

```java
        NAIVE, PESSIMISTIC, OPTIMISTIC, ONE_STATEMENT;
```

```java
                case ONE_STATEMENT -> t.transferOneStatement(from, to, amount);
```

Add above the enum:

```java
    @Nested
    class Story5OneStatement {
        @Test void movesMoney() {
            transfers.transferOneStatement("A", "B", new BigDecimal("30.00"));
            assertThat(db.balance("A")).isEqualByComparingTo("70.00");
            assertThat(db.balance("B")).isEqualByComparingTo("80.00");
        }
        /** B -> A writes A first (id order), so the credit to A is already applied when B's debit fails. */
        @Test void insufficientFundsRollsBackTheCreditAlreadyWritten() {
            assertThatThrownBy(() -> transfers.transferOneStatement("B", "A", new BigDecimal("60.00")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(db.balance("A")).isEqualByComparingTo("100.00");
            assertThat(db.balance("B")).isEqualByComparingTo("50.00");
        }
    }
```

Add to `AnomaliesTest`:

```java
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
```

Add to `ConcurrentTransfersTest`, above `record Transfer`:

```java
    @Test
    void oneStatementTransfersInBothDirectionsConserveMoney() throws Exception {
        hammer(t -> transfers.transferOneStatement(t.from, t.to, BigDecimal.ONE));
    }
```

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.571 s -- in com.amigoscode.sqltransfer.AnomaliesTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.187 s -- in com.amigoscode.sqltransfer.ConcurrentTransfersTest
[INFO] Tests run: 32, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.133 s -- in com.amigoscode.sqltransfer.TransfersTest$EveryVariant
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.009 s -- in com.amigoscode.sqltransfer.TransfersTest$Story5OneStatement
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.006 s -- in com.amigoscode.sqltransfer.TransfersTest$Story4Optimistic
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.007 s -- in com.amigoscode.sqltransfer.TransfersTest$Story3Pessimistic
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.008 s -- in com.amigoscode.sqltransfer.TransfersTest$Story1Naive
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.166 s -- in com.amigoscode.sqltransfer.TransfersTest
[INFO] Tests run: 53, Failures: 0, Errors: 0, Skipped: 0
```

53 tests, the same as `git checkout solutions/sql-transfer`.

### What just happened

**No gap.** Session 1 has spent 60 of A's 100 and not committed. `transferOneStatement` wants 60
too. Its `update ... where balance >= 60` waits for session 1's row lock. When session 1 commits,
the waiting update **re-evaluates its `WHERE` against the committed row**: balance 40, `40 >= 60` is
false, 0 rows changed, `InsufficientFundsException`. There was never a moment where a stale balance
could be used.

**Still deadlocks.** The second test has no `FOR UPDATE` at all: two sessions run plain `UPDATE`s
on A and B in opposite orders, and the database fails one of them with "Deadlock detected". An
`UPDATE` takes the row lock and holds it until commit. That is why this variant, and the optimistic
one, write in id order.

The naive transfer has the same problem. Run it from four threads in **both** directions (two
threads A → B, two B → A) and it usually fails with `Deadlock detected` before it can lose
money, because it writes from-then-to, so opposite transfers write in opposite
orders.

### Check it

```bash
./mvnw test -Dcheck=5
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.795 s -- in com.amigoscode.sqltransfer.Task5OneStatementCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.427 s -- in com.amigoscode.sqltransfer.Task5NoGapCheck
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### When to use which

| | Pessimistic | Optimistic | One statement |
|---|---|---|---|
| Who waits | Everyone queues at the read | Nobody | Only for the one `UPDATE` |
| What the loser gets | The fresh value, after waiting | 0 rows, then a retry | 0 rows, then "insufficient funds" |
| Cost | Locks and connections held for the whole transaction | Wasted work and retries when conflicts are common | Almost none |
| Limit | Deadlocks unless locks are ordered | Thrashes on a hot row | Only fits a rule you can write in one `WHERE` |
| Use it when | Conflicts are common, or redoing the work is expensive | Conflicts are rare | The rule is a simple condition on the row |

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), with the answer each test
backs up. Say them out loud until they come without notes.

**Name the four isolation levels and the anomaly each one still allows.**
`READ UNCOMMITTED` allows dirty reads (seeing uncommitted data). `READ COMMITTED` stops that but
allows non-repeatable reads and lost updates (Task 2). `REPEATABLE READ` stops those; the SQL standard
still allows phantoms, though Postgres's version does not. `SERIALIZABLE` allows nothing: the result
is as if the transactions ran one after another. (Postgres treats `READ UNCOMMITTED` as
`READ COMMITTED`.)

**What changes at `REPEATABLE READ`? At `SERIALIZABLE`? What does the application do on `40001`?**
At `REPEATABLE READ` the transaction reads from one snapshot taken at its first statement, and if it
tries to update a row someone else changed since, it fails with `40001` (Task 2, second test).
`SERIALIZABLE` also catches conflicts between transactions that write *different* rows based on what
the other read (write skew), and may fail at commit. On `40001` the application rolls back and
retries the **whole** transaction, a bounded number of times. For a transfer, `READ COMMITTED` plus
`FOR UPDATE` or the one-statement update is the usual choice: no retries needed.

**`FOR UPDATE` vs `FOR SHARE`? What is `SKIP LOCKED` for?**
`FOR UPDATE` is an exclusive row lock: other `FOR UPDATE`s, `UPDATE`s and `DELETE`s on that row wait.
`FOR SHARE` lets other `FOR SHARE` readers in but blocks writers: "nobody changes this while I rely
on it". Plain `SELECT`s are never blocked by either. `SKIP LOCKED` skips rows someone else has locked
instead of waiting: it lets several workers take jobs from one queue table without blocking each
other or taking the same job.

**How does Postgres detect a deadlock, and what does the application do?**
A transaction that has waited for a lock for `deadlock_timeout` (1 s by default) checks the graph of
who waits for whom. If there is a cycle, one transaction is aborted with `40P01` "deadlock detected"
(Task 3, opposite lock order). The application rolls back and retries; the real fix is a consistent
lock order, which makes the cycle impossible.

**Pessimistic or optimistic for a bank ledger?**
Pessimistic, or the one-statement update. Accounts like a merchant's are hot rows, and Task 4's
"make it break" shows optimistic locking burning through its retries on a hot row. Pessimistic
locking holds locks, so keep the transaction short and lock in id order.

**Where would you put an index, and why is `balance` not a candidate?**
`id` is the primary key, so it is already indexed, and every query here finds rows by `id`. You would
index the columns you search or join by: an owner or customer id, or `(account_id, created_at)` on a
table of ledger entries. `balance` is never used to find a row (`balance >= ?` is checked on a row
already found by `id`), and it changes on every transfer, so an index on it would only make every
write slower.

---

## Going Further

Two of the concept projects take these ideas into Spring Boot and real Postgres, with a live view of
who is waiting for whom:

- [Locking](../concepts/junior-mid/07-locking/): the same three fixes with JPA, `@Lock` and `@Version`
- [Isolation levels](../concepts/junior-mid/09-isolation-levels/): every level, every anomaly
