# Interview Tasks — Offsets and Delivery Guarantees

> **In `start/`, `./check` FAILS on purpose: 11 of 22 checks pass.** Tasks 2, 4 and 5 turn the other
> 11 green. Tasks 1 and 6 have checks that pass from the start: they document how Kafka behaves.
> Tasks 3 and 7 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order. Every fix is followed by an inspection: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change `CrashSimulator`,
the `demo/` tools or the test support classes.

---

## Task 1: See It Break: At Most Once (15 min)

**Story:** *The wallet service was restarted in the middle of a busy evening. Customers say their
top-ups never arrived. Finance compared the payments service with the wallets: 70 payments are
missing. The on-call engineer checked Kafka: the consumer group has no lag. "Kafka says everything
was processed." Reproduce it before you change anything.*

**Steps:**
1. `docker compose up -d --wait`, then `./demo`. How many payments were credited? Which wallets are
   short, and by how much?
2. Read "Committed offsets right after the crash". What does the group's committed offset promise?
   Is the promise true?
3. Read `WalletListener.on`. In which order does it acknowledge and credit? What does
   `spring.kafka.listener.ack-mode=manual_immediate` do with the acknowledgement?
4. Read `CrashSimulator` and `WalletErrorHandling`. How does the demo "crash" the service? Why is
   that the same, for the offsets, as `kill -9`?
5. `./demo --crash-after 90`. How many are lost now? Why does the number depend on where the crash is?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the bug)
- [ ] You can define "committed offset" and say who writes it
- [ ] You can explain why committing before processing is "at most once"
- [ ] You can explain why `enable.auto.commit=true` can lose records the same way
- [ ] `CommitFirstIT` and `AutoCommitIT` pass (3 checks)

**Hints:**
- Kafka does not know what your code did. It only knows the offset you committed
- An offset is "the next record I want", not "the last record I handled"

---

## Task 2: Commit After Processing: At Least Once (10 min)

**Story:** *No payment may ever be lost. Change `WalletListener` so a crash at any point loses
nothing. Do not touch `Wallets` yet.*

**Acceptance Criteria** (`./check 2`)
- [ ] Right after the crash, the committed offsets are still where they were before the batch
- [ ] After the restart, every one of the 100 payments has been credited
- [ ] The restart redelivers the 30 payments credited before the crash, each of them twice
- [ ] The committed offsets reach the end offsets (already passing: keep it that way)
- [ ] Spring Kafka's defaults are `AckMode.BATCH` and `enable.auto.commit=false` (already passing:
      it documents the default)
- [ ] `./demo` no longer prints `RESULT: LOST`

**Hints:**
- The fix is moving one line
- What would Spring Kafka do if you did not acknowledge at all and left the ack mode alone?

---

## Task 3: At Least Once Means Duplicates (15 min)

**Story:** *Nothing is lost any more. Finance is back: some customers now have more money than they
paid in. Show them exactly what happened, with numbers from Kafka and Postgres.*

**Steps:**
1. `./demo`. Read the RESULT line, the "Handed to the listener" counts and the WALLETS table. Which
   wallets have too much? Why exactly those?
2. Terminal 1: `./demo --pause`. Terminal 2, while it waits after the crash, and again a few seconds
   after it starts again: `./inspect`. What are the committed offsets while the service is down? While
   it replays? How can there be statement lines for payments whose offsets are not committed?
3. `./demo --crashes 2`. How many credits now? Why does the second crash happen on the same payment?
4. Look at the `last payment` column in step 1. Every wallet is "right", although its balance is
   wrong. Why does a repeated `last_payment_id = ?` do no harm, when a repeated
   `balance_cents = balance_cents + ?` does?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain why at least once always means "sometimes twice"
- [ ] You can name the gap between "credited" and "committed", and why no ordering of the two closes it
- [ ] You can tell an idempotent update from one that is not

---

## Task 4: The Idempotent Consumer (25 min)

**Story:** *Kafka will deliver some payments twice; that is the price of losing none. Make the wallet
service apply each payment exactly once, whatever Kafka does.*

**Acceptance Criteria** (`./check 4`)
- [ ] After a crash and a replay, every wallet holds exactly what was paid in, one statement line per payment
- [ ] A `processed_events` table holds one row per payment, keyed by the event id
- [ ] The `processed_events` row and the balance update are written in one database transaction
- [ ] The same event sent twice by the payments service (two offsets, one event id) is credited once
- [ ] `./demo --crashes 2` prints `RESULT: OK`

**Hints:**
- `schema.sql` runs at every startup. `create table if not exists` is your friend
- `insert ... on conflict do nothing` tells you, through the row count, whether the row was new
- Why would `topic-partition-offset` be the wrong key? Read the last criterion again

---

## Task 5: Rebalances and `max.poll.interval.ms` (25 min)

**Story:** *A big backlog built up during an outage. The wallet service starts, works hard, and the
committed offsets never move. The logs say "Commit refused". Find out why, fix the configuration,
and then show what a rebalance does to a batch that is half done.*

**Steps:**
1. `./demo --events 1000 --crashes 0`. What does the RESULT line say? What does the log line say?
2. Read `application.properties`. How long does a full batch take? How long may it take?
3. Fix it so a full batch takes at most half of `max.poll.interval.ms`, and run step 1 again.
4. `./demo --scenario rebalance`. Who owns which partition before, during and after? What happens to
   the payments the frozen consumer had credited but not committed?
5. `./demo --scenario rebalance --pause` and `./inspect` in a second terminal. Why do the broker and
   the frozen consumer disagree about who owns its partitions?

**Acceptance Criteria** (`./check 5`)
- [ ] A full batch (`max.poll.records` x the fraud check time) takes at most half of `max.poll.interval.ms`
- [ ] A frozen consumer is taken out of the group and the other consumer gets its partitions (already
      passing: it documents the rebalance)
- [ ] The payments it credited but had not committed are delivered again, to the other consumer
- [ ] They are credited once: every wallet ends with exactly what was paid in
- [ ] A lone consumer that is too slow gets its own batch back
- [ ] `./demo --events 1000 --crashes 0` prints `RESULT: OK`

**Hints:**
- There are two numbers you can change. Which one also changes how fast a dead consumer is noticed?
- `max.poll.interval.ms` is checked by the consumer's own heartbeat thread, not by the broker

---

## Task 6: What "Exactly Once" in Kafka Really Means (20 min)

**Story:** *A colleague says: "We have Kafka transactions now, exactly-once is on, so we can drop the
processed_events table." Prove what Kafka's exactly once covers, and what it does not.*

**Steps:**
1. Read `CreditForwarder`. Which three things does it put into one Kafka transaction? What does it
   do that is not in the transaction?
2. `./demo --scenario kafka-transactions`. How many WalletCredited records does each kind of reader
   see? How many credits are in Postgres?
3. `./inspect`. Compare `read_committed` and `read_uncommitted` for `wallet-credits`.
4. What does `initTransactions()` do when a new instance starts with the same `transactional.id`?

**Acceptance Criteria** (`./check 6`, already passing: these tests document Kafka)
- [ ] You can say what Kafka exactly-once covers: idempotent producer, transactions, `read_committed`
- [ ] You can explain why it cannot make a database write and an offset commit atomic
- [ ] You can name what solves the other direction (writing to the database and publishing an event):
      the transactional outbox, [`../04-transactional-outbox/`](../04-transactional-outbox/)

---

## Task 7: Compare and Explain (10 min)

**Story:** *"What delivery guarantee does your consumer give?" is the interview question. Collect the
evidence, then answer it.*

**Steps:**
1. Fill in: at most once means you commit ___ you process. At least once means you commit ___ you
   process. Exactly-once *effect* needs ___ on top of at least once.
2. Collect the RESULT lines of `./demo` from each stage: Task 1, Task 2, Task 4 and the scenarios of
   Tasks 5 and 6.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can answer "at most once, at least once, exactly once?" in four sentences, with an example of each
- [ ] You can list three ways a record is delivered twice

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is a committed offset? (The offset of the next record a consumer group wants from a partition,
  stored by the broker in `__consumer_offsets`. After a restart or a rebalance, consumption starts
  there. Kafka does not know what your code did; it only knows this number.)
- At most once, at least once: what is the difference? (Where the commit is. Commit before processing
  and a crash loses what was committed but not processed. Commit after processing and a crash
  repeats what was processed but not committed. There is no third place to put the commit.)
- When does Spring Kafka commit? (With the default `AckMode.BATCH`, after the listener has handled
  all the records of one poll. Spring sets `enable.auto.commit=false` on its consumers. `RECORD`
  commits after each record, `MANUAL` and `MANUAL_IMMEDIATE` when you call `acknowledge()`.)
- Is `enable.auto.commit=true` at least once? (Not reliably. The client commits the position, which
  moves as soon as `poll()` returns records. If records are handed to another thread, or the
  consumer is closed half way through a batch, records that were never processed get committed.)
- How do you make a consumer idempotent? (Give every event an id when it is created, and record the
  ids you have applied, in the same database transaction as the effect. A unique key and
  `insert ... on conflict do nothing` tells you if you have seen it. Or make the change idempotent
  by nature: set a state instead of adding to it.)
- Why not the offset as the id? (An offset identifies a position in a log, not an event. The same
  event can be sent twice by a producer that retries after a timeout, by an outbox relay, or by
  someone replaying a topic, and every copy has a new offset. Offsets also start again in a new
  topic.)
- Why must the `processed_events` insert be in the same transaction as the update? (Otherwise a crash
  between them leaves "processed" without the effect, so the event is lost, or the effect without
  "processed", so it is applied again.)
- What is `max.poll.interval.ms`? (The longest time allowed between two `poll()` calls, 5 minutes by
  default. If processing a batch takes longer, the consumer's heartbeat thread leaves the group, its
  partitions go to another consumer from the last committed offset, and its own commit fails with
  `CommitFailedException`. If every batch is that slow, the group never makes progress.)
- How do you fix a consumer that keeps exceeding it? (Fewer records per poll, `max.poll.records`.
  Faster processing. Or a longer interval, which also means a stuck consumer is noticed later.)
- What happens in a rebalance to a batch that is half done? (The partition moves to another consumer,
  which starts from the last committed offset. The records the first consumer handled after that are
  handled again. Rebalances are the everyday source of duplicates, crashes are the rare one.)
- What does Kafka exactly-once give you? (The idempotent producer: no duplicates from producer
  retries. Transactions: records written to several partitions and the consumer offsets committed
  together, or not at all. `isolation.level=read_committed` consumers that never see aborted
  records. For a read-process-write pipeline from Kafka to Kafka, that is exactly once.)
- And for a database? (Nothing. The database commits on its own; no Kafka transaction can include
  it. Reading from Kafka into a database needs an idempotent consumer. Writing to a database and
  publishing to Kafka needs the transactional outbox.)

## Tips for Interviewers

- Ask "when is the offset committed?" before anything else. Most candidates have never thought about
  it, and every guarantee follows from the answer.
- "We use exactly-once" is the most common confident wrong answer. Ask "into what?". If the answer
  is a database, ask what happens when the service dies after the database commit.
- A candidate who reaches for the offset as the dedup key is half right: it works for redelivery.
  Ask what happens when the producer retries after a timeout.
- In Task 4, watch for "check then insert" (`select`, then `insert`). Ask what happens when two
  consumers handle the same event at the same moment, as they do during a rebalance.
- For senior candidates: ask why the "Commit refused" consumer should not be stopped, and why raising
  `max.poll.interval.ms` to an hour is not a fix.
