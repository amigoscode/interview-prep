# Interview Tasks — The Transactional Outbox

> **In `start/`, `./check` FAILS on purpose: 13 of 24 checks pass.** Tasks 3, 5 and 6 turn the
> other 11 green. Tasks 1 and 2 have checks that pass from the start: they document the bug and the
> holes in the obvious fixes. Tasks 4 and 7 are inspection tasks: you run things, look, and answer
> questions.

Do the tasks in order. Every fix is followed by an inspection: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not fix the classes in
`naive/`: they stay as they are so you can compare against them.

---

## Task 1: See It Break: The Dual Write (15 min)

**Story:** *Finance says 20 orders from Tuesday were never invoiced. The orders are in the database.
Kafka had a short outage that afternoon. The week before, billing sent invoices for four orders
nobody can find. Before you change anything, reproduce both.*

**Steps:**
1. `docker compose up -d --wait`, then `./demo`. How many orders were saved? How many events reached
   the topic? Which orders lost their event?
2. `./demo --scenario ghost`. How many events are on the topic for 100 orders? What did billing do
   with the extra ones?
3. Open `DualWriteOrderService.placeOrder`. Write down every step, and for each one: what happens if
   it fails, and what has already happened by then?
4. Why does `placeOrder` return normally while Kafka refuses the record?
5. What happens to the ghost events if you move `reserveStock` above the send? Is the problem gone?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the bug)
- [ ] You can explain the two failure directions of a dual write and give an example of each
- [ ] You can say why `kafkaTemplate.send(...)` inside `@Transactional` is not part of the transaction
- [ ] You can say why reordering the lines does not fix it
- [ ] `DualWriteIT` passes (2 checks)

**Hints:**
- `KafkaTemplate.send` returns a `CompletableFuture`. Who looks at it?
- A transaction can still fail at the very end: the commit itself can fail

---

## Task 2: Why the Obvious Fixes Do Not Work (20 min)

**Story:** *The team has two proposals. One: send the event after the commit. Two: use Kafka
transactions, "they give us exactly once". Test both before anyone writes a design document.*

**Steps:**
1. `./demo --scenario after-commit`. Are the ghost events gone? Are the lost events gone?
2. Read `AfterCommitOrderService` and `AfterCommitSender`. Where does the event live between the
   commit and the send? What happens to it if the process dies at that moment?
3. Suppose the sender waits for the send and retries until Kafka is back. What is left?
4. `./demo --scenario kafka-tx`. Read `KafkaTransactionOrderService`. Which commits first, Postgres
   or Kafka? What did 20 callers get, and was their order saved?
5. Read `placeOrderKafkaFirst`. What goes wrong if Kafka commits first?
6. What would you need to make two systems commit atomically? Does Kafka support it?

**Acceptance Criteria** (`./check 2`, already passing: these tests document the holes)
- [ ] You can explain why "after commit" turns ghosts into nothing but keeps lost events
- [ ] You can explain what a Kafka transaction makes atomic, and what it does not
- [ ] You can explain "best effort one phase commit" and where its gap is
- [ ] `ObviousFixesIT` passes (5 checks)

**Hints:**
- Two commits in a row are never atomic. Look for the moment between them
- A Kafka transaction covers Kafka partitions and consumer offsets. Is Postgres one of them?

---

## Task 3: The Transactional Outbox (20 min)

**Story:** *Make it impossible for an order to exist without its event, or an event without its
order. Do not touch billing, and do not use Kafka transactions.*

**Acceptance Criteria** (`./check 3`)
- [ ] `placeOrder` saves the order and one unsent `OrderPlaced` row in the `outbox` table, in the
      same transaction
- [ ] `cancelOrder` writes `OrderCancelled` to the outbox, after the `OrderPlaced` of that order
- [ ] An order that rolls back takes its outbox row with it, and nothing reaches the topic
- [ ] While Kafka refuses records, orders still succeed and wait in the outbox; once Kafka is back,
      10 orders give 10 events
- [ ] The relay publishes in outbox order with the order id as key (already passing: keep it)
- [ ] `Outbox.add` refuses to run without a transaction (already passing: keep it)
- [ ] `./demo --scenario outbox` prints `RESULT: OK`

**Hints:**
- Everything you need is already there: the table, `Outbox.add` and the relay. Nothing writes to it yet
- After your change, `OrderService` should not know Kafka exists

---

## Task 4: Inspect the Outbox (10 min)

**Story:** *On-call wants to know what to look at when billing is behind. Find out with the system
running.*

**Steps:**
1. Terminal 1: `./demo --scenario outbox --pause`. Terminal 2, while Kafka is down: `./inspect`.
   How many rows are unsent, and which orders are they? How long has the oldest one waited? What
   does billing have so far?
2. Run `./inspect` again after the demo has finished. What changed?
3. What single number would you alert on? Why that one and not the number of unsent rows?
4. What does `sent_by` tell you? When would it matter?
5. Why does `./inspect` read the topic with `isolation.level=read_committed`?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain how to monitor an outbox, and what "the relay is behind" looks like
- [ ] You can explain why the outbox makes the order service available while Kafka is down

---

## Task 5: The Relay Delivers at Least Once (20 min)

**Story:** *A relay was killed during a deploy. Ten customers were billed twice. Make it harmless.*

**Steps:**
1. `./demo --scenario relay-crash`. How many records are on the topic for 100 orders? How many
   distinct event ids? How many invoices?
2. Read `OutboxRelay.publishBatch`. Where exactly is the crash? Could you move the marking before the
   publishing? What would you get then?

**Acceptance Criteria** (`./check 5`)
- [ ] A crash after publishing and before marking publishes the rows again (already passing: it
      documents at least once)
- [ ] Both copies of a republished row carry the same `event-id` header: the event id of the row
- [ ] Billing receives the same `OrderPlaced` twice and creates one invoice
- [ ] After the relay crash, billing has one invoice per order and has counted one skipped
      duplicate for each
- [ ] `./demo --scenario relay-crash` prints `RESULT: OK`
- [ ] `./inspect` shows the duplicates on the topic and the duplicates billing skipped

**Hints:**
- Fixing billing alone is not enough. Look at where the event id comes from
- The `processed_event` table is there. One `insert ... on conflict` statement can tell you whether
  an event id is new
- [`02-offsets-and-delivery-guarantees`](../02-offsets-and-delivery-guarantees/), Task 4, builds the
  same kind of idempotent consumer

---

## Task 6: Several Relays, Ordering and Cleanup (25 min)

**Story:** *The order service now runs on three instances, and every instance runs a relay. Billing
gets every event two or three times. Make several relays share the outbox without publishing a row
twice and without mixing up the events of one order. And someone noticed the outbox has 40 million
rows.*

**Steps:**
1. `./demo --scenario two-relays`. How many records for 110 rows?
2. After your first fix, run it again a few times. Do any orders get `OrderCancelled` before
   `OrderPlaced`? How can that happen when both have the order id as key?
3. Read `OutboxCleanup`. What does it delete after a 2-hour Kafka outage?

**Acceptance Criteria** (`./check 6`)
- [ ] While relay A holds its batch, relay B takes the next rows, not the same ones
- [ ] Two relays draining one outbox publish every row exactly once
- [ ] While relay A holds an order's `OrderPlaced`, relay B does not publish its `OrderCancelled`
- [ ] The cleanup deletes rows sent more than an hour ago and keeps recent ones (already passing:
      keep it)
- [ ] The cleanup never deletes a row that has not been sent
- [ ] `./demo --scenario two-relays` prints `RESULT: OK`
- [ ] You can explain what the ordering rule costs, and two other ways to keep order

**Hints:**
- [`../../junior-mid/08-locking/`](../../junior-mid/08-locking/) covers `SELECT ... FOR UPDATE`.
  Here you do not want the second relay to wait
- A key keeps order on the topic only if the records are sent in order. Who sends them now?

---

## Task 7: Alternatives and the Interview Answer (15 min)

**Story:** *"How do you publish an event reliably when you save to the database?" is the interview
question. Collect the evidence, compare the options, then answer it.*

**Steps:**
1. Run every scenario and note the `RESULT` lines.
2. How would Debezium do the relay's job? What would it read, and what would you no longer need?
3. What could Postgres `LISTEN`/`NOTIFY` change about the relay? Why is it not enough on its own?
4. What is the inbox pattern, and how close is `processed_event` to it?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can answer the interview question in four sentences
- [ ] You can compare the dual write, send after commit, Kafka transactions, the polling outbox and
      CDC on: lost events, ghost events, duplicates, order, and what you have to run

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is a dual write? (Writing the same change to two systems, here Postgres and Kafka, without
  anything that makes both writes succeed or fail together. Whichever goes second can fail after the
  first has succeeded.)
- Why not send after the commit? (No ghosts, but the event lives only in memory between the commit
  and the send. A crash, a deploy, a full producer buffer or a broker outage at that moment and it is
  gone, while the order is committed.)
- Kafka has transactions and exactly once. Why does that not solve it? (Kafka transactions make
  writes to several Kafka partitions and the consumer offsets atomic. Postgres is not part of them.
  Spring can run a Kafka transaction next to a database transaction, but that is two commits one
  after the other, best effort one phase commit: whichever commits second can fail after the first.
  Kafka does not support XA or two phase commit.)
- What is the transactional outbox? (The service writes the event to an outbox table in the same
  database transaction as the business change. A relay reads the table and publishes to Kafka, and
  marks the rows as sent. One commit decides both.)
- Is the outbox exactly once? (No. At least once: the relay can publish and die before it marks the
  row, and it publishes again. Consumers must be idempotent, which needs a stable event id created
  when the row is written.)
- How do several relays share one outbox? (Each relay claims a batch with `SELECT ... FOR UPDATE
  SKIP LOCKED` in a short transaction, publishes, marks, commits. A second relay skips locked rows
  instead of waiting. Or run one active relay with leader election or an advisory lock.)
- How do you keep the events of one order in order? (Key = order id on the topic, and never let a
  later row of an order be published while an earlier one is still unsent. With several relays that
  needs an extra rule, or partitioning the outbox by key, or a single relay.)
- What does the outbox cost? (A table that needs cleaning, a relay to run and monitor, latency of a
  poll interval, at least once delivery, and care with several instances.)
- What is CDC with Debezium? (Debezium reads the database's write-ahead log through a replication
  slot and publishes each change to Kafka. With its outbox event router you still write outbox rows,
  but Debezium replaces the polling relay. No polling, low latency, but you run Kafka Connect, and a
  stuck slot keeps WAL on the database disk.)
- What is the inbox pattern? (The consumer side: store each incoming message id, or the whole
  message, in an inbox table in the same transaction as its effect, and skip ids it has seen.)

## Tips for Interviewers

- "I send after the commit" is the most common confident wrong answer. Ask: "and if the pod is
  killed right after the commit?"
- "We use Kafka transactions" is the second. Ask what is inside the transaction. If the candidate
  says "the database write", ask how Kafka would roll back a Postgres commit.
- Ask the candidate to predict `./demo --scenario ghost` before running it. Many do not expect a
  rollback to leave an event behind.
- In Task 5, watch whether they look for where the event id is created. Deduping on an id that the
  relay makes up per send dedupes nothing.
- For senior candidates: ask what `SKIP LOCKED` does to ordering, and what they would choose for a
  topic where order per customer matters more than throughput.
