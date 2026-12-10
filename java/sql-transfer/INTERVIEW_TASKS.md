# Interview Tasks — SQL Transfer

Sequential, but this one is study rather than a timed round: the point is to watch each anomaly
happen and each fix work. Do all five, then answer the questions at the end in full sentences.

Stuck, or short on time? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) gives you the
code, the tests, the expected output and the explanation, step by step. Guided, the five tasks take
about two hours.

Done with a task? `./mvnw test -Dcheck=1` (or `2` to `5`, or `all`) runs the official checks for it:
the worked solution's tests, kept in `checks/`. Write your own tests first; the checks are there to
catch what yours missed. They call the methods listed in "What the checks expect" at the end of
this file, so use those names.

---

## Task 1: The Naive Transfer (25 min)

**Story:** *`transferNaive(from, to, amount)`: in one transaction, read the sender's balance, fail
if it is too low, debit the sender, credit the receiver, commit.*

**What to do:**
1. Plain JDBC: `PreparedStatement`, `commit()` / `rollback()` (autocommit is already off)
2. Test single-threaded first

**Acceptance Criteria:**
- Balances move
- Insufficient funds rolls back both sides
- Unknown account rolls back: an unknown receiver must not leave the sender debited
- A transfer to the same account is rejected, as is a zero, negative or missing amount. These
  rules apply to every variant you write in later tasks

---

## Task 2: Reproduce the Lost Update (15 min)

**Story:** *Two transfers from the same account run at the same time. With the naive version,
money disappears or is created.*

**What to do:**
1. Use `TwoSessions.run(db, (s1, s2) -> ...)`: session 1 reads, session 2 reads, session 1 writes
   and commits, session 2 writes and commits
2. Assert the **wrong** final balances so the test documents the bug

**Acceptance Criteria:**
- Both sessions read 100
- After both commit, A shows only the second debit and B received both credits
- The same script at `REPEATABLE READ` fails session 2 with SQLSTATE `40001` instead, and A keeps
  session 1's write

**Hints:**
- This is the anomaly to name: **lost update**. `READ COMMITTED` allows it because each statement
  sees the latest commit, but nothing ties session 2's read to its write

---

## Task 3: Pessimistic Locking (25 min)

**Story:** *`transferPessimistic(...)`: lock both rows with `SELECT ... FOR UPDATE` **in id
order** before reading balances.*

**What to do:**
1. Rerun the task 2 script. Session 2's `FOR UPDATE` now blocks until session 1 commits
2. Write a second script where the two sessions lock in opposite orders and observe what the
   database does about the deadlock

**Acceptance Criteria:**
- Session 2 is still waiting 300 ms after session 1 took the lock, then reads the committed value
- Opposite lock order: the database fails at least one side (H2 tells one session "Deadlock
  detected" and times the other out after its 5-second `LOCK_TIMEOUT`; Postgres reports "deadlock
  detected" within about a second)

---

## Task 4: Optimistic Locking (30 min)

**Story:** *`transferOptimistic(...)`: read `balance` and `version`, then
`UPDATE ... SET balance = ?, version = version + 1 WHERE id = ? AND version = ?`. If the update
touches 0 rows, someone else won: roll back and retry (bounded).*

**Acceptance Criteria:**
- In the task 2 script, session 2's conditional update matches 0 rows
- The full method retries after a real conflict (another session commits a new version while it
  waits) and lands on the right balance
- The retry is bounded: when the attempts run out it gives up and changes nothing
- Four real threads transferring in both directions conserve money (see the README for what this
  test taught the solution)

---

## Task 5: One-Statement Transfer (15 min, bonus)

**Story:** *`UPDATE accounts SET balance = balance - ? WHERE id = ? AND balance >= ?` and check
the row count.*

**Acceptance Criteria:**
- 0 rows updated means "not enough money" or "no such account": report the right one
- Explain why this is safe without an explicit lock (a single `UPDATE` is atomic: the database
  locks the row, re-evaluates the `WHERE` against the current committed value, and applies it)
- Explain why it still deadlocks in opposite directions unless rows are written in id order

---

## What the checks expect

The checks (`./mvnw test -Dcheck=N`) script two sessions step by step, so besides the three
transfer methods in the skeleton they call a few small SQL helpers. Put them all in `Transfers`.
Each helper runs on the `Connection` it is given and does not commit.

**Task 1**
- `public static BigDecimal readBalance(Connection c, String id) throws SQLException`
- `public static void writeBalance(Connection c, String id, BigDecimal balance) throws SQLException`
- `public static void naiveSteps(Connection c, String fromId, String toId, BigDecimal amount) throws SQLException`:
  the naive read, check, debit, credit, without the commit
- An unknown account throws `IllegalArgumentException` with a message containing
  `no such account: <id>`, from `readBalance` and from every transfer
- A transfer to the same account throws `IllegalArgumentException` with a message containing
  `same account`. A zero, negative or `null` amount throws `IllegalArgumentException`
- Not enough money throws `InsufficientFundsException`. A transfer of the whole balance is allowed

**Task 2:** nothing new. The checks use `readBalance` and `writeBalance`.

**Task 3**
- `public static BigDecimal lockAndRead(Connection c, String id) throws SQLException`: the
  `SELECT ... FOR UPDATE` read

**Task 4**
- `public record Versioned(BigDecimal balance, int version)`, inside `Transfers`
- `public static Versioned readVersioned(Connection c, String id) throws SQLException`
- `public static boolean writeIfVersion(Connection c, String id, BigDecimal balance, int expectedVersion) throws SQLException`:
  the conditional `UPDATE` that also adds 1 to `version`. Returns `true` when it changed the row
- A second constructor, `Transfers(Database db, int maxOptimisticAttempts)` (package-private is
  fine), so a check can set the retry budget to 1. When the attempts run out, `transferOptimistic`
  throws `IllegalStateException` with a message containing `gave up after <attempts>`
- A transfer adds 1 to the version of both rows

**Task 5**
- `public void transferOneStatement(String fromId, String toId, BigDecimal amount)`. The skeleton
  does not have it, so `-Dcheck=5` only compiles once you add it

---

## Questions to Ask Afterwards

- Name the four isolation levels and the anomaly each one still allows.
- Postgres default is `READ COMMITTED`. What changes at `REPEATABLE READ`? At `SERIALIZABLE`?
  Which one would you use for the transfer, and what does your application do on error `40001`?
- `FOR UPDATE` vs `FOR SHARE`? What is `SKIP LOCKED` for?
- How does Postgres detect a deadlock, and what does the application do when it gets one?
- Pessimistic or optimistic for a bank ledger? Why? (Hot rows, held locks, retries)
- Where would you put an index on this table, and why is `balance` not a candidate?

## Tips for Interviewers

- This is the round where candidates get rejected for "answers too vague". Push for the concrete: which
  statement, which lock, which error code, what the retry looks like.
