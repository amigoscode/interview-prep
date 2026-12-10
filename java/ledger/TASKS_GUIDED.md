# Guided Tasks — Ledger

The same four tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here ends up as the code on the `solutions/ledger` branch. Type it rather than
paste it if you can: the point is to understand each line well enough to explain it in an
interview. Budget **about two hours** for all four tasks and the questions.

One thing is different from the solution branch, on purpose. Tasks 1 and 2 build a **first,
single-threaded version** of `Account` and of the methods that move money. That is what you would
write in the interview before the thread-safety story arrives. Task 3 first proves that version
is broken, then replaces it with the solution's code. At the end of Task 4 your project is the
same as `solutions/ledger`, with the same 29 tests.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times, and the numbers in the "break it" outputs, will differ on your machine. The test counts
should match.

**Before you start**

```bash
cd java/ledger
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 0.047 s -- in com.amigoscode.ledger.LedgerTest
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the project is wired up. The other is the disabled starter test for Task 1.

**Where things go.** All production code goes in `src/main/java/com/amigoscode/ledger/`. All tests go
in `src/test/java/com/amigoscode/ledger/`. Tests are in the same package as the code, so they can
use package-private classes and methods. When a step says "add to the class", paste the code inside
the class, before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total.

---

## Task 1: Accounts (30 min)

**The idea:** a map from account id to `Account`. Every method checks its input first, then finds
the account, then changes it. Money is `BigDecimal`, never `double`.

### Step 1: two exceptions

Create `AccountNotFoundException.java`:

```java
package com.amigoscode.ledger;

public class AccountNotFoundException extends RuntimeException {
    public AccountNotFoundException(String accountId) {
        super("no such account: " + accountId);
    }
}
```

Create `InsufficientFundsException.java`:

```java
package com.amigoscode.ledger;

public class InsufficientFundsException extends RuntimeException {
    public InsufficientFundsException(String accountId) {
        super("insufficient funds in " + accountId);
    }
}
```

Both are unchecked (`RuntimeException`). A caller can catch the one it cares about, and a test can
check the exact type. Bad input (null, blank, zero, negative, duplicate) uses the JDK's own
`IllegalArgumentException`.

### Step 2: the account, first version

Create `Account.java`:

```java
package com.amigoscode.ledger;

import java.math.BigDecimal;

/** One row of the ledger. Task 3 replaces this class with one that has a lock. */
final class Account {

    private final String id;
    private BigDecimal balance;

    Account(String id, BigDecimal openingBalance) {
        this.id = id;
        this.balance = openingBalance;
    }

    String id() {
        return id;
    }

    BigDecimal balance() {
        return balance;
    }

    void credit(BigDecimal amount) {
        balance = balance.add(amount);
    }

    void debit(BigDecimal amount) {
        balance = balance.subtract(amount);
    }
}
```

- The class is package-private (no `public`). Only `Ledger` uses it; callers only see ids and
  amounts.
- `id` is `final`. `balance` is not: deposits and withdrawals change it.
- `credit` and `debit` do no checks. The rules live in `Ledger`, in one place.

### Step 3: the ledger

Replace the whole of `Ledger.java` with:

```java
package com.amigoscode.ledger;

import java.math.BigDecimal;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Story 1 starts here. Add fields and methods as the stories demand; the signatures below are
 * only the shape the interviewer's skeleton usually has. Write the test first when you can.
 */
public final class Ledger {

    private final Map<String, Account> accounts = new ConcurrentHashMap<>();

    public void open(String accountId, BigDecimal openingBalance) {
        requireId(accountId);
        if (openingBalance == null || openingBalance.signum() < 0) {
            throw new IllegalArgumentException("opening balance must not be negative");
        }
        if (accounts.putIfAbsent(accountId, new Account(accountId, openingBalance)) != null) {
            throw new IllegalArgumentException("account already exists: " + accountId);
        }
    }

    public BigDecimal balance(String accountId) {
        return find(accountId).balance();
    }

    public void deposit(String accountId, BigDecimal amount) {
        requirePositive(amount);
        find(accountId).credit(amount);
    }

    public void withdraw(String accountId, BigDecimal amount) {
        requirePositive(amount);
        Account account = find(accountId);
        if (account.balance().compareTo(amount) < 0) {
            throw new InsufficientFundsException(accountId);
        }
        account.debit(amount);
    }

    public void transfer(String fromId, String toId, BigDecimal amount) {
        throw new UnsupportedOperationException("story 2");
    }

    /** Package-private so a test in the same package can hold one account's lock. */
    Account find(String accountId) {
        Account account = accountId == null ? null : accounts.get(accountId); // ConcurrentHashMap.get(null) throws
        if (account == null) {
            throw new AccountNotFoundException(accountId);
        }
        return account;
    }

    private static void requireId(String id) {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("id must not be blank");
        }
    }

    private static void requirePositive(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("amount must be positive");
        }
    }
}
```

Line by line:

- **`ConcurrentHashMap`.** Task 3 has many threads. A plain `HashMap` can lose entries, or worse,
  when two threads write at once. Choosing the concurrent map now costs nothing.
- **`putIfAbsent`** adds the account only if the id is free, and returns the account already there
  otherwise. Checking for a duplicate and adding is **one atomic step**. `containsKey` then `put`
  is two steps: two threads can both see "free" and the second `put` replaces the first account.
- **`signum()`** is -1, 0 or 1. `signum() < 0` means negative, `signum() <= 0` means zero or
  negative. The opening balance may be zero; an amount to move may not.
- **`compareTo`, not `equals`.** `new BigDecimal("1.0").equals(new BigDecimal("1.00"))` is `false`,
  because `equals` also compares the scale (the number of decimals). `compareTo` compares the value
  only. Always compare money with `compareTo`.
- **`find`** is the one place that turns an unknown id into `AccountNotFoundException`. Every
  method uses it, so "unknown id is rejected on every operation" is true by construction.
  `ConcurrentHashMap.get(null)` throws a `NullPointerException`, so a `null` id is turned into
  "not found" first.
- `find` is package-private, not `private`. Its comment talks about a lock that does not exist
  yet: Task 3 adds it, and a test there needs `find`.
- `transfer` is still the skeleton's stub. That is Task 2.

### Step 4: the tests

Replace the whole of `LedgerTest.java` with:

```java
package com.amigoscode.ledger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stories 1 and 2. Story 3 is in LedgerConcurrencyTest, story 4 in LedgerIdempotencyTest. */
class LedgerTest {

    Ledger ledger;

    @BeforeEach
    void setUp() {
        ledger = new Ledger();
        ledger.open("A", new BigDecimal("100.00"));
        ledger.open("B", new BigDecimal("50.00"));
    }

    @Nested
    class Story1Accounts {

        @Test
        void openedAccountHasOpeningBalance() {
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
        }

        @Test
        void openingBalanceMayBeZeroButNotNegative() {
            ledger.open("Z", BigDecimal.ZERO);
            assertThat(ledger.balance("Z")).isEqualByComparingTo("0");
            assertThatThrownBy(() -> ledger.open("N", new BigDecimal("-1")))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void duplicateIdIsRejected() {
            assertThatThrownBy(() -> ledger.open("A", BigDecimal.TEN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("A");
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00"); // the first account is kept
        }

        @Test
        void unknownAccountIsRejectedEverywhere() {
            assertThatThrownBy(() -> ledger.balance("X")).isInstanceOf(AccountNotFoundException.class);
            assertThatThrownBy(() -> ledger.deposit("X", BigDecimal.ONE)).isInstanceOf(AccountNotFoundException.class);
            assertThatThrownBy(() -> ledger.withdraw("X", BigDecimal.ONE)).isInstanceOf(AccountNotFoundException.class);
        }

        @Test
        void nullOrBlankInputsAreRejected() {
            assertThatThrownBy(() -> ledger.open(null, BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.open(" ", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.open("N", null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.balance(null)).isInstanceOf(AccountNotFoundException.class);
            assertThatThrownBy(() -> ledger.deposit("A", null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.withdraw("A", null)).isInstanceOf(IllegalArgumentException.class);
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
        }

        @Test
        void depositAndWithdrawMoveTheBalance() {
            ledger.deposit("A", new BigDecimal("25.50"));
            ledger.withdraw("A", new BigDecimal("0.50"));
            assertThat(ledger.balance("A")).isEqualByComparingTo("125.00");
        }

        @ParameterizedTest
        @ValueSource(strings = {"0", "-0.01", "-100"})
        void nonPositiveAmountsAreRejected(String amount) {
            assertThatThrownBy(() -> ledger.deposit("A", new BigDecimal(amount))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.withdraw("A", new BigDecimal(amount))).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void cannotWithdrawMoreThanTheBalance() {
            assertThatThrownBy(() -> ledger.withdraw("A", new BigDecimal("100.01")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
        }

        @Test
        void canWithdrawExactlyTheBalance() {
            ledger.withdraw("A", new BigDecimal("100.00"));
            assertThat(ledger.balance("A")).isEqualByComparingTo("0");
        }
    }
}
```

- `@BeforeEach` gives every test a fresh ledger with A = 100.00 and B = 50.00. Tests never share
  state.
- `@Nested` groups the tests by story. Task 2 adds a second group.
- `isEqualByComparingTo("100.00")` is AssertJ's `compareTo` check. `isEqualTo` would use `equals`
  and fail on `100.0` vs `100.00`. You will see that fail below.
- `@ParameterizedTest` runs one test once per value: three amounts, one test method.
- Each rejection test also checks that **nothing changed**. A method that throws *after* it
  changed something is still a bug.
- The starter test `projectIsWiredUp` is gone: the real tests do its job now.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.085 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.092 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

11 tests: 8 plain tests, plus the parameterized one, which runs three times. The `Tests run: 0`
line is the outer `LedgerTest` class itself: all its tests are in the nested class.

### Break it on purpose: `put` instead of `putIfAbsent`

In `open`, change `accounts.putIfAbsent(` to `accounts.put(`. The code still throws on a
duplicate, because `put` also returns the old value. Run the tests:

```
[ERROR] Tests run: 11, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.091 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.098 s -- in com.amigoscode.ledger.LedgerTest
[ERROR] Failures:
[ERROR]   LedgerTest$Story1Accounts.duplicateIdIsRejected:47
expected: 100.00
 but was: 10
[ERROR] Tests run: 11, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

The exception was thrown, but **after** `put` had replaced account A with a new one holding 10.
The first assertion of `duplicateIdIsRejected` (the exception) passes; the second (A still has
100.00) catches the damage. This is why every rejection test checks the balance too.

Put `putIfAbsent` back.

### Break it on purpose: `isEqualTo` on money

In `canWithdrawExactlyTheBalance`, change `.isEqualByComparingTo("0")` to
`.isEqualTo(BigDecimal.ZERO)`:

```
[ERROR] Tests run: 11, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.138 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.161 s -- in com.amigoscode.ledger.LedgerTest
[ERROR] Failures:
[ERROR]   LedgerTest$Story1Accounts.canWithdrawExactlyTheBalance:92
expected: 0
 but was: 0.00
[ERROR] Tests run: 11, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

100.00 minus 100.00 is `0.00`: value zero, scale 2. `BigDecimal.ZERO` is `0`, scale 0. Same value,
not `equals`. Put `isEqualByComparingTo("0")` back.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.353 s -- in com.amigoscode.ledger.Task1AccountsCheck
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Check the input, find the account, then change it. In that order, so a rejected call changes
  nothing.
- `putIfAbsent` makes "check, then add" one atomic step.
- Compare money with `compareTo`. Never `equals`, never `double`.

---

## Task 2: Transfer (15 min)

**The idea:** check **everything** that can fail before touching either balance. Then debit one
account and credit the other.

### Step 1: the transfer, first version

In `Ledger.java`, replace the `transfer` stub with:

```java
    public void transfer(String fromId, String toId, BigDecimal amount) {
        requirePositive(amount);
        requireId(fromId);
        requireId(toId);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("cannot transfer to the same account");
        }
        Account from = find(fromId);
        Account to = find(toId);
        if (from.balance().compareTo(amount) < 0) {
            throw new InsufficientFundsException(fromId);
        }
        from.debit(amount);
        to.credit(amount);
    }
```

The order is the whole point. Bad amount, missing id, same account, unknown sender, unknown
receiver, not enough money: every one of them throws **before** `debit`. Only then do the two
writes happen, and neither of them can fail.

The same-account rule matters more than it looks. With one account as both sides, the "check"
reads the balance and then debit and credit cancel out: a transfer that does nothing but says it
worked. In the SQL version of this exercise it even creates money.

### Step 2: the tests

In `LedgerTest.java`, add a second nested class after `Story1Accounts`, before the last `}`:

```java
    @Nested
    class Story2Transfer {

        @Test
        void transferMovesMoneyBetweenAccounts() {
            ledger.transfer("A", "B", new BigDecimal("30.00"));
            assertThat(ledger.balance("A")).isEqualByComparingTo("70.00");
            assertThat(ledger.balance("B")).isEqualByComparingTo("80.00");
        }

        @Test
        void insufficientFundsLeavesBothAccountsUntouched() {
            assertThatThrownBy(() -> ledger.transfer("A", "B", new BigDecimal("100.01")))
                .isInstanceOf(InsufficientFundsException.class);
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
            assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
        }

        @Test
        void transferToSameAccountIsRejected() {
            assertThatThrownBy(() -> ledger.transfer("A", "A", BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void unknownSourceOrDestinationIsRejected() {
            assertThatThrownBy(() -> ledger.transfer("X", "B", BigDecimal.ONE)).isInstanceOf(AccountNotFoundException.class);
            assertThatThrownBy(() -> ledger.transfer("A", "X", BigDecimal.ONE)).isInstanceOf(AccountNotFoundException.class);
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
            assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
        }

        @Test
        void transferOfTheWholeBalanceIsAllowed() {
            ledger.transfer("A", "B", new BigDecimal("100.00"));
            assertThat(ledger.balance("A")).isEqualByComparingTo("0");
            assertThat(ledger.balance("B")).isEqualByComparingTo("150.00");
        }

        @Test
        void missingAccountIdOrAmountIsRejectedBeforeAnythingChanges() {
            assertThatThrownBy(() -> ledger.transfer(null, "B", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.transfer("A", " ", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.transfer("A", "B", null)).isInstanceOf(IllegalArgumentException.class);
            assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
            assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
        }

        @Test
        void nonPositiveAmountIsRejected() {
            assertThatThrownBy(() -> ledger.transfer("A", "B", BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> ledger.transfer("A", "B", new BigDecimal("-5"))).isInstanceOf(IllegalArgumentException.class);
        }
    }
```

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.062 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.050 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.120 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 18, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

18 tests: 11 from Task 1, 7 new.

### Break it on purpose: debit first, look up the receiver later

In `transfer`, delete the line `Account to = find(toId);` and add it back **between**
`from.debit(amount);` and `to.credit(amount);`. It still compiles and the happy path still works:

```
[ERROR] Tests run: 7, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.067 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.043 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.118 s -- in com.amigoscode.ledger.LedgerTest
[ERROR] Failures:
[ERROR]   LedgerTest$Story2Transfer.unknownSourceOrDestinationIsRejected:124
expected: 100.00
 but was: 99.00
[ERROR] Tests run: 18, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

A transfer to an unknown account took 1.00 from A and then threw. The money is gone: debited from
A, credited to nobody. In a database, a transaction would roll this back. In memory there is no
rollback, so "check everything first" is the only protection. Put the line back.

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.241 s -- in com.amigoscode.ledger.Task2TransferCheck
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- All checks first, then the writes. A write that can still fail halfway leaves money missing.
- A test for a rejected transfer checks **both** balances.

---

## Task 3: Many Threads (45 min, the one that decides the interview)

**The idea:** today the code is correct for one thread. First write the test that runs many
threads at once and watch it fail. Then add a lock per account, watch it deadlock, and fix the
lock order. That sequence is also the story to tell in the interview.

### Step 1: the test first

Create `LedgerConcurrencyTest.java`:

```java
package com.amigoscode.ledger;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Story 3. The test the interviewer wants to see. Run it against a version of Ledger.transfer
 * that locks in caller order instead of id order and it hangs: that is the deadlock.
 */
class LedgerConcurrencyTest {

    private static final int THREADS = 16;
    private static final int TRANSFERS_PER_THREAD = 2_000;

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock() throws Exception {
        Ledger ledger = new Ledger();
        ledger.open("A", new BigDecimal("1000.00"));
        ledger.open("B", new BigDecimal("1000.00"));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            boolean forward = t % 2 == 0;
            tasks.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < TRANSFERS_PER_THREAD; i++) {
                    try {
                        if (forward) ledger.transfer("A", "B", BigDecimal.ONE);
                        else         ledger.transfer("B", "A", BigDecimal.ONE);
                    } catch (InsufficientFundsException expectedWhenOneSideRunsDry) {
                        // fine: the rule held, no overdraft
                    }
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> task : tasks) task.get(); // surfaces any exception from a worker
        pool.shutdown();
        assertThat(pool.awaitTermination(5, TimeUnit.SECONDS)).isTrue();

        BigDecimal total = ledger.balance("A").add(ledger.balance("B"));
        assertThat(total).isEqualByComparingTo("2000.00");
        assertThat(ledger.balance("A").signum()).isGreaterThanOrEqualTo(0);
        assertThat(ledger.balance("B").signum()).isGreaterThanOrEqualTo(0);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentWithdrawalsNeverOverdraw() throws Exception {
        // 100 rounds. Each round: a new account with 8.00, and 16 threads that each withdraw 1.00
        // at the same moment. Exactly 8 may succeed. Many rounds, because one race can miss.
        Ledger ledger = new Ledger();
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        for (int round = 0; round < 100; round++) {
            String id = "acc" + round;
            ledger.open(id, new BigDecimal("8.00"));
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> results = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                results.add(pool.submit(() -> {
                    start.await();
                    try {
                        ledger.withdraw(id, BigDecimal.ONE);
                        return true;
                    } catch (InsufficientFundsException e) {
                        return false;
                    }
                }));
            }
            start.countDown();
            long succeeded = 0;
            for (Future<Boolean> r : results) if (r.get()) succeeded++;

            assertThat(succeeded).as("round %d", round).isEqualTo(8);   // exactly the money that was there
            assertThat(ledger.balance(id)).isEqualByComparingTo("0");
        }
        pool.shutdown();
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentTransfersOutOfOneAccountNeverOverdraw() throws Exception {
        Ledger ledger = new Ledger();
        ledger.open("A", new BigDecimal("1000.00"));
        ledger.open("B", BigDecimal.ZERO);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {        // 16 x 125 = 2000 attempts to move 1.00 out of 1000.00
            results.add(pool.submit(() -> {
                start.await();
                int succeeded = 0;
                for (int i = 0; i < 125; i++) {
                    try {
                        ledger.transfer("A", "B", BigDecimal.ONE);
                        succeeded++;
                    } catch (InsufficientFundsException expectedOnceAIsEmpty) {
                        // fine: the rule held
                    }
                }
                return succeeded;
            }));
        }
        start.countDown();
        int succeeded = 0;
        for (Future<Integer> r : results) succeeded += r.get();
        pool.shutdown();

        assertThat(succeeded).isEqualTo(1000);     // exactly the money that was there
        assertThat(ledger.balance("A")).isEqualByComparingTo("0");
        assertThat(ledger.balance("B")).isEqualByComparingTo("1000.00");
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void transfersOnUnrelatedAccountsAllLand() throws Exception {
        // Sixteen threads, each on its own pair of accounts. Every transfer must land. This does
        // not prove the pairs ran in parallel; the test above does that.
        Ledger ledger = new Ledger();
        for (int i = 0; i < THREADS * 2; i++) ledger.open("acc" + i, new BigDecimal("5000"));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < THREADS; t++) {
            String from = "acc" + (2 * t), to = "acc" + (2 * t + 1);
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < TRANSFERS_PER_THREAD; i++) ledger.transfer(from, to, BigDecimal.ONE);
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();

        for (int t = 0; t < THREADS; t++) {
            assertThat(ledger.balance("acc" + (2 * t))).isEqualByComparingTo(String.valueOf(5000 - TRANSFERS_PER_THREAD));
            assertThat(ledger.balance("acc" + (2 * t + 1))).isEqualByComparingTo(String.valueOf(5000 + TRANSFERS_PER_THREAD));
        }
    }
}
```

How the tests work:

- `Executors.newFixedThreadPool(16)` gives 16 worker threads. `pool.submit(...)` hands each one a
  job and returns a `Future`.
- `CountDownLatch start`: every job first waits on `start.await()`. `start.countDown()` releases
  all of them at the same moment. Without it the first threads would finish before the last ones
  start, and nothing would overlap.
- `task.get()` waits for the job and **rethrows** any exception from the worker thread. Without it,
  an error in a worker would be silently lost and the test could pass.
- `@Timeout(20 s)`: a deadlock never ends by itself. The timeout turns it into a failure.
- `concurrentWithdrawalsNeverOverdraw` runs 100 short rounds instead of one long one. A race only
  shows when threads collide at exactly the right moment; one round can miss it, a hundred rarely
  do.

Run it against the Task 2 code:

```bash
./mvnw test
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.059 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.041 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.109 s -- in com.amigoscode.ledger.LedgerTest
[ERROR] Tests run: 4, Failures: 3, Errors: 0, Skipped: 0, Time elapsed: 0.062 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerConcurrencyTest
[ERROR] Failures:
[ERROR]   LedgerConcurrencyTest.concurrentTransfersOutOfOneAccountNeverOverdraw:125
expected: 1000
 but was: 1394
[ERROR]   LedgerConcurrencyTest.concurrentWithdrawalsNeverOverdraw:89 [round 0]
expected: 8L
 but was: 16L
[ERROR]   LedgerConcurrencyTest.oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock:57
expected: 2000.00
 but was: 4590.00
[ERROR] Tests run: 22, Failures: 3, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

Your numbers will differ from run to run; that is the nature of a race. In six runs on our machine
all three tests failed every time, but a race can miss, so don't trust a single green run of a
concurrency test. The failures mean:

- **Money created or destroyed** (`oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock`). Only
  transfers ran, so A + B must stay 2000.00; here it ended at 4590.00.
  `balance = balance.add(amount)` is three steps: read, add, write. Two threads read the same balance, both add, both write, and one write is lost. This
  is a **lost update**, the same anomaly as in a database.
- **Overdraft** (`concurrentWithdrawalsNeverOverdraw`, `concurrentTransfersOutOfOneAccountNeverOverdraw`).
  More withdrawals succeeded than there was money: in round 0, all 16 withdrawals of 1.00 went through
  on an account holding 8.00, and 1394 transfers of 1.00 went out of an account holding 1000.00.
  Two threads both run the balance check, both see enough money, both debit. This is **check-then-act**: the check is only true while nobody else
  can change the balance.

### Step 2: a lock per account

Replace the whole of `Account.java` with:

```java
package com.amigoscode.ledger;

import java.math.BigDecimal;
import java.util.concurrent.locks.ReentrantLock;

/**
 * One row of the ledger. The balance is guarded by {@link #lock}; callers of the mutating
 * methods must hold it. Keeping the lock on the account, not on the ledger, is what lets
 * transfers on unrelated accounts run in parallel.
 */
final class Account {

    private final String id;
    private BigDecimal balance;
    final ReentrantLock lock = new ReentrantLock();

    Account(String id, BigDecimal openingBalance) {
        this.id = id;
        this.balance = openingBalance;
    }

    String id() {
        return id;
    }

    /** Safe to call from anywhere: takes the lock, and ReentrantLock allows re-entry. */
    BigDecimal balance() {
        lock.lock();
        try {
            return balance;
        } finally {
            lock.unlock();
        }
    }

    // The two below assume the caller already holds lock; they are the critical section.

    void credit(BigDecimal amount) {
        assert lock.isHeldByCurrentThread();
        balance = balance.add(amount);
    }

    void debit(BigDecimal amount) {
        assert lock.isHeldByCurrentThread();
        balance = balance.subtract(amount);
    }
}
```

- One `ReentrantLock` per account. A transfer between A and B never waits for a transfer between
  C and D.
- `balance()` takes the lock. Reading a field another thread writes, without a lock, may see an old
  value (visibility). The lock also makes the read see the last write.
- `credit` and `debit` don't lock. They `assert` that the caller already holds the lock: the caller
  must lock **around the check and the write together**, so the lock belongs in `Ledger`. Maven's
  test runner enables `assert`, so a call without the lock fails the test with an `AssertionError`.

### Step 3: lock in the ledger, the obvious way first

`Account` now asserts that the caller holds the lock, so the code does not pass again until
`Ledger` takes it. Make both changes of this step before you run anything.

In `Ledger.java`, replace `deposit` and `withdraw` with:

```java
    public void deposit(String accountId, BigDecimal amount) {
        requirePositive(amount);
        Account account = find(accountId);
        account.lock.lock();
        try {
            account.credit(amount);
        } finally {
            account.lock.unlock();
        }
    }

    public void withdraw(String accountId, BigDecimal amount) {
        requirePositive(amount);
        Account account = find(accountId);
        account.lock.lock();
        try {
            if (account.balance().compareTo(amount) < 0) {
                throw new InsufficientFundsException(accountId);
            }
            account.debit(amount);
        } finally {
            account.lock.unlock();
        }
    }
```

The check (`balance().compareTo`) and the `debit` are now inside one locked section. No other
thread can change the balance between them. `balance()` takes the same lock again: that is fine,
`ReentrantLock` lets the thread that holds it take it again. That is where **reentrancy** matters in
this code.

`lock()` comes right before `try`, and `unlock()` is in `finally`. If anything inside throws,
including `InsufficientFundsException`, the lock is still released.

Now the transfer. Replace it with the version most people write first: lock the sender, then the
receiver.

```java
    public void transfer(String fromId, String toId, BigDecimal amount) {
        requirePositive(amount);
        requireId(fromId);
        requireId(toId);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("cannot transfer to the same account");
        }
        Account from = find(fromId);
        Account to = find(toId);

        from.lock.lock();
        try {
            to.lock.lock();
            try {
                if (from.balance().compareTo(amount) < 0) {
                    throw new InsufficientFundsException(fromId);
                }
                from.debit(amount);
                to.credit(amount);
            } finally {
                to.lock.unlock();
            }
        } finally {
            from.lock.unlock();
        }
    }
```

Run the tests:

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.062 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.048 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.120 s -- in com.amigoscode.ledger.LedgerTest
[ERROR] Tests run: 4, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 20.10 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerConcurrencyTest
[ERROR] Errors:
[ERROR]   LedgerConcurrencyTest.oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock » Timeout oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock() timed out after 20 seconds
[ERROR] Tests run: 22, Failures: 0, Errors: 1, Skipped: 0
[INFO] BUILD FAILURE
```

Look at the time: `LedgerConcurrencyTest` took 20 seconds. The money tests pass now, and
`oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock` **hangs** until `@Timeout` kills it.

That is a **deadlock**:

| | Thread 1: A → B | Thread 2: B → A |
|---|---|---|
| 1 | locks A | locks B |
| 2 | waits for B (held by thread 2) | waits for A (held by thread 1) |
| 3 | waits for ever | waits for ever |

Each holds one lock and waits for the other's. Nothing can move.

**See it with `jstack`** (optional, 5 min, and a good thing to have done once). Run the hanging
test alone and, while it hangs, ask the JVM for its threads from a second terminal:

```bash
./mvnw test -Dtest='LedgerConcurrencyTest#oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock'
```

```bash
jps -l | grep surefire   # the test JVM: note its process id
jstack <pid>
```

```
Found one Java-level deadlock:
=============================
"pool-2-thread-1":
  waiting for ownable synchronizer 0x000000035ceee668, (a java.util.concurrent.locks.ReentrantLock$NonfairSync),
  which is held by "pool-2-thread-14"
"pool-2-thread-14":
  waiting for ownable synchronizer 0x000000035ceee728, (a java.util.concurrent.locks.ReentrantLock$NonfairSync),
  which is held by "pool-2-thread-1"
Java stack information for the threads listed above:
===================================================
"pool-2-thread-1":
	- parking to wait for  <0x000000035ceee668> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)
	at com.amigoscode.ledger.Ledger.transfer(Ledger.java:72)
	at com.amigoscode.ledger.LedgerConcurrencyTest.lambda$oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock$0(LedgerConcurrencyTest.java:43)
"pool-2-thread-14":
	- parking to wait for  <0x000000035ceee728> (a java.util.concurrent.locks.ReentrantLock$NonfairSync)
	at com.amigoscode.ledger.Ledger.transfer(Ledger.java:72)
	at com.amigoscode.ledger.LedgerConcurrencyTest.lambda$oppositeDirectionTransfersConserveMoneyAndDoNotDeadlock$0(LedgerConcurrencyTest.java:44)
Found 1 deadlock.
```

(Shortened: the JDK's own stack lines are left out.)

`pool-2-thread-1` runs A → B (line 43 of the test), `pool-2-thread-14` runs B → A (line 44). Both
are stuck at line 72 of `Ledger.java`, `to.lock.lock()`, each waiting for the lock the other holds.
The other 14 threads are further down the dump, queued at `from.lock.lock()` behind them.

The JVM finds the cycle by itself. "How would you find a deadlock in production?" Take a thread
dump with `jstack` (or `kill -3`) and look for exactly this.

### Step 4: lock in id order

Replace `transfer` with:

```java
    public void transfer(String fromId, String toId, BigDecimal amount) {
        requirePositive(amount);
        requireId(fromId);
        requireId(toId);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("cannot transfer to the same account");
        }
        Account from = find(fromId);
        Account to = find(toId);

        // Global lock order. Without this, A->B and B->A running together deadlock.
        Account first = from.id().compareTo(to.id()) < 0 ? from : to;
        Account second = first == from ? to : from;

        first.lock.lock();
        try {
            second.lock.lock();
            try {
                if (from.balance().compareTo(amount) < 0) { // check-then-act, inside both locks
                    throw new InsufficientFundsException(fromId);
                }
                from.debit(amount);
                to.credit(amount);
            } finally {
                second.lock.unlock();
            }
        } finally {
            first.lock.unlock();
        }
    }
```

Every thread now takes the lock of the account with the **smaller id first**. A → B and B → A both
lock A, then B. The second thread waits for A while holding nothing, so no cycle can form.

The check sits **inside both locks**, and `unlock` runs in `finally`, in reverse order.

```bash
./mvnw test
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.056 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.045 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.112 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.097 s -- in com.amigoscode.ledger.LedgerConcurrencyTest
[INFO] Tests run: 22, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

22 tests, and the concurrency test class finishes in a fraction of a second instead of hanging.

### Step 5: prove "without serialising the whole bank"

The tests so far would also pass with **one** lock for the whole ledger, for example `synchronized`
on `transfer`. The story says "without serialising the whole bank", so prove that too.

In `LedgerConcurrencyTest.java`, add this import:

```java
import java.util.concurrent.locks.ReentrantLock;
```

and add this test above `transfersOnUnrelatedAccountsAllLand`:

```java
    /**
     * "Without serialising the whole bank", proved. The test thread holds A's lock, so a transfer
     * A -> B has to wait. A transfer C -> D shares no account with it and must still go through.
     * With one lock for the whole ledger (or synchronized on transfer) the waiting A -> B holds
     * that lock, C -> D queues behind it, and the get below times out.
     */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void aTransferWaitingForOneAccountDoesNotBlockUnrelatedAccounts() throws Exception {
        Ledger ledger = new Ledger();
        for (String id : List.of("A", "B", "C", "D")) ledger.open(id, new BigDecimal("100.00"));

        ExecutorService pool = Executors.newFixedThreadPool(2);
        ReentrantLock lockOfA = ledger.find("A").lock;
        Future<?> aToB;
        lockOfA.lock();
        try {
            aToB = pool.submit(() -> ledger.transfer("A", "B", BigDecimal.ONE));
            while (!lockOfA.hasQueuedThreads()) Thread.onSpinWait();   // A -> B is now waiting for A

            Future<?> cToD = pool.submit(() -> ledger.transfer("C", "D", BigDecimal.ONE));
            cToD.get(5, TimeUnit.SECONDS);   // a TimeoutException here means the whole ledger is locked
            assertThat(aToB.isDone()).as("A -> B still waits for A's lock").isFalse();
        } finally {
            lockOfA.unlock();
        }
        aToB.get(5, TimeUnit.SECONDS);
        pool.shutdown();

        assertThat(ledger.balance("A")).isEqualByComparingTo("99.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("101.00");
        assertThat(ledger.balance("C")).isEqualByComparingTo("99.00");
        assertThat(ledger.balance("D")).isEqualByComparingTo("101.00");
    }
```

This test does not depend on timing luck:

- The test thread takes A's lock itself (this is why `find` is package-private).
- `hasQueuedThreads()` is true once the A → B transfer is **waiting** for A's lock. The loop waits
  for exactly that moment.
- Then C → D must finish within 5 seconds, while A → B is still stuck.

```bash
./mvnw test
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.060 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.039 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.105 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.063 s -- in com.amigoscode.ledger.LedgerConcurrencyTest
[INFO] Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Break it on purpose: `synchronized`

Add `synchronized` to the transfer method: `public synchronized void transfer(String fromId, ...`.
It is still correct. Run the tests:

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.055 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.041 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.103 s -- in com.amigoscode.ledger.LedgerTest
[ERROR] Tests run: 5, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 5.097 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerConcurrencyTest
[ERROR] Errors:
[ERROR]   LedgerConcurrencyTest.aTransferWaitingForOneAccountDoesNotBlockUnrelatedAccounts:152 » Timeout
[ERROR] Tests run: 23, Failures: 0, Errors: 1, Skipped: 0
[INFO] BUILD FAILURE
```

A → B entered the method, took the ledger's monitor, and waits for A's lock while holding it. C → D
needs the same monitor, so it waits too, although it has nothing to do with A. With ten million
accounts, every transfer in the bank queues behind the slowest one. Remove `synchronized`.

### Step 6: the class comment

Replace the skeleton's comment above `public final class Ledger` with the three sentences you would
say out loud:

```java
/**
 * In-memory ledger with thread-safe transfers.
 *
 * <p>Story 3 in three sentences: each account has its own lock, so unrelated transfers do not
 * queue behind one another; a transfer takes both locks in a global order (by account id), so
 * two threads moving money in opposite directions cannot each hold one lock and wait for the
 * other; and the balance check happens inside the locked section, so two threads cannot both
 * pass it and overdraw.
 */
```

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.379 s -- in com.amigoscode.ledger.Task3ManyThreadsCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

Four checks, not five. The check folder leaves out the test from Step 5: it takes account A's lock
through `find`, which only works if the test knows how your `Ledger` stores its locks. Your own
`LedgerConcurrencyTest` keeps it.

### What to take away

- One lock per account, not per ledger.
- Two locks: always take them in the **same global order** (here, by id). That makes a deadlock
  impossible.
- The check and the write in **one** locked section, or two threads both pass the check.
- `lock()` before `try`, `unlock()` in `finally`.
- Write the concurrency test first, and watch it fail. A test you never saw fail proves nothing.

---

## Task 4: One Extension: the Idempotency Key (20 min)

`INTERVIEW_TASKS.md` offers four extensions. The solution does the **idempotency key**: a retried
payment that moves money twice is a classic fintech bug. There are short notes on the other three
at the end of this task.

**The idea:** a client sends a transfer, the answer gets lost, the client sends it again. With a
key, the second request returns the first answer and moves no money.

### Step 1: the receipt

Create `TransferReceipt.java`:

```java
package com.amigoscode.ledger;

/** Outcome of an idempotent transfer. Replaying the key returns the same receipt. */
public record TransferReceipt(String idempotencyKey, boolean succeeded, String reason) {

    static TransferReceipt success(String key) {
        return new TransferReceipt(key, true, null);
    }

    static TransferReceipt failure(String key, String reason) {
        return new TransferReceipt(key, false, reason);
    }
}
```

A `record` gives `equals`, so a test can check that the replay returned **the same** receipt.

### Step 2: the keyed transfer

In `Ledger.java`, add a second map under `accounts`:

```java
    private final Map<String, TransferReceipt> receipts = new ConcurrentHashMap<>();
```

and add this method after `transfer`:

```java
    /**
     * Story 4, idempotency key. The first call with a key performs the transfer and records
     * the outcome; every later call with the same key returns that outcome without touching
     * balances. computeIfAbsent makes "check the key, then transfer" a single atomic step, so
     * two replays racing each other still move money once.
     *
     * <p>Only a transfer that was really attempted is remembered: success, or not enough money.
     * A bad request (bad amount, same account, unknown account) throws as it does without a
     * key, so the caller gets the same error either way, and computeIfAbsent stores nothing
     * when its function throws.
     */
    public TransferReceipt transfer(String idempotencyKey, String fromId, String toId, BigDecimal amount) {
        requireId(idempotencyKey);
        return receipts.computeIfAbsent(idempotencyKey, key -> {
            try {
                transfer(fromId, toId, amount);
                return TransferReceipt.success(key);
            } catch (InsufficientFundsException e) {
                return TransferReceipt.failure(key, e.getMessage());
            }
        });
    }
```

- **`computeIfAbsent`** runs the function only if the key has no value yet, and stores the result.
  On a `ConcurrentHashMap` this is **atomic per key**: if eight threads call it with the same key at
  once, one runs the transfer and the other seven wait, then get its receipt.
- **What is remembered.** Success, and "not enough money", are real outcomes: the same request will
  always get the same answer. A bad request (unknown account, zero amount) is not caught here: it
  throws exactly as it does without a key. When the function throws, `computeIfAbsent` stores
  nothing, so the client can fix the request and send it again with the same key.

### Step 3: the tests

Create `LedgerIdempotencyTest.java`:

```java
package com.amigoscode.ledger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Story 4, the idempotency-key extension. */
class LedgerIdempotencyTest {

    Ledger ledger;

    @BeforeEach
    void setUp() {
        ledger = new Ledger();
        ledger.open("A", new BigDecimal("100.00"));
        ledger.open("B", new BigDecimal("0"));
    }

    @Test
    void replayingTheSameKeyDoesNotMoveMoneyTwice() {
        TransferReceipt first = ledger.transfer("req-1", "A", "B", new BigDecimal("30.00"));
        TransferReceipt replay = ledger.transfer("req-1", "A", "B", new BigDecimal("30.00"));

        assertThat(first.succeeded()).isTrue();
        assertThat(replay).isEqualTo(first);
        assertThat(ledger.balance("A")).isEqualByComparingTo("70.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("30.00");
    }

    @Test
    void aFailedTransferIsRememberedToo() {
        TransferReceipt first = ledger.transfer("req-2", "A", "B", new BigDecimal("500.00"));
        ledger.deposit("A", new BigDecimal("1000.00"));
        TransferReceipt replay = ledger.transfer("req-2", "A", "B", new BigDecimal("500.00"));

        assertThat(first.succeeded()).isFalse();
        assertThat(replay).isEqualTo(first);              // still the original outcome
        assertThat(ledger.balance("B")).isEqualByComparingTo("0");
    }

    /**
     * Only a real attempt is remembered. An unknown account is a bad request: it throws exactly
     * as it does without a key, and nothing is stored, so the same key works once the request is
     * fixed (here: once the account exists).
     */
    @Test
    void aBadRequestThrowsAndIsNotRemembered() {
        assertThatThrownBy(() -> ledger.transfer("req-4", "A", "C", new BigDecimal("30.00")))
            .isInstanceOf(AccountNotFoundException.class);
        assertThatThrownBy(() -> ledger.transfer("req-4", "A", "B", BigDecimal.ZERO))
            .isInstanceOf(IllegalArgumentException.class);

        ledger.open("C", BigDecimal.ZERO);
        TransferReceipt retry = ledger.transfer("req-4", "A", "C", new BigDecimal("30.00"));

        assertThat(retry.succeeded()).isTrue();
        assertThat(ledger.balance("A")).isEqualByComparingTo("70.00");
        assertThat(ledger.balance("C")).isEqualByComparingTo("30.00");
    }

    @Test
    void aMissingOrBlankKeyIsRejected() {
        assertThatThrownBy(() -> ledger.transfer(null, "A", "B", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> ledger.transfer(" ", "A", "B", BigDecimal.ONE)).isInstanceOf(IllegalArgumentException.class);
        assertThat(ledger.balance("A")).isEqualByComparingTo("100.00");
    }

    @Test
    void racingReplaysStillMoveMoneyOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<TransferReceipt>> results = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return ledger.transfer("req-3", "A", "B", new BigDecimal("10.00"));
            }));
        }
        start.countDown();
        for (Future<TransferReceipt> r : results) assertThat(r.get().succeeded()).isTrue();
        pool.shutdown();

        assertThat(ledger.balance("A")).isEqualByComparingTo("90.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("10.00");
    }

    /**
     * The race above has a small window and one try can miss it. Fifty keys, each sent by eight
     * threads at once, give a "get, then transfer, then put" version fifty chances to move money
     * twice. computeIfAbsent never does.
     */
    @Test
    void fiftyKeysEachRacedByEightThreadsMoveMoneyOncePerKey() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        for (int k = 0; k < 50; k++) {
            String key = "race-" + k;
            CountDownLatch start = new CountDownLatch(1);
            List<Future<TransferReceipt>> results = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                results.add(pool.submit(() -> {
                    start.await();
                    return ledger.transfer(key, "A", "B", BigDecimal.ONE);
                }));
            }
            start.countDown();
            for (Future<TransferReceipt> r : results) assertThat(r.get().succeeded()).isTrue();
        }
        pool.shutdown();

        assertThat(ledger.balance("A")).isEqualByComparingTo("50.00");
        assertThat(ledger.balance("B")).isEqualByComparingTo("50.00");
    }
}
```

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.059 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.040 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.108 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.055 s -- in com.amigoscode.ledger.LedgerConcurrencyTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.012 s -- in com.amigoscode.ledger.LedgerIdempotencyTest
[INFO] Tests run: 29, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

29 tests, the same as `git checkout solutions/ledger`.

### Break it on purpose: get, then put

Replace the body of the keyed `transfer` (everything after `requireId(idempotencyKey);`) with the
version that looks the same but is not atomic:

```java
        TransferReceipt earlier = receipts.get(idempotencyKey);
        if (earlier != null) {
            return earlier;
        }
        TransferReceipt receipt;
        try {
            transfer(fromId, toId, amount);
            receipt = TransferReceipt.success(idempotencyKey);
        } catch (InsufficientFundsException e) {
            receipt = TransferReceipt.failure(idempotencyKey, e.getMessage());
        }
        receipts.put(idempotencyKey, receipt);
        return receipt;
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.051 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.039 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.099 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.057 s -- in com.amigoscode.ledger.LedgerConcurrencyTest
[ERROR] Tests run: 6, Failures: 2, Errors: 0, Skipped: 0, Time elapsed: 0.022 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerIdempotencyTest
[ERROR] Failures:
[ERROR]   LedgerIdempotencyTest.fiftyKeysEachRacedByEightThreadsMoveMoneyOncePerKey:120
expected: 50.00
 but was: 48.00
[ERROR]   LedgerIdempotencyTest.racingReplaysStillMoveMoneyOnce:93
expected: 90.00
 but was: 60.00
[ERROR] Tests run: 29, Failures: 2, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

Two threads both `get` null, both transfer, both `put`. Eight replays of `req-3` moved 10.00 four
times (A ended at 60.00, not 90.00), and two of the fifty raced keys moved money twice. This is
check-then-act again, on the map this time. `computeIfAbsent` makes it one step. Put it back.

### Break it on purpose: remember every failure

Widen the `catch` to `catch (InsufficientFundsException | AccountNotFoundException | IllegalArgumentException e)`:

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.057 s -- in com.amigoscode.ledger.LedgerTest$Story2Transfer
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.043 s -- in com.amigoscode.ledger.LedgerTest$Story1Accounts
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.108 s -- in com.amigoscode.ledger.LedgerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.073 s -- in com.amigoscode.ledger.LedgerConcurrencyTest
[ERROR] Tests run: 6, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.016 s <<< FAILURE! -- in com.amigoscode.ledger.LedgerIdempotencyTest
[ERROR] Failures:
[ERROR]   LedgerIdempotencyTest.aBadRequestThrowsAndIsNotRemembered:58
Expecting code to raise a throwable.
[ERROR] Tests run: 29, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

"Expecting code to raise a throwable": the transfer to the unknown account C no longer throws, it
returns a failed receipt and stores it. That receipt is now the answer for `req-4` **for ever**:
the client opens C, retries with the same key, and still gets "no such account". It also gets a
different answer with a key than without one. Put the narrow `catch` back.

### In production

The `receipts` map lives in memory, so it is lost on restart and grows for ever. In a real service
the key goes into Postgres, in a table with a **unique constraint** on the key, written in the same
transaction as the transfer; or into Redis with a TTL (for example 24 hours). The
[Idempotency](../concepts/junior-mid/08-idempotency/) concept project builds exactly that.

### The other three extensions, briefly

- **Transaction history.** Keep a `List` per account and append to it inside the same locked
  section as the balance change, so history and balance never disagree. Return
  `List.copyOf(...)`, so callers cannot change it.
- **Daily withdrawal limit.** Inject a `java.time.Clock` into `Ledger`, keep "withdrawn today" per
  account, reset it when `LocalDate.now(clock)` changes. In tests, use `Clock.fixed(...)` and move
  it a day forward.
- **Result type instead of exceptions.** `sealed interface TransferResult permits Success,
  InsufficientFunds, AccountNotFound`, each a `record`, and the caller uses a `switch` with
  pattern matching; the compiler checks that every case is handled.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.252 s -- in com.amigoscode.ledger.Task4IdempotencyKeyCheck
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- An idempotency key turns "at least once" delivery into "exactly once" effect.
- "Look up the key, then transfer" must be one atomic step: `computeIfAbsent`.
- Remember real outcomes, not bad requests.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), with the answer each test
backs up. Say them out loud until they come without notes.

**Why not `synchronized` on the transfer method? What does it cost with ten million accounts?**
It is correct, but it makes the whole ledger one queue: one transfer at a time, on one core, however
many accounts there are. Two customers who share nothing wait for each other, and one slow transfer
stops every other. With ten million accounts almost no two transfers touch the same account, so
almost all of that waiting is for nothing. Task 3's break-it shows C → D blocked behind A → B. Locks
per account let unrelated transfers run in parallel.

**Why acquire locks in id order? What else prevents the deadlock?**
A deadlock needs a cycle: thread 1 holds A and waits for B, thread 2 holds B and waits for A. If
every thread takes locks in the same global order, the cycle cannot form (Task 3, step 3 vs step 4).
The other option is `tryLock(timeout)`: if the second lock is not free in time, release the first,
wait a little (random), and try again. It works, but under load threads can keep backing off and
retrying (livelock), and the code is harder. Ordering is simpler.

**Where does reentrancy matter in your code?**
`Account.balance()` takes the account's lock. `withdraw` and `transfer` call it while they already
hold that lock. `ReentrantLock` lets the owning thread take it again (it counts how many times, and
`unlock` must be called as often). A non-reentrant lock would make the thread wait for itself, for
ever. Java's `synchronized` is reentrant too.

**What does `ConcurrentHashMap.computeIfAbsent` guarantee that `get` then `put` does not?**
That "is the key there? if not, compute and store" happens **once per key, atomically**. Other
threads asking for the same key wait until the value is stored, then get it. With `get` then `put`,
two threads can both see "absent", both run the transfer, and both `put` (Task 4's break-it). The
cost: while the function runs, other keys in the same **bin** (bucket) of the map wait too, so keep
the function short.

**How would this look in Postgres? Which isolation level fixes the lost update? Pessimistic or
optimistic, and when each?**
At the default `READ COMMITTED`, read-then-write in Java loses updates exactly like Task 3, step 1.
Three fixes:
- **Pessimistic:** `SELECT ... FOR UPDATE` on both rows, **in id order**, then update. Same idea as
  the account locks here.
- **One statement:** `UPDATE accounts SET balance = balance - ? WHERE id = ? AND balance >= ?` and
  check the row count. The database does the check and the write atomically.
- **Optimistic:** a `version` column; `UPDATE ... WHERE id = ? AND version = ?`. 0 rows means
  someone else won: retry. Good when conflicts are rare, bad on a hot row.

`REPEATABLE READ` also stops the lost update, but by failing the second transaction (SQLSTATE
`40001`), which the application must retry. A ledger usually stays at `READ COMMITTED` and uses
`FOR UPDATE` or the one-statement update. [`sql-transfer`](../sql-transfer/) shows each one
happening.

**What is a lost update, a dirty read, a phantom read?**
- **Lost update:** two transactions read the same value, both write a new value computed from it,
  and the second write erases the first (Task 3, step 1, in Java).
- **Dirty read:** reading data another transaction wrote but has not committed. If it rolls back,
  you used a value that never existed. Only `READ UNCOMMITTED` allows it.
- **Phantom read:** running the same query twice in one transaction and getting **new rows** the
  second time, because another transaction inserted rows that match the `WHERE`.

**What is DDD? Which of your classes is the aggregate? What is CQRS?**
**DDD** (Domain-Driven Design) means the code is modelled on the business: its words (account,
transfer, ledger) and its rules. An **aggregate** is a group of objects changed together as one unit,
which protects its own rules. Here `Account` is the aggregate: it owns the balance, and the rule
"never negative" is protected under its lock. A transfer changes two aggregates, so it is
coordinated outside them, in `Ledger` (a domain service). **CQRS** (Command Query Responsibility
Segregation) means the model that changes data (commands: `transfer`, `deposit`) is separate from
the model that reads it (queries: balance, history, reports), often with a different store for
reads, updated from the writes.

---

## Going Further

The concept projects take the same ideas into Spring Boot and a real database:

- [Thread safety](../concepts/junior-mid/06-thread-safety/): shared state in a singleton bean, lost
  updates, check-then-act
- [Locking](../concepts/junior-mid/07-locking/): optimistic vs pessimistic, with JPA
- [Idempotency](../concepts/junior-mid/08-idempotency/): the key, stored in Postgres
- [Isolation levels](../concepts/junior-mid/09-isolation-levels/): every level, every anomaly
- [Money as double](../concepts/junior-mid/13-money-as-double/): why `BigDecimal`, and rounding
- [`sql-transfer`](../sql-transfer/): this exact transfer, in SQL
