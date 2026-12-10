# Interview Tasks — Ledger

Tasks are **sequential user stories**, given one at a time, each finished with tests before the
next is revealed. The candidate does not see the list in advance. Budget **35 minutes** for tasks
1 to 3, then task 4 if time remains, then 20 minutes of questions.

Grade on: clarifying before coding, a working MVP per task, tests with edge cases, SOLID and
naming, thread safety, and talking through the reasoning throughout.

Stuck, or short on time? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) gives you the
code, the tests, the expected output and the explanation, step by step. Guided, the four tasks and
the questions take about two hours.

Done with a task? `./mvnw test -Dcheck=1` (or `2`, `3`, `4`, `all`) runs the official checks for it:
the worked solution's tests, kept in `checks/`. Write your own tests first; the checks are there to
catch what yours missed. They expect the exceptions listed in
[What the checks expect](#what-the-checks-expect), at the end of this file.

---

## Task 1: Accounts (8 min)

**Story:** *As a customer I can open an account with an id and an opening balance, deposit,
withdraw and check my balance.*

**What to do:**
1. Implement `open`, `balance`, `deposit`, `withdraw` on `Ledger`
2. Model an `Account`; keep money as `BigDecimal`
3. Write the tests first where it is cheap

**Acceptance Criteria:**
- Duplicate id is rejected, and the first account keeps its balance
- Unknown id is rejected on every operation
- Zero or negative amounts are rejected; a negative opening balance is rejected
- A null or blank id, a null amount or a null opening balance is rejected with a clear exception,
  never a `NullPointerException`
- Withdrawal larger than the balance is rejected and changes nothing
- Withdrawing exactly the balance works

**Hints:**
- Two clarifying questions worth asking: "Can the opening balance be zero?" and "What should an
  unknown account do: exception or empty result?"
- `ConcurrentHashMap.putIfAbsent` gives you duplicate detection in one step

---

## Task 2: Transfer (8 min)

**Story:** *As a customer I can transfer an amount from my account to another. Either both
balances change or neither does.*

**What to do:**
1. Implement `transfer(fromId, toId, amount)`
2. Reuse the validation from task 1

**Acceptance Criteria:**
- Transfer to the same account is rejected
- Insufficient funds leaves **both** accounts untouched
- Unknown source or destination is rejected before anything changes: **both** balances stay the same
- Non-positive or missing amounts, and missing account ids, are rejected
- Transferring exactly the whole balance works

**Hints:**
- Check everything you can before touching either balance

---

## Task 3: Many Threads (15 min, the one that decides the interview)

**Story:** *The ledger will be called by many threads at once. Transfers between the same two
accounts in both directions must never deadlock, never lose money and never overdraw.*

**What to do:**
1. Make `Ledger` thread-safe without serialising the whole bank
2. Prove it with a test: 16 threads, half transferring A to B and half B to A, thousands of times

**Acceptance Criteria:**
- Total money across A and B is unchanged after the run
- No balance is ever negative
- The test completes (a deadlock shows up as a timeout)
- Many threads transferring or withdrawing from one account move exactly the money that was there,
  never more
- A test proves unrelated accounts are not serialised: while one transfer waits for account A's
  lock, a transfer between C and D still completes
- The candidate can explain why `synchronized` on the transfer method is not the answer

**Hints:**
- A lock per account, not per ledger
- Two accounts, two locks: acquire them in a **global order** (by id), or two threads moving money
  in opposite directions each hold one and wait for the other
- The balance check must be inside the locked section, or two threads both pass it
- `ReentrantLock` is reentrant: reading the balance under the lock you already hold is fine, and
  saying so is worth a point
- A `ReadWriteLock` is a trap here; a transfer is a write on both sides
- Before fixing the order, run the naive version once and watch it hang. That is the story to tell

---

## Task 4: One Extension (remaining time)

Pick one:

- **Idempotency key.** `transfer(key, from, to, amount)`: replaying the same key returns the first
  result and does not move money twice, even when the replays race each other. `computeIfAbsent`
  makes "check the key, then transfer" one atomic step. Remember only real attempts (success, not
  enough money): a bad request (unknown account, bad amount) throws as it does without a key, and is
  not stored. A missing or blank key is rejected. In production the key map lives in Postgres or
  Redis with a TTL.
- **Transaction history.** `history(id)` returns an immutable list, appended inside the same lock as
  the balance change so history and balance never disagree.
- **Daily withdrawal limit.** No more than 1000 per account per calendar day. Inject a `Clock`.
- **Result type instead of exceptions.** A sealed `TransferResult` with `Success`,
  `InsufficientFunds`, `AccountNotFound`, matched with a `switch`.

---

## Questions to Ask Afterwards (20 min)

- Why not `synchronized` on the transfer method? What does it cost with ten million accounts?
- Why acquire locks in id order? What else prevents the deadlock? (`tryLock` with timeout)
- Where does reentrancy matter in your code?
- What does `ConcurrentHashMap.computeIfAbsent` guarantee that `get` then `put` does not?
- How would this look in Postgres? Which isolation level fixes the lost update? Pessimistic
  (`SELECT ... FOR UPDATE`) or optimistic (version column), and when each? (See
  `sql-transfer`.)
- What is a lost update, a dirty read, a phantom read?
- What is DDD? Which of your classes is the aggregate? What is CQRS?

## Tips for Interviewers

- Reveal tasks one at a time, in the chat, as text. Do not answer "how should I do it"; answer
  "what should happen when".
- If the candidate starts typing before asking anything, note it. Clarifying first is graded.
- In task 3, if they reach for `synchronized` on the method, accept it as an MVP and ask about
  scale; the per-account lock is the expected refinement.
- The deadlock is the trap. If they lock in caller order and the test hangs, let them find it.
- Rejection feedback in real reports was specific: a deadlock left in, "vague" database answers,
  and not knowing terms (DDD, CQRS, "buckets" for HashMap). Probe those three.

## What the checks expect

The checks only call the methods in the skeleton's `Ledger`, plus the keyed transfer for Task 4.
These are the names and exception types they expect, all in `com.amigoscode.ledger`.

**Task 1**
- `AccountNotFoundException` and `InsufficientFundsException`, both unchecked (extend
  `RuntimeException`).
- An unknown id throws `AccountNotFoundException` from `balance`, `deposit` and `withdraw`.
  `balance(null)` throws it too.
- Bad input throws `IllegalArgumentException`: a duplicate id (the message names the id), a null
  or blank id in `open`, a null or negative opening balance, a null, zero or negative amount.
- Withdrawing more than the balance throws `InsufficientFundsException`.

**Task 2**
- `transfer` throws `IllegalArgumentException` for the same account twice, a null or blank id, or
  a null, zero or negative amount; `AccountNotFoundException` for an unknown account; and
  `InsufficientFundsException` when the sender has too little.

**Task 3**
- Nothing new. A transfer or withdrawal that finds too little money throws
  `InsufficientFundsException`, as before. The solution also has a test that unrelated accounts
  are not serialised. It holds account A's lock from the test, so it needs to know how your
  `Ledger` stores its locks. It is not a check: write that test yourself.

**Task 4** (the idempotency key extension only; skip `-Dcheck=4` and `all` if you picked another)
- `public TransferReceipt transfer(String idempotencyKey, String fromId, String toId, BigDecimal amount)`.
- `TransferReceipt` has `boolean succeeded()`, and a replay returns a receipt equal to the first
  one (a `record` gives you that).
- Not enough money returns a receipt with `succeeded()` false; it does not throw. A bad request
  throws exactly as it does without a key. A null or blank key throws `IllegalArgumentException`.
