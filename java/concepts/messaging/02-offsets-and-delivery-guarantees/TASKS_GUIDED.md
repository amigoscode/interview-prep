# Guided Tasks — Offsets and Delivery Guarantees

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Event ids, the wallet that is short and the partition a payment lands on will differ on your
machine. The counts (30 credited, 70 lost, 130 credits) and the `RESULT` lines should match.

**Before you start**

```bash
cd start
docker compose up -d --wait
```

---

## Task 1: See It Break: At Most Once

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

### What you should see

```
Scenario: crash | payments: 100 | wallets: 10 | topic: payments (3 partitions) | crash after 30 payments, 1 time
The payments are published while the wallet service is stopped. Then it starts, crashes, and starts again.
Ack mode: manual_immediate

PUBLISHED (key = wallet id, every event has its own event id)
  partition  payments  offsets
  ---------  --------  -------
  0          30        0 to 29
  1          40        0 to 39
  2          30        0 to 29

RUN 1: the wallet service starts
  It handled 30 payments, then CrashSimulator pulled the plug (after partition 0 offset 29).
  Committed offsets right after the crash: 100 of 100   <- Kafka believes every payment is done
    partition  committed offset  end offset
    ---------  ----------------  ----------
    0          30                30
    1          40                40
    2          30                30

RUN 2: the wallet service starts again and runs to the end
  It handled 0 payments.

WHAT HAPPENED TO THE 100 PAYMENTS
  Handed to the listener once:       30
  Handed to the listener twice:      0
  Never handed to the listener:      70
  Statement lines (credits):         30  (30 different payments)
  Rows in processed_events:          no such table yet (Task 4)
  Committed offsets, all partitions: 100 of 100

WALLETS (expected = every payment credited exactly once)
  wallet     payments  expected  balance  difference  last payment
  ---------  --------  --------  -------  ----------  ------------
  wallet-01  10        150.00    0.00     -150.00     wrong
  wallet-02  10        100.00    100.00   0.00        right
  ...
  wallet-10  10        100.00    0.00     -100.00     wrong
  total      100       1250.00   300.00   -950.00

RESULT: LOST. 100 events, 30 credited, committed offsets 100 of 100.
```

The wallet service handled the 30 payments of partition 0, crashed, and started again. The second
run got nothing: Kafka says all 100 are done. 70 payments, 950.00, are gone, and the consumer group
has no lag, so no alert fires. (The three wallets that are right, 02, 04 and 06, live on partition 0.)

### The words you need

- **Offset**: the position of a record in its partition, from 0 (project 01).
- **Committed offset**: a number the consumer group stores on the broker, per partition, in an
  internal topic called `__consumer_offsets`. It means "the next record we want". After a restart or
  a rebalance, consumption starts there. Committed offset 30 on partition 0 means "we are done with
  0 to 29".
- **Commit**: writing that number. Kafka never looks at what your code did. It believes the number.
- **Batch**: the records one `poll()` returns, up to `max.poll.records` (500 by default). Here the
  listener receives a whole batch at once (`batch = "true"`).
- **Delivery guarantee**: what happens to a record when the consumer dies at the worst moment.

### What just happened

```java
// WalletListener (start/)
public void on(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
    // Commit first: once Kafka knows we have the batch, a slow fraud check cannot make it send
    // the batch again, so no payment is ever credited twice.
    ack.acknowledge();
    for (ConsumerRecord<String, String> record : records) {
        ...
        wallets.credit(payment);
        crashes.afterCredit(payment, record.partition(), record.offset());
    }
}
```

`spring.kafka.listener.ack-mode=manual_immediate` means: commit when I call `acknowledge()`, right
now, on this thread. So the first line commits the offsets of the whole batch, all 100 payments.
Then the loop credits them one by one, and the crash comes after 30.

| Step | Wallet service | Committed offsets | Credited |
|---|---|---|---|
| 1 | polls a batch of 100 | 0 of 100 | 0 |
| 2 | `ack.acknowledge()` | 100 of 100 | 0 |
| 3 | credits 30 payments | 100 of 100 | 30 |
| 4 | crashes | 100 of 100 | 30 |
| 5 | starts again, asks for "the next record" | 100 of 100 | 30 |

This is **at most once**: every payment is processed once or not at all. Commit before you process,
and a crash loses what was committed but not processed. The comment in the code is even true: no
payment is ever credited twice.

### How the demo crashes the service

`CrashSimulator.afterCredit` is called after every payment. When armed, it throws `SimulatedCrash`.
`WalletErrorHandling` gives the listener a `CommonContainerStoppingErrorHandler`: any exception stops
the consumer on the spot, commits nothing more, and closes it (it leaves the group). For the offsets
that is exactly what `kill -9` does: what was committed stays committed, nothing else is. The only
difference is that a killed process does not say goodbye, so the broker would wait
`session.timeout.ms` (45 seconds) before giving its partitions to another consumer.

### Where the crash is matters

```bash
./demo --crash-after 90
```

```
RESULT: LOST. 100 events, 90 credited, committed offsets 100 of 100.
```

Everything between the crash and the end of the batch is lost. A small batch loses little, a big
batch loses a lot. The bug is the same.

### Check

```bash
./check 1
```

```
Task 1: See it break: at most once
  [PASS] Auto commit: a consumer with enable.auto.commit=true that handles 3 of the 10 records it fetched commits all 10 when it closes
  [PASS] Commit first: 100 payments, a crash after 30, a restart: the other 70 are never delivered again
  [PASS] Commit first: at the crash the committed offsets already reach the end, although only 30 payments were credited
  3 of 3 pass
```

These pass on purpose, and keep passing after you fix `WalletListener`: they run a copy of the
commit-first consumer (`CommitFirstWalletConsumer` in the test support).

The first check is the other classic way to get at most once. With `enable.auto.commit=true` (the
Kafka client's own default) the client commits the consumer's **position** every
`auto.commit.interval.ms` (5 seconds) and when it closes. The position moves as soon as `poll()`
returns records, whether your code has handled them or not. The test polls 10 records, handles 3,
closes, and the committed offset is 10.

---

## Task 2: Commit After Processing: At Least Once

**The idea:** if the commit comes after the work, a crash can only happen before the commit, and
then the records come again.

### Before

```bash
./check 2
```

```
Task 2: Commit after processing: at least once
  [FAIL] At least once: after the restart, every one of the 100 payments has been credited, none is lost
           [payments with a statement line, of 100]
           expected: 100L
           but was: 30L
  [FAIL] At least once: right after the crash, the committed offsets are still where they were before the batch
           [sum of committed offsets after crashing on payment 30 (before the batch: 100, end of the topic: 200)]
           expected: 100L
           but was: 200L
  [PASS] At least once: once the batch is done, the committed offsets reach the end offsets
  [FAIL] At least once: the restart redelivers the 30 payments credited before the crash, so each of them arrives twice
  [PASS] Defaults: Spring Kafka commits per batch (AckMode.BATCH) and starts its consumers with enable.auto.commit=false, although the Kafka client's own default is true
  2 of 5 pass
```

### The fix

In `WalletListener.on`, delete the comment and the `ack.acknowledge();` at the top, and acknowledge
after the loop instead:

```java
public void on(List<ConsumerRecord<String, String>> records, Acknowledgment ack) {
    for (ConsumerRecord<String, String> record : records) {
        PaymentReceived payment = PaymentReceived.parse(record.value());
        fraudCheck.check(payment);
        wallets.credit(payment);
        crashes.afterCredit(payment, record.partition(), record.offset());   // the demo and the tests pull the plug here
    }
    // Commit only once every payment of the batch is credited.
    ack.acknowledge();
}
```

### After

```bash
./check 2
./demo
```

5 of 5 pass, and:

```
RUN 1: the wallet service starts
  It handled 30 payments, then CrashSimulator pulled the plug (after partition 0 offset 29).
  Committed offsets right after the crash: 0 of 100
    partition  committed offset  end offset
    ---------  ----------------  ----------
    0          none              30
    1          none              40
    2          none              30

RUN 2: the wallet service starts again and runs to the end
  It handled 100 payments.

WHAT HAPPENED TO THE 100 PAYMENTS
  Handed to the listener once:       70
  Handed to the listener twice:      30
  Never handed to the listener:      0
  Statement lines (credits):         130  (100 different payments)
  Rows in processed_events:          no such table yet (Task 4)
  Committed offsets, all partitions: 100 of 100

RESULT: DUPLICATED. 100 events, 130 credits, wallets hold 300.00 too much.
```

Nothing was committed when the crash came, so the second run started from the beginning of the
batch: all 100 payments, including the 30 that were already credited. Nothing is lost. 30 payments
are credited twice. That is **at least once**, and Task 3 is about its price.

### What Spring Kafka does if you leave it alone

The last check of Task 2 builds a listener container with no configuration at all and looks at what
it hands the Kafka client:

| | Kafka client on its own | Spring Kafka container |
|---|---|---|
| `enable.auto.commit` | `true` | `false` (Spring sets it) |
| when offsets are committed | every 5 s and on close, the position | `AckMode.BATCH`: after the listener has handled every record of a poll |

So Spring's default is already "commit after processing". Deleting `ack.acknowledge()`, the
`Acknowledgment` parameter and the `ack-mode` line would give you the same behaviour as your fix.
`MANUAL_IMMEDIATE` is a tool for listeners that need to commit at a point of their own choosing, and
this project shows how easy it is to choose the wrong point. The other modes: `RECORD` commits after
every record, `MANUAL` commits your acknowledgements with the next batch commit.

### How to say it in an interview

> "Delivery guarantees are about where the commit is. If I commit the offset before I process, a
> crash loses what was committed but not processed: at most once. If I commit after, a crash
> repeats what was processed but not committed: at least once. Spring Kafka commits after each
> batch by default and switches the client's auto commit off, so out of the box it is at least once,
> unless someone acknowledges early or hands the work to another thread."

---

## Task 3: At Least Once Means Duplicates

### Step 1: who got too much

`./demo` after Task 2:

```
WALLETS (expected = every payment credited exactly once)
  wallet     payments  expected  balance  difference  last payment
  ---------  --------  --------  -------  ----------  ------------
  wallet-01  10        150.00    150.00   0.00        right
  wallet-02  10        100.00    200.00   +100.00     right
  wallet-03  10        150.00    150.00   0.00        right
  wallet-04  10        100.00    200.00   +100.00     right
  ...
  total      100       1250.00   1550.00  +300.00
```

The wallets of partition 0 (the 30 payments handled before the crash) got their money twice. The
others were credited once, because the crash came before the consumer reached them.

### Step 2: credited, but not committed

Terminal 1:

```bash
./demo --pause
```

Terminal 2, a few seconds after the demo says "starts again":

```bash
./inspect
```

```
OFFSETS OF GROUP "wallet" ON payments (committed = the next record the group will read after a restart)
  partition   committed offset  end offset  lag (not yet committed)
  ----------  ----------------  ----------  -----------------------
  payments-0  none              30          30
  payments-1  none              40          40
  payments-2  none              30          30
  total       0                 100         100

MEMBERS OF GROUP "wallet" (state: Stable)
  member (client id)  host           partitions
  ------------------  -------------  ----------------------------------
  consumer-wallet-2   /192.168.65.1  payments-0, payments-1, payments-2

POSTGRES
  Records on payments:        100 (100 different event ids)
  Statement lines (credits):  110 (81 different event ids, 29 duplicates)
  Rows in processed_events:   no such table yet (Task 4)
```

This is the gap at the heart of the topic. Postgres already has 110 statement lines, Kafka has
nothing committed. The two are separate systems with separate commits, and there is a moment
between them whichever order you choose:

- credit, then commit: a crash in between repeats the credit (at least once)
- commit, then credit: a crash in between loses the credit (at most once)

No ordering closes that gap. Only making the repeat harmless does (Task 4). Once the run is over:

```
  total       100               100         0
  ...
  Statement lines (credits):  130 (100 different event ids, 30 duplicates)
```

### Step 3: crash twice

```bash
./demo --crashes 2
```

```
  Handed to the listener once:       70
  Handed to the listener twice:      0
  Handed to the listener 3 or more:  30
  ...
  Statement lines (credits):         160  (100 different payments)

RESULT: DUPLICATED. 100 events, 160 credits, wallets hold 600.00 too much.
```

The second run replays the same batch from the same committed offset and crashes at the same
payment. A consumer that dies on the same batch every time makes no progress at all, and every try
costs money. Real causes: a payment that makes the code throw (a "poison pill"), or a batch that is
always too slow (Task 5).

### Step 4: some updates repeat safely

Look at the `last payment` column: every wallet is "right", although the balances are wrong.

```sql
set balance_cents   = wallet.balance_cents + excluded.balance_cents,   -- add: twice is wrong
    last_payment_id = excluded.last_payment_id                          -- set: twice is the same
```

An operation is **idempotent** when doing it twice has the same effect as doing it once. "Set the
last payment to X" is. "Add 10.00" is not. One answer to duplicates is to design the update so it
sets a state: "the order is PAID", "the address is X", "the balance after payment 42 is 150.00". Not
every update can be written like that: a wallet balance is a sum, so Task 4 needs another way.

A set has a trap of its own: an old event replayed after a newer one sets the old state back. That is
why state events usually carry a version, and the update says `where version < ?`.

### How to say it in an interview

> "At least once means some messages are processed twice: after a crash, after a rebalance, after a
> producer retry. Kafka commits offsets, my database commits rows, and there is always a moment
> between the two. So the consumer has to make a repeat harmless, either because the operation is
> idempotent by nature, like setting a status, or because it remembers which events it has applied."

---

## Task 4: The Idempotent Consumer

**The idea:** every event carries an id from the producer. The consumer records each id it applies,
in the same database transaction as the effect, and skips an id it has already seen.

### Before

```bash
./check 4
```

```
Task 4: The idempotent consumer
  [FAIL] Idempotent: after a crash and a replay, every wallet holds exactly what was paid in, with one statement line per payment
  [FAIL] Idempotent: processed_events holds exactly one row per payment, keyed by its event id
           Cannot read processed_events (ERROR: relation "processed_events" does not exist)
  [FAIL] Idempotent: the processed_events row and the balance update are written in one database transaction
           There is no processed_events table yet (ERROR: relation "processed_events" does not exist)
  [FAIL] Idempotent: the same event sent twice by the payments service (two offsets, one event id) is credited once
  0 of 4 pass
```

### The fix, part 1: the table

At the end of `src/main/resources/schema.sql`:

```sql
-- Every payment event the wallet service has already applied, by the event id the payments service
-- gave it. Written in the same transaction as the credit, so either both are there or neither is.
create table if not exists processed_events (
    event_id     text        primary key,
    processed_at timestamptz not null default now()
);
```

### The fix, part 2: check and record in one statement

At the top of `Wallets.credit`, before the two existing updates:

```java
@Transactional
public boolean credit(PaymentReceived payment) {
    int firstTime = jdbc.update("insert into processed_events (event_id) values (?) on conflict (event_id) do nothing",
            payment.eventId());
    if (firstTime == 0) {
        return false;   // seen before: change nothing
    }
    // ... the existing wallet update and statement line insert
    return true;
}
```

Why it works:

- `@Transactional` makes the insert, the balance update and the statement line one Postgres
  transaction. If the credit fails, the `processed_events` row rolls back with it, so a retry can
  still apply it. If the transaction commits, all three are there.
- `on conflict (event_id) do nothing` returns 0 rows when the id is already there. The check and the
  record are one statement, so there is no window between "is it new?" and "remember it".
- Two consumers with the same event at the same moment (Task 5 makes that happen): the second insert
  **waits** for the first transaction, then inserts nothing. Checked on this project's Postgres: a
  second session's insert of the same id waited until the first committed, then reported `INSERT 0 0`.
  A `select` first and an `insert` after would let both through.

### After

```bash
./check 4
./demo --crashes 2
```

4 of 4 pass, and:

```
WHAT HAPPENED TO THE 100 PAYMENTS
  Handed to the listener once:       70
  Handed to the listener twice:      0
  Handed to the listener 3 or more:  30
  Never handed to the listener:      0
  Statement lines (credits):         100  (100 different payments)
  Rows in processed_events:          100
  Committed offsets, all partitions: 100 of 100

WALLETS (expected = every payment credited exactly once)
  ...
  total      100       1250.00   1250.00  0.00

RESULT: OK. 100 events, 100 credits after 2 crashes.
```

Kafka still delivered 30 payments three times. The effect happened once. That is what people
usually mean by "exactly once": **at-least-once delivery plus an idempotent consumer gives an
exactly-once effect**.

### Why the id must come from the producer

The third check sends one event twice: the payments service timed out waiting for the broker's
answer and sent it again (or an outbox relay restarted, or someone replayed a topic). The two copies
sit at **two different offsets** with **one event id**. If you used `topic-partition-offset` as the
key, both would be "new" and the customer would get the money twice. An offset is a position in a
log, not the identity of an event. The id has to be created where the event is created,
`PaymentReceived.create` in this project, and travel with it.

The fourth check proves "same transaction" from Postgres itself: it puts triggers on `wallet` and
`processed_events` that record `txid_current()`, credits one payment, and compares the two
transaction ids.

### Other ways to the same result

- **Store facts, derive state:** a unique `event_id` on `statement_line`, and the balance as the sum
  of the lines. The ledger is its own `processed_events` table.
- **Natural idempotence:** design the update as a set (Task 3, step 4).
- How long to keep `processed_events`: at least as long as an event can come back. Many teams keep
  ids for days or weeks and delete older ones.

### How to say it in an interview

> "I make the consumer idempotent. Every event gets an id when the producer creates it. The consumer
> inserts that id into a processed-events table with a primary key, in the same database transaction
> as the business change, with `on conflict do nothing`. If the insert finds the id, the event was
> applied before and I skip it. Not the offset: the same event can be sent twice and land at two
> offsets. With at-least-once delivery that gives me an exactly-once effect."

---

## Task 5: Rebalances and `max.poll.interval.ms`

### Step 1: the backlog that never goes down

```bash
./demo --events 1000 --crashes 0
```

```
RUN 1: the wallet service starts and runs to the end
  log: WARN  WalletErrorHandling - Commit refused: this consumer was taken out of the group and has lost its partitions. Their new owner reads these 500 records again.
  log: WARN  WalletErrorHandling - Commit refused: this consumer was taken out of the group and has lost its partitions. Their new owner reads these 500 records again.
  It handled 1000 payments in 30 seconds, and the committed offsets did not move once.

WHAT HAPPENED TO THE 1000 PAYMENTS
  Handed to the listener once:       0
  Handed to the listener twice:      500
  Never handed to the listener:      500
  Statement lines (credits):         500  (500 different payments)
  Rows in processed_events:          500
  Committed offsets, all partitions: 0 of 1000

RESULT: STUCK. 1000 events, 1000 handed to the listener in 30 s, committed offsets 0 of 1000. Every batch takes longer than max.poll.interval.ms.
```

It handled 1000 payments, but only 500 different ones, each of them twice: the first 500, again and
again. The other 500 never got a turn. (The number of rounds can vary. Committed offsets 0 does not.)

### Step 2: why

```properties
# Lowered so a stuck consumer is replaced quickly.
spring.kafka.consumer.properties.max.poll.interval.ms=5000
wallet.fraud-check-ms=20
```

and `max.poll.records` is not set, so it is the Kafka default, 500. A full batch: 500 x 20 ms =
10 seconds. Allowed: 5.

**`max.poll.interval.ms`** is the longest a consumer may go between two calls to `poll()`. Spring
calls `poll()` again only when the listener has finished the batch, so in practice it is "the
longest one batch may take". The consumer checks it itself: its heartbeat thread notices the time
is up and sends the broker a LeaveGroup request (the client logs `consumer poll timeout has
expired`). The broker hands the partitions to the remaining members, or keeps them for whoever
joins next. When the listener finally finishes and acknowledges, the commit is refused with
`CommitFailedException`: those partitions are not its own any more. Its next `poll()` rejoins the
group, gets the partitions back, and starts again from the last committed offset: the same 500
records. For ever.

`WalletErrorHandling` handles `CommitFailedException` on its own: log it and carry on, because the
records will be processed again by whoever owns the partition now. (Stopping the consumer would turn
every slow batch into an outage.)

The idempotent consumer kept the balances right: 500 payments, credited once each, although they
were handed over twice. It cannot make the consumer go faster. **Idempotency makes duplicates
harmless; it does not make progress.**

### Step 3: the fix

A full batch must fit in `max.poll.interval.ms`, with room for a slow database or a GC pause. In
`application.properties`, below the `max.poll.interval.ms` line:

```properties
# At most this many records per poll, so one batch fits in max.poll.interval.ms with room to spare:
# 100 records x 20 ms fraud check = 2 seconds.
spring.kafka.consumer.max-poll-records=100
```

```bash
./demo --events 1000 --crashes 0
```

```
RUN 1: the wallet service starts and runs to the end
  It handled 1000 payments.
RESULT: OK. 1000 events, 1000 credits, no crash.
```

The other way is a longer interval. Deleting the line gives the default, 5 minutes. That also
fixes it, but a consumer that really hangs keeps its partitions for 5 minutes before anyone notices.
Fewer records per poll costs nothing but a few more round trips.

### Step 4: a rebalance in the middle of a batch

```bash
./demo --scenario rebalance
```

```
Scenario: rebalance | payments: 100 | two wallet consumers in group "wallet" | topic: payments (3 partitions) | max.poll.interval.ms=5000
One consumer freezes after 30 payments, in the middle of a batch, for longer than max.poll.interval.ms.

BEFORE: wallet-0-C-1 owns partitions [0, 1], wallet-1-C-1 owns partitions [2]

wallet-1-C-1 froze after handling 15 payments of its batch. It has not committed them.
It stops calling poll(). After max.poll.interval.ms its own heartbeat thread tells the broker it is leaving.

DURING, as the broker sees it: 1 member: consumer-wallet-1 owns partitions [0, 1, 2]
DURING, as the consumers see it: wallet-0-C-1 owns partitions [0, 1, 2], wallet-1-C-1 owns partitions [2]
  wallet-1-C-1 still believes it owns its partitions: it has not called poll() since it froze, so nobody has told it.
The other consumer started from the last committed offsets: it received 15 of the 15 payments the frozen consumer had already handled.

wallet-1-C-1 wakes up. It does not know it was thrown out: it finishes its batch, then its commit is refused
because those partitions are no longer its own. It rejoins the group, and the partitions are shared again.
  log: WARN  WalletErrorHandling - Commit refused: this consumer was taken out of the group and has lost its partitions. Their new owner reads these 30 records again.

AFTER: wallet-0-C-1 owns partitions [0, 1], wallet-1-C-1 owns partitions [2]

WHAT HAPPENED TO THE 100 PAYMENTS
  Handed to the listener once:       70
  Handed to the listener twice:      30
  Never handed to the listener:      0
  Statement lines (credits):         100  (100 different payments)
  Rows in processed_events:          100
  Committed offsets, all partitions: 100 of 100
  ...
RESULT: OK. 100 events, 100 credits after a rebalance, 30 payments delivered twice and skipped the second time.
```

(Which consumer freezes, and how many payments its batch had, changes from run to run.)

What happened, in order:

1. Two consumers in group `wallet` share the 3 partitions. `CrashSimulator.freezeAfter` blocks the
   thread that handles the 30th payment, like a long GC pause or a call that hangs.
2. After 5 seconds without a `poll()`, the frozen consumer's heartbeat thread leaves the group.
3. The broker gives all 3 partitions to the other consumer. It starts from the **committed** offsets,
   so it gets the 15 payments the frozen one had credited, and everything after them.
4. The frozen one wakes up, finishes its batch of 30 (it has no idea), and its commit is refused.
   All 30 were handled by both consumers. With Task 4 done, the second credit of each was skipped.
5. It rejoins, and the partitions are shared again.

Before Task 4, the same run ends with `RESULT: DUPLICATED. 100 events, 130 credits after a
rebalance, 30 payments delivered twice`. Crashes are rare. Rebalances happen at every deploy, every scale-up, every slow batch:
they are where most duplicates in real systems come from.

### Step 5: two views of one group

Run it with `--pause` and `./inspect` in a second terminal while the consumer is frozen. The broker
lists one member. The demo shows both consumers believing they own partitions. A consumer only
learns about a rebalance inside `poll()`. A consumer that is not polling is the last to know, which
is why its work after the rebalance cannot be committed and must be safe to repeat.

### Check

```bash
./check 5
```

```
Task 5: Rebalances and max.poll.interval.ms
  [PASS] Too slow: a lone consumer that takes longer than max.poll.interval.ms gets its own batch back, so it handles it twice
  [PASS] Poll interval: a full batch (max.poll.records x the fraud check time) takes at most half of max.poll.interval.ms
  [PASS] Rebalance: the payments the frozen consumer credited but had not committed are delivered again, to the other consumer
  [PASS] Rebalance: a consumer frozen for longer than max.poll.interval.ms is taken out of the group, and the other consumer gets its partitions
  [PASS] Rebalance: the payments delivered twice are credited once, so every wallet ends with exactly what was paid in
  5 of 5 pass
```

The rebalance tests do not measure time. They freeze a consumer with a latch, wait until the broker
has handed its partitions over (whenever that is), release it, and count deliveries.

> **Kafka 4 note.** This project uses the classic group protocol, the default of the 4.1 client.
> With the new consumer protocol (KIP-848, `group.protocol=consumer`) the broker computes the
> assignment and rebalances no longer stop the whole group. `max.poll.interval.ms` still applies:
> a consumer that does not poll in time still loses its partitions.

### How to say it in an interview

> "`max.poll.interval.ms` is the longest a consumer may take between polls, five minutes by default.
> If one batch takes longer, the consumer leaves the group, its partitions go to another consumer
> from the last committed offset, and its own commit fails. If every batch is that slow, the group
> processes the same records for ever. I size `max.poll.records` so the worst batch fits with room to
> spare, and because a rebalance can always replay part of a batch, the consumer is idempotent."

---

## Task 6: What "Exactly Once" in Kafka Really Means

### Step 1: what a Kafka transaction holds

`CreditForwarder` reads `payments` and writes one `WalletCredited` record per payment to
`wallet-credits`, the way a stream processor does:

```java
producer.beginTransaction();
for (ConsumerRecord<String, String> record : records) {
    creditWithoutDedup(payment);                     // Postgres: NOT part of the transaction
    producer.send(new ProducerRecord<>(outputTopic, ...));
}
producer.sendOffsetsToTransaction(next, consumer.groupMetadata());   // the input offsets...
producer.commitTransaction();                                       // ...and the output, together
```

Three things commit together or not at all: the output records, on any number of partitions; the
consumer offsets of the input; and nothing else. The producer has a `transactional.id`, which turns
on the idempotent producer (no duplicates from its own retries, project 01) and lets a new instance
fence off an old one. The consumer reads with `isolation.level=read_committed`.

### Step 2: crash in the middle of a transaction

```bash
./demo --scenario kafka-transactions
```

```
1. The forwarder handled 30 payments of a batch inside a Kafka transaction, then crashed
   before committing it. Its records are in the log, its transaction is still open.
2. A new forwarder with the same transactional.id started. initTransactions() aborted the open
   transaction and fenced the old instance off.
3. It handled 100 payments from the last committed offsets, and committed.

KAFKA: wallet-credits
  read with isolation.level=read_committed:    100 records, 100 distinct payments
  read with isolation.level=read_uncommitted:  130 records (the default: aborted records included)

POSTGRES
  Statement lines (credits):  130 for 100 payments
  Wallets hold 1550.00, they should hold 1250.00.
  The database writes of the aborted Kafka transaction were committed by Postgres long before. Nothing undid them.

RESULT: KAFKA EXACTLY ONCE, DATABASE DUPLICATED. 100 events: 100 WalletCredited for read_committed readers, 130 credits in Postgres.
```

Three facts, each checked by Task 6:

- **Kafka to Kafka is exactly once.** The 30 records of the crashed try are in the log, but their
  transaction was aborted, so a `read_committed` consumer skips them. The input offsets were not
  committed either, so the new instance processed those payments again, and committed once.
- **Only for `read_committed` readers.** The consumer default is `read_uncommitted`: it sees all 130.
  Every consumer downstream has to opt in.
- **Not for your database.** Each credit was committed by Postgres the moment it ran. When the Kafka
  transaction aborted, nothing told Postgres, and nothing could: they are two systems with two
  commits, the same gap as in Task 3. The 30 payments are credited twice.

### Step 3: look at it

```bash
./inspect
```

```
TOPIC wallet-credits (written in Kafka transactions)
  records a read_committed consumer sees:    100
  records a read_uncommitted consumer sees:  130  (records of aborted or still open transactions)
```

### Step 4: zombie fencing

The first instance "crashed" without aborting (`CreditForwarder.crash` closes like a dead process).
Its transaction stayed open, and a `read_committed` reader cannot read past an open transaction.
When the new instance called `initTransactions()` with the same `transactional.id`, the broker
aborted the open transaction and bumped the producer epoch. If the old instance came back to life
(a "zombie") and tried to commit, it would be rejected.

### So what is the honest answer?

| Path | What gives you exactly once |
|---|---|
| Kafka -> Kafka (read, process, write) | Kafka transactions + `read_committed` |
| Kafka -> database | at least once + an idempotent consumer (Task 4) |
| database -> Kafka (save, then publish) | the transactional outbox, [`../04-transactional-outbox/`](../04-transactional-outbox/) |

Spring Kafka can run a listener inside a Kafka transaction for you
(`spring.kafka.producer.transaction-id-prefix`): the container then sends the offsets to the
transaction instead of committing them. It is the same mechanism, with the same limit.

### Check

```bash
./check 6
```

```
Task 6: What exactly once in Kafka really means
  [PASS] Kafka transactions: a read_uncommitted consumer (the default) also sees the 8 records of the aborted transaction
  [PASS] Kafka transactions: a read_committed consumer of the output sees every credit exactly once, although the first try crashed half way
  [PASS] Kafka transactions: the database writes of the aborted transaction stay, so 8 payments are credited twice in Postgres
  3 of 3 pass
```

### How to say it in an interview

> "Kafka's exactly once is the idempotent producer plus transactions: a read-process-write job can
> commit its output records and its input offsets atomically, and `read_committed` consumers never
> see aborted records. That covers Kafka to Kafka. It does not cover a database: the database commits
> on its own, so a consumer that writes to a database is at least once and has to be idempotent. For
> the other direction, saving to the database and publishing an event, I use a transactional outbox."

---

## Task 7: Compare and Explain

### The results

| Stage | Command | Result |
|---|---|---|
| Task 1: commit first | `./demo` | LOST. 100 events, 30 credited, committed offsets 100 of 100 |
| Task 2: commit after | `./demo` | DUPLICATED. 100 events, 130 credits |
| Task 2: commit after | `./demo --crashes 2` | DUPLICATED. 100 events, 160 credits |
| Task 4: idempotent | `./demo --crashes 2` | OK. 100 events, 100 credits after 2 crashes |
| Task 5 before the fix | `./demo --events 1000 --crashes 0` | STUCK. committed offsets 0 of 1000 |
| Task 5 after the fix | `./demo --events 1000 --crashes 0` | OK. 1000 events, 1000 credits, no crash |
| Task 5 | `./demo --scenario rebalance` | OK, payments delivered twice and skipped |
| Task 6 | `./demo --scenario kafka-transactions` | KAFKA EXACTLY ONCE, DATABASE DUPLICATED |

### What delivers a record twice

| Cause | Where |
|---|---|
| A crash after processing, before the commit | consumer |
| A rebalance while a batch is in flight (slow batch, deploy, scaling) | consumer group |
| A producer that sends again after a timeout, with idempotence off or after a restart | producer |
| Someone resets the group's offsets or replays the topic | operations |

### How to say it in an interview

> "Kafka gives you at most once or at least once depending on where you commit: before processing or
> after. Spring Kafka commits after each batch by default, so it is at least once, which means
> duplicates after crashes and rebalances. I get an exactly-once effect by making the consumer
> idempotent: an event id from the producer, recorded in the same database transaction as the
> change. Kafka's own exactly once, transactions with `read_committed`, only covers Kafka to Kafka;
> for writes from the database to Kafka I use an outbox."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down -v
```

This removes the Kafka and Postgres containers and everything in them: topics, offsets, consumer
groups and wallets.
