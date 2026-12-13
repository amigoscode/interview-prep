# Guided Tasks — The Transactional Outbox

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

The timings, the ids and the split between relays will differ on your machine. The counts of the
`RESULT` lines should match: the demo decides which orders are placed during the outage, and which
ones are rejected, so those numbers do not depend on luck.

**Before you start**

```bash
cd start
docker compose up -d --wait
```

---

## Task 1: See It Break: The Dual Write

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

### What you should see

```
Scenario: lost | orders: 100 | DualWriteOrderService.placeOrder (save the order, send OrderPlaced, take it out of stock)

1. Orders order-0001 to order-0040 placed while Kafka is up.
2. Kafka refuses every record. Orders order-0041 to order-0060 placed.
   Kafka is back after 5 seconds.
3. Orders order-0061 to order-0100 placed while Kafka is up.

POSTGRES AND THE TOPIC (the topic is read with isolation.level=read_committed)
  Orders saved in Postgres:                        100
  OrderPlaced records on the topic:                80
  Orders with no OrderPlaced (lost):               20   for example order-0041
  OrderPlaced with no order (ghost):               0
  Invoices billing created:                        80

RESULT: LOST. 100 orders saved, 80 events published: 20 orders will never be invoiced.
```

Every customer got "order placed". Every order is in the database. The 20 orders placed while Kafka
was down have no event, so billing never heard of them. Nothing failed for the customer, and nothing
will ever retry.

### The code

```java
// DualWriteOrderService
@Transactional
public void placeOrder(Order order) {
    orders.insert(order);
    // Tell billing. KafkaTemplate.send returns at once; the record goes out in the background.
    kafka.send(OrderEvent.placed(order.id()).toRecord(UUID.randomUUID().toString()));
    orders.reserveStock(order.sku(), order.quantity());
}
```

It looks like one unit of work. It is two writes to two systems:

- **Postgres** takes part in the transaction. `@Transactional` opens it, `insert` and `reserveStock`
  run in it, and the commit at the end of the method makes both permanent, or neither.
- **Kafka** does not. `kafka.send` puts the record in the producer's buffer and returns a
  `CompletableFuture`. A background thread sends it a few milliseconds later. Nobody looks at the
  future, so when the broker refuses the record, the order has already committed.

This is called a **dual write**: the same change written to two systems, with nothing that makes
both succeed or both fail.

> One detail you will meet in real code: when the producer cannot even find the broker (no metadata
> after `max.block.ms`), Spring Kafka 4.0 throws `KafkaException: Send failed` straight from
> `send()`, and that rolls the order back. The silent loss happens when the producer is already
> connected and the record fails afterwards. That is the usual case in a service that has been
> running for a while.

### The other direction: ghost events

```bash
./demo --scenario ghost
```

```
1. Orders order-0001 to order-0100 placed.
2. 4 more customers tried to buy, but the stock had run out: 4 orders rolled back.

POSTGRES AND THE TOPIC (the topic is read with isolation.level=read_committed)
  Orders saved in Postgres:                        100
  OrderPlaced records on the topic:                104
  Orders with no OrderPlaced (lost):               0
  OrderPlaced with no order (ghost):               4   for example order-0101
  Invoices billing created:                        104

RESULT: GHOST. 100 orders saved, 104 events published: billing invoiced 4 orders that do not exist.
```

The stock was 100. Customers 101 to 104 got as far as `reserveStock`, the check constraint
`available >= 0` failed, and their transaction rolled back. Their `OrderPlaced` had already been
handed to Kafka. A rollback undoes database writes. It cannot call back a record from the producer.

| Step in `placeOrder` | If it fails here | Already done |
|---|---|---|
| `orders.insert` | rollback, nothing happened | nothing |
| `kafka.send` (in the background) | **order committed, event lost** | order inserted |
| `orders.reserveStock` | **rollback, event already sent** | event sent |
| commit | **rollback, event already sent** | event sent |

### "Move the send to the end"

Put `reserveStock` above the send and these four ghosts disappear. The last row of the table does
not: the commit itself can fail after the send, on a lost connection, a serialization failure or a
deferred constraint. And the lost events of `./demo` are untouched. Reordering moves the problem.

### Check

```bash
./check 1
```

```
Task 1: See it break: the dual write
  [PASS] Dual write: the stock check fails after the send, the order rolls back and its OrderPlaced is on the topic anyway
  [PASS] Dual write: while Kafka refuses records, placeOrder commits the order and its OrderPlaced event is lost
  2 of 2 pass
```

These pass on purpose: `DualWriteOrderService` stays broken. Neither test relies on luck: one sets
the stock to 0, the other makes Kafka refuse records with `KafkaOutage` (see "Read this first" in
the README) and waits with `kafka.flush()` until the producer has given up.

---

## Task 2: Why the Obvious Fixes Do Not Work

### Fix one: send after the commit

```java
// AfterCommitOrderService
@Transactional
public void placeOrder(Order order) {
    orders.insert(order);
    events.publishEvent(OrderEvent.placed(order.id()));   // held by Spring until the commit
    orders.reserveStock(order.sku(), order.quantity());
}

// AfterCommitSender
@TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
public void send(OrderEvent event) {
    crashes.check(CrashSwitch.Point.AFTER_COMMIT_BEFORE_SEND);
    kafka.send(event.toRecord(UUID.randomUUID().toString()));
}
```

`@TransactionalEventListener(phase = AFTER_COMMIT)` runs the listener only once the transaction has
committed. If it rolls back, Spring drops the event.

```bash
./demo --scenario after-commit
```

```
1. Orders order-0001 to order-0040 placed while Kafka is up.
2. Kafka refuses every record. Orders order-0041 to order-0060 placed.
   Kafka is back after 5 seconds.
3. Orders order-0061 to order-0100 placed while Kafka is up.
4. 4 more customers tried to buy, but the stock had run out: 4 orders rolled back.

POSTGRES AND THE TOPIC (the topic is read with isolation.level=read_committed)
  Orders saved in Postgres:                        100
  OrderPlaced records on the topic:                80
  Orders with no OrderPlaced (lost):               20   for example order-0041
  OrderPlaced with no order (ghost):               0
  Invoices billing created:                        80

RESULT: LOST. 100 orders saved, 80 events published: 20 orders will never be invoiced.
```

The four ghosts are gone. The 20 lost events are not. After the commit the event exists in one
place only: the memory of this process. A failed send, a full producer buffer, or the process being
killed between the commit and the send, and it is gone.

"Then wait for the send and retry until it works." That covers the outage, but not the crash: a
deploy, an out-of-memory error or a `kill -9` right after the commit loses whatever was waiting.
`./check 2` shows it with `CrashSwitch`, a kill switch armed at exactly that point.

### Fix two: a Kafka transaction

```java
// KafkaTransactionOrderService: its KafkaTemplate has a transactional producer
@Transactional
public void placeOrder(Order order) {
    orders.insert(order);
    kafka.send(OrderEvent.placed(order.id()).toRecord(UUID.randomUUID().toString()));
    orders.reserveStock(order.sku(), order.quantity());
}
```

A Kafka transaction makes several writes to Kafka atomic: records on several partitions, and the
consumer offsets of a consume-and-produce loop. Consumers with `isolation.level=read_committed` see
the records only once the transaction commits, and never if it aborts.

When a transactional `KafkaTemplate` sends inside a Spring transaction, Spring Kafka starts a Kafka
transaction and **synchronises** it with the database transaction: when the database commits, Kafka
commits right after; when the database rolls back, Kafka aborts. A `KafkaTransactionManager` gives
you the same two commits: with two transaction managers, the inner one commits first. Spring calls
this **best effort one phase commit**: two commits, one after the other.

```bash
./demo --scenario kafka-tx
```

```
POSTGRES AND THE TOPIC (the topic is read with isolation.level=read_committed)
  Orders saved in Postgres:                        100
  OrderPlaced records on the topic:                80
  Orders with no OrderPlaced (lost):               20   for example order-0041
  OrderPlaced with no order (ghost):               0
  Invoices billing created:                        80

  20 callers of placeOrder got an error, although their order was saved.

RESULT: LOST. 100 orders saved, 80 events published: 20 orders will never be invoiced.
```

- **No ghosts.** The 4 rejected orders rolled back the database, and Spring aborted their Kafka
  transactions. A `read_committed` consumer never sees them. (A `read_uncommitted` consumer would:
  the record was written to the log, then marked as aborted.)
- **Still lost.** For the 20 outage orders the database committed first. Then Kafka's commit failed,
  because the broker had refused the record. The order is saved, the event is not, and the caller got
  a `RecordTooLargeException` for an order that exists. A caller that retries on that error tries to
  place an order that is already there.

Swap the order and you swap the problem. `placeOrderKafkaFirst` commits a Kafka transaction inside
the method, before the database commits (the same as `@Transactional("kafkaTransactionManager")` on
a method it calls). Then the stock check fails, the database rolls back, and the committed
`OrderPlaced` is visible to every `read_committed` consumer: a ghost.

Two commits in a row always have a gap between them. Closing it needs a protocol where both systems
first promise to commit and a coordinator then tells both to do it: two phase commit, XA. Kafka does
not take part in XA.

### Check

```bash
./check 2
```

```
Task 2: Why the obvious fixes do not work
  [PASS] Kafka transaction committed first: the stock check fails afterwards, the order rolls back and a read_committed consumer still sees OrderPlaced
  [PASS] Kafka transaction: Kafka refuses the record, the database commits first and the Kafka commit fails: order saved, event lost
  [PASS] Kafka transaction: an order that rolls back aborts the Kafka transaction, a read_committed consumer sees nothing
  [PASS] After commit: the service dies between the commit and the send, the order is saved and its event is lost
  [PASS] After commit: an order that rolls back sends nothing, so the ghost event is gone
  5 of 5 pass
```

### How to say it in an interview

> "Sending after the commit fixes ghost events, but the event only exists in memory between the
> commit and the send, so a crash loses it. Kafka transactions make writes inside Kafka atomic, not
> Kafka and Postgres together. Spring can synchronise the two, but that is two commits in a row,
> best effort one phase commit, and the second one can fail after the first. Kafka does not do two
> phase commit. And it puts Kafka in the request path: every order waits for a Kafka commit."

---

## Task 3: The Transactional Outbox

**The idea:** do not write to two systems. Write the event to a table in the **same database**, in
the **same transaction** as the order. One commit decides both. Something else, the **relay**,
publishes the table to Kafka afterwards, and keeps trying until Kafka takes it.

```
placeOrder (one transaction)            relay (later, in a loop)
  insert into orders ...                  select unsent rows from outbox
  insert into outbox ...                  send each to Kafka, wait for the acks
  update stock ...                        update outbox set sent_at = now()
commit: all three, or none
```

### Before

```bash
./check 3
```

2 of 6 pass. The failures say what is missing:

```
  [FAIL] Outbox: placeOrder saves the order and one unsent OrderPlaced row in the outbox, with an event id and the order id
           [outbox rows of t3a-6f6af2-001]
           Expected size: 1 but was: 0 in:
  [FAIL] Outbox: the stock check fails, the order rolls back together with its outbox row, and nothing ever reaches the topic
           [records of t3c-ca3fb0-001 on the topic]
           Expecting empty but was: [Seen[partition=2, offset=1, key=t3c-ca3fb0-001, value=t3c-ca3fb0-001:OrderPlaced, ...
```

### What is already there

- The `outbox` table in `schema.sql`: `id` (the order the rows were written in), `event_id`,
  `aggregate_id` (the order id, used as the Kafka key), `type`, `payload`, `created_at`, `sent_at`
  (null until published) and `sent_by`.
- `Outbox.add(event)`: inserts one row and gives it a new event id. It is
  `@Transactional(propagation = MANDATORY)`: it throws if no transaction is running, because an
  outbox row written in a transaction of its own is just another dual write.
- `OutboxRelay` and `RelayWorker`: the relay, already running. It finds nothing to do, because
  nothing writes to the outbox.

### The fix

In `OrderService`, replace the `KafkaTemplate` with the `Outbox`:

```java
@Service
public class OrderService {

    private final Orders orders;
    private final Outbox outbox;

    public OrderService(Orders orders, Outbox outbox) {
        this.orders = orders;
        this.outbox = outbox;
    }

    @Transactional
    public void placeOrder(Order order) {
        orders.insert(order);
        outbox.add(OrderEvent.placed(order.id()));
        orders.reserveStock(order.sku(), order.quantity());
    }

    @Transactional
    public void cancelOrder(String orderId) {
        if (orders.cancel(orderId)) {
            outbox.add(OrderEvent.cancelled(orderId));
        }
    }
}
```

Remove the imports of `KafkaTemplate` and `UUID`, and import `com.amigoscode.outbox.outbox.Outbox`.
`OrderService` no longer knows Kafka exists.

### After

`./check 3` prints 6 of 6. Then:

```bash
./demo --scenario outbox
```

```
1. Orders order-0001 to order-0040 placed while Kafka is up.
2. Kafka refuses every record. Orders order-0041 to order-0060 placed.
   Kafka is back after 6 seconds. The relay failed to publish 2 times while it was down.
3. Orders order-0061 to order-0100 placed while Kafka is up.
4. 4 more customers tried to buy, but the stock had run out: 4 orders rolled back.

POSTGRES AND THE TOPIC (the topic is read with isolation.level=read_committed)
  Orders saved in Postgres:                        100
  OrderPlaced records on the topic:                100
  Orders with no OrderPlaced (lost):               0
  OrderPlaced with no order (ghost):               0
  Invoices billing created:                        100

RESULT: OK. 100 orders saved, 100 events published, after a 6-second Kafka outage and 4 rolled back orders.
```

The same kind of outage and the same rejected orders as the three scenarios before. (The outage is
a little longer here: the demo keeps Kafka down until the relay has failed at least once.) Now:

- **No lost events.** The 20 outage orders committed with their outbox rows. The relay tried, Kafka
  refused, the relay's transaction rolled back and the rows stayed unsent. When Kafka came back, the
  next poll published them.
- **No ghosts.** The 4 rejected orders rolled back, and their outbox rows with them. There was never
  anything to publish.
- **The shop kept selling during the outage.** `placeOrder` never talks to Kafka, so a Kafka outage
  does not slow it down or fail it. Billing is behind for a few seconds, then catches up.

### The relay, once

`OutboxRelay.publishBatch()`, in one short transaction: read up to 10 unsent rows in `id` order,
send each with the order id as key, wait until Kafka has acknowledged all of them (`acks=all`, the
Kafka default), set `sent_at`, commit. If a send fails, the transaction rolls back and nothing is
marked. `RelayWorker` runs it in a loop, and waits `outbox.relay.poll-ms` (100 ms) when there is
nothing to do or a poll failed.

### How to say it in an interview

> "I don't write to the database and Kafka in one method. I write the event to an outbox table in
> the same transaction as the business change, so they commit or roll back together. A relay polls
> the outbox, publishes the rows to Kafka, waits for the acks and marks them as sent. If Kafka is
> down, the rows wait and the relay retries. The service keeps working, and the events arrive late
> instead of never."

---

## Task 4: Inspect the Outbox

### Step 1: during an outage

Terminal 1:

```bash
./demo --scenario outbox --pause
```

Terminal 2, when the demo says "Run ./inspect in a second terminal now":

```bash
./inspect
```

```
OUTBOX ROWS BY STATUS (age = how long ago the row was written)
  status  rows  oldest     newest
  ------  ----  ---------  ---------
  unsent  20    7.3 s ago  7.3 s ago
  sent    40    7.6 s ago  7.6 s ago

OLDEST UNSENT EVENT (what the relay publishes next, and how long it has waited)
  id    event id                              type         order       waiting
  ----  ------------------------------------  -----------  ----------  ---------
  1829  6156c35a-67d0-4076-bb47-a94accc001b0  OrderPlaced  order-0045  7.3 s ago

ORDERS IN POSTGRES AND EVENTS ON THE TOPIC (read with isolation.level=read_committed, as billing reads it)
                                                   count
  -----------------------------------------------  -----
  orders saved in Postgres                         60
  records on the topic                             40
  distinct event ids on the topic                  40
  records whose event id was already on the topic  0
  orders with no OrderPlaced on the topic          20
  orders with an OrderPlaced but not in Postgres   0
...
```

The 40 orders from before the outage were published straight away. The 20 placed during the outage
are unsent, and the oldest has waited 7.3 seconds. 20 orders have no event on the topic **yet**. In
the dual write that number never went back to 0. Here it does: run `./inspect` again when the demo
has finished, and every row is sent, 100 orders, 100 events.

The oldest unsent row is `order-0045`, not `order-0041`: eight customers place orders at the same
time, so the outbox ids follow the order in which the inserts ran, not the order numbers.

### Step 2: what to monitor

The **age of the oldest unsent row** is the number to alert on. The count of unsent rows rises and
falls with traffic; a busy minute is not a problem. An age that keeps growing means nothing is being
published: Kafka is down, every relay is dead, or one row cannot be published and blocks the ones
behind it (Task 6).

### Step 3: the rest

- `sent_by` says which relay published a row: always `relay-1` here. Task 6 runs two.
- `./inspect` reads the topic with `isolation.level=read_committed` because that is what billing
  does (`spring.kafka.consumer.isolation-level` in `application.properties`). A `read_uncommitted`
  reader would also count records of aborted Kafka transactions, the ones `kafka-tx` writes.
- "records whose event id was already on the topic" is 0. Task 5 makes it something else.

### How to say it in an interview

> "I monitor the age of the oldest unsent outbox row and alert when it keeps growing. It catches a
> Kafka outage, a dead relay and a poison row. While Kafka is down the outbox just fills up, and the
> service keeps taking orders."

---

## Task 5: The Relay Delivers at Least Once

### Before

```bash
./demo --scenario relay-crash
```

```
WHAT REACHED BILLING
  Rows in the outbox:                              100
  Records on the topic:                            110
  Distinct event ids on the topic:                 110
  Invoices billing created:                        110
  Orders with more than one invoice:               10
  Duplicates billing skipped:                      0

RESULT: DUPLICATES. 100 orders, 110 records on the topic, 110 invoices: 10 customers were billed twice (10 rows were published twice).
```

The demo places 100 orders with the relay stopped, then starts it. The relay sent its first 10 rows,
Kafka acknowledged them, and the relay crashed before `update outbox set sent_at`. Its transaction
rolled back, so the 10 rows were still unsent, and the relay published them again when it came back.

That gap cannot be closed. Marking before publishing turns it the other way round: a crash after
the mark and before the send loses the event, which is what you wanted to stop. Publish, then mark:
**at least once**. Every consumer of an outbox has to cope with duplicates.

### The fix, part 1: billing remembers what it has handled

In `Billing.handle`, record the event id in `processed_event` in the same transaction as the
invoice, and skip an id that is already there:

```java
@Transactional
public void handle(String eventId, OrderEvent event) {
    if (eventId == null) {
        throw new IllegalArgumentException("No " + OrderEvent.EVENT_ID + " header on " + event.toValue());
    }
    Integer duplicates = jdbc.queryForObject("""
            insert into processed_event (event_id, order_id, type) values (?::uuid, ?, ?)
            on conflict (event_id) do update set duplicates = processed_event.duplicates + 1
            returning duplicates
            """, Integer.class, eventId, event.orderId(), event.type().label());
    if (duplicates != null && duplicates > 0) {
        return;
    }
    apply(event);
}
```

One statement inserts the id, or, if it is there already, counts the duplicate. `returning` says
which: 0 means new. A second copy that arrives while the first is still in its transaction waits on
the primary key until the first commits, then counts as a duplicate. This is the idempotent consumer
of [`02-offsets-and-delivery-guarantees`](../02-offsets-and-delivery-guarantees/), Task 4, and the
idempotency key of [`09-idempotency`](../../junior-mid/09-idempotency/).

```bash
./check 5
```

```
  [PASS] At least once: the relay crashes after publishing and before marking, so the next run publishes the same 3 rows again
  [PASS] Idempotent consumer: billing receives the same OrderPlaced twice, with one event id, and creates one invoice
  [FAIL] At least once: both copies of a republished row carry the same event-id header, the event id of the outbox row
           [event-id headers of the 2 records of t5b-0d5473-001]
           Expecting actual:
           ["d00c36a2-ebda-4376-8111-7372b23eae4a", "3d308741-d096-4af0-9023-3d79f83abb40"]
           to contain exactly (and in same order):
           ["dccd148e-f6a0-4822-83d3-b2f93afd2b7c", "dccd148e-f6a0-4822-83d3-b2f93afd2b7c"]
  [FAIL] Idempotent consumer: after the relay crash billing has one invoice per order, and has counted one skipped duplicate for each
           [invoices for t5d-e30a8b-001]
           expected: 1
           but was: 2
  2 of 4 pass
```

Billing dedupes now, and the customers are still billed twice. `./demo --scenario relay-crash` says
the same: 110 distinct event ids for 100 rows.

### The fix, part 2: the event id belongs to the row

```java
// OutboxRelay.publish
// Every message gets an id of its own.
sends.add(kafka.send(OrderEvent.parse(row.payload()).toRecord(UUID.randomUUID().toString())));
```

The relay makes up a new id every time it sends. The two copies of one row get two different ids,
so to billing they are two different events. The id has to be created **once**, when the event is
written, and travel with it for ever. `Outbox.add` already does that: it is the `event_id` column.

```java
sends.add(kafka.send(OrderEvent.parse(row.payload()).toRecord(row.eventId().toString())));
```

Remove the comment and the now unused `import java.util.UUID;`.

### After

```bash
./check 5
./demo --scenario relay-crash
```

```
  4 of 4 pass

WHAT REACHED BILLING
  Rows in the outbox:                              100
  Records on the topic:                            110
  Distinct event ids on the topic:                 100
  Invoices billing created:                        100
  Orders with more than one invoice:               0
  Duplicates billing skipped:                      10

RESULT: OK. 100 orders, 110 records on the topic, 100 invoices: billing skipped the 10 duplicates.
```

There are still 110 records on the topic. The relay still publishes at least once, and it always
will. What changed is that a duplicate is now recognisable and harmless. `./inspect` shows both
sides: "records whose event id was already on the topic: 10" and "duplicates billing has seen and
skipped: 10".

### Why not the Kafka offset, or the order id?

- The **offset** of a duplicate is different: it is a new record at a new position.
- The **order id** is not unique per event: `OrderPlaced` and `OrderCancelled` share it. It could
  work as a business key for "one invoice per order", but it stops working the day an order has two
  events of the same type.
- The **event id** in a header lets every consumer dedupe the same way, whatever the event says.
  The key stays the order id, because the key decides the partition and so the order (Task 6).

### How to say it in an interview

> "The outbox is at least once: the relay can publish and die before it marks the row, and it
> publishes again. So every event gets an id when it is written to the outbox, the relay sends that
> id in a header, and consumers store the ids they have processed in the same transaction as their
> side effect and skip repeats. The id must come from the outbox row. If the relay generates it,
> every retry looks like a new event."

---

## Task 6: Several Relays, Ordering and Cleanup

### Before

```bash
./demo --scenario two-relays
```

```
WHAT THE RELAYS PUBLISHED
  relay    rows published  polls that failed
  -------  --------------  -----------------
  relay-1  110             0
  relay-2  110             0

  Rows in the outbox:                              110
  Records on the topic:                            220
  Rows published more than once:                   110
  ...

RESULT: DUPLICATES. 110 events in the outbox, 220 records on the topic: 110 published twice.
```

Every 10th order is also cancelled, so the outbox has 110 rows. The two relays stand in for two
instances of the order service: separate threads, connections and transactions. Both run
`select ... where sent_at is null order by id limit 10`, both get the same 10 rows, both publish
them, both mark them. Every row went out twice. Billing would skip the copies (Task 5), but you pay
for every one of them, and with three instances it is three.

### The fix, part 1: lock the batch, skip what is locked

```sql
select id, event_id, aggregate_id, type, payload
from outbox
where sent_at is null
order by id
limit ?
for update skip locked
```

- `for update` locks the rows the query returns until the relay's transaction ends.
- `skip locked` makes another relay skip rows that are locked, instead of waiting for them. It takes
  the next unlocked rows.

The relay already runs claim, publish and mark in one transaction (`tx.execute` in
`publishBatch`), so the locks are held exactly while the rows are being published. Keep that
transaction short: the batch is 10 rows, and a send gives up after `delivery.timeout.ms`.

```bash
./check 6
```

```
  [PASS] Several relays: two relays drain the same outbox at the same time and every row reaches the topic exactly once
  [PASS] Several relays: while relay A holds its batch, relay B takes the next rows, not the same ones
  [FAIL] Several relays: while relay A holds an order's OrderPlaced, relay B does not publish its OrderCancelled ahead of it
           [events of t6c-b8ee8d-001 on the topic, in offset order]
           Expecting actual:
           [CANCELLED, PLACED]
           to contain exactly (and in same order):
           [PLACED, CANCELLED]
```

```bash
./demo --scenario two-relays
```

```
  Rows in the outbox:                              110
  Records on the topic:                            110
  Rows published more than once:                   0
  Orders with OrderCancelled before OrderPlaced:   2
  Cancelled orders with an open invoice:           2

RESULT: OUT OF ORDER. 110 events in the outbox, 110 records on the topic, each published once, but 2 orders got OrderCancelled before OrderPlaced.
```

No duplicates. But two orders now reached billing cancelled first and placed second: billing could
not cancel an invoice that did not exist yet, then created it, and two cancelled orders are still
billed. How can that happen when both events have the order id as key?

| Time | relay-1 | relay-2 |
|---|---|---|
| 1 | locks rows 1 to 10, for example with `order-0010: OrderPlaced` | |
| 2 | sends them | skips rows 1 to 10, locks rows 11 to 20, with `order-0010: OrderCancelled` |
| 3 | | sends them, Kafka writes `OrderCancelled` first |
| 4 | Kafka writes `OrderPlaced` | |

The key puts both events on the same partition, and Kafka keeps them in the order **it receives
them** ([`01-kafka-keys-and-ordering`](../01-kafka-keys-and-ordering/)). Two relays sending in
parallel decide that order, not the outbox. The test makes it happen every time with a gate: relay A
reads its batch and is held, relay B polls.

### The fix, part 2: never overtake an earlier event of the same order

```sql
select o.id, o.event_id, o.aggregate_id, o.type, o.payload
from outbox o
where o.sent_at is null
  and not exists (select 1
                  from outbox earlier
                  where earlier.aggregate_id = o.aggregate_id
                    and earlier.id < o.id
                    and earlier.sent_at is null)
order by o.id
limit ?
for update skip locked
```

A row is only taken when no earlier row of the same order is still unsent. While relay-1 holds
`OrderPlaced`, it is unsent, so relay-2 does not take `OrderCancelled`. Once relay-1 commits, the
next poll takes it. The partial index `outbox_unsent_by_aggregate` in `schema.sql` keeps the
`not exists` cheap.

### The fix, part 3: the cleanup

Nothing ever deletes from the outbox, except `OutboxCleanup`, which `RelayWorker` runs every
minute:

```java
return jdbc.update("delete from outbox where created_at < now() - make_interval(secs => ?)", ...);
```

It deletes by age of the row, sent or not. After a two hour Kafka outage the oldest rows are exactly
the ones still waiting, and this deletes them: the outbox loses events on its own. Delete only what
has been sent:

```java
return jdbc.update("delete from outbox where sent_at is not null and sent_at < now() - make_interval(secs => ?)",
        (double) retention.toSeconds());
```

### After

```bash
./check 6
./demo --scenario two-relays
```

`./check 6` prints 5 of 5, and:

```
WHAT THE RELAYS PUBLISHED
  relay    rows published  polls that failed
  -------  --------------  -----------------
  relay-1  50              0
  relay-2  60              0

  Rows in the outbox:                              110
  Records on the topic:                            110
  Rows published more than once:                   0
  Orders with OrderCancelled before OrderPlaced:   0
  Cancelled orders with an open invoice:           0

RESULT: OK. 110 events in the outbox, 110 records on the topic: each published once, every order in order.
```

### What the ordering rule costs

- **One event per order per poll.** A batch can never hold two events of the same order: the second
  one has an earlier unsent row (the first). Fine for orders with a few events, slow for one
  aggregate with thousands.
- **Head-of-line blocking per order.** A row that can never be published, a poison row, blocks every
  later event of its order for ever. You need to see it (the oldest unsent row, Task 4) and a way to
  park it.
- **Parallel only across orders.** That is all a partitioned topic can use anyway.

The other ways to keep order, and what they cost:

| Option | Order | Throughput | Cost |
|---|---|---|---|
| One active relay (advisory lock or leader election) | strict, simple | one relay | failover takes a moment |
| Relays split the outbox by `hash(aggregate_id) % N` | per order | N relays | rebalancing when N changes |
| `skip locked` + "no earlier unsent row" (this project) | per order | any number | one event per order per poll |
| `skip locked` alone | none across relays | any number | fine only if order does not matter |

[`../../senior/04-scheduled-jobs-on-many-instances/`](../../senior/04-scheduled-jobs-on-many-instances/)
covers the "one runner" options in depth.

**Retention:** keep sent rows only as long as they help you debug (`outbox.cleanup.retention=PT1H`).
At high volume, delete in batches, or partition the table by day and drop old partitions.

### How to say it in an interview

> "With several instances, each relay claims a batch with `SELECT ... FOR UPDATE SKIP LOCKED` in a
> short transaction, publishes, marks and commits, so no two relays publish the same row. That alone
> breaks ordering, because two relays can send two events of one order in parallel. So a relay only
> takes a row when no earlier row of the same aggregate is unsent, or I run a single active relay.
> And I clean up sent rows only, never unsent ones."

---

## Task 7: Alternatives and the Interview Answer

### The results

| Scenario | What it shows | Result |
|---|---|---|
| `./demo` | dual write, Kafka down 5 s | LOST: 100 orders, 80 events |
| `./demo --scenario ghost` | dual write, 4 orders roll back after the send | GHOST: 100 orders, 104 events |
| `./demo --scenario after-commit` | send after the commit | LOST: no ghosts, still 20 lost |
| `./demo --scenario kafka-tx` | Kafka transaction synchronised with the database | LOST: and 20 callers got an error for a saved order |
| `./demo --scenario outbox` | after Task 3 | OK: 100 orders, 100 events |
| `./demo --scenario relay-crash` | after Task 5 | OK: 110 records, 100 invoices |
| `./demo --scenario two-relays` | after Task 6 | OK: each row once, every order in order |

### CDC with Debezium (explained, not run)

Postgres writes every change to its **write-ahead log (WAL)** before anything else. Debezium, a
Kafka Connect connector, reads the WAL through a **logical replication slot** and publishes every
committed insert, update and delete to Kafka. That is **change data capture**.

For the outbox you keep `outbox.add` exactly as it is, and replace the relay with Debezium and its
outbox event router, which turns each new outbox row into a record on the right topic with the right
key. What changes:

- **No polling.** Debezium sees a commit in milliseconds, and the database does no polling queries.
- **Order** follows the commit order in the WAL, from a single connector task.
- **The table can stay empty.** The WAL has the insert, so you can delete the row in the same
  transaction, or right after.
- **Still at least once.** Debezium can resend after a restart, so consumers still dedupe.
- **What you run instead:** Kafka Connect, the connector, a replication slot, and the WAL settings
  (`wal_level=logical`). A slot nobody reads keeps WAL on the database's disk until it fills up:
  monitor it.

Why not capture the `orders` table directly instead? You can, but then your table design becomes
your public event format, and consumers break when you rename a column. The outbox keeps the event
a deliberate contract.

### LISTEN/NOTIFY: less polling

Postgres can wake up a listener: `NOTIFY outbox` in the same transaction as the insert, and the
relay `LISTEN`s on a connection. Notifications are only delivered when the transaction commits, so
the relay wakes up exactly when there is something to send, instead of every 100 ms. It is a wake-up
call, not a queue: a relay that is disconnected misses notifications. Keep a slower poll as the
safety net, and keep the outbox as the source of truth.

### The inbox pattern

The outbox makes sending reliable. The **inbox** does the same on the receiving side: the consumer
writes each incoming message id (often the whole message) to an inbox table, in the same
transaction as its effect, and skips ids it has seen. Billing's `processed_event` table is the small
version: only the id and a duplicate counter. The full version stores the message first and
processes it later, which also lets the consumer retry and order its work on its own terms.

### The comparison

| | Lost events | Ghost events | Duplicates | Order per order | What you run |
|---|---|---|---|---|---|
| Dual write | yes | yes | no | yes (with a key) | nothing extra |
| Send after commit | yes (crash) | no | no | yes | nothing extra |
| Kafka transaction + DB | yes (gap between commits) | no | no | yes | transactional producer, and Kafka in the request path |
| Polling outbox | no | no | yes, consumers dedupe | yes, with care for several relays | an outbox table, a relay, cleanup |
| Outbox + CDC (Debezium) | no | no | yes, consumers dedupe | yes (commit order) | Kafka Connect, a replication slot |

### How to say it in an interview

> "Writing to the database and publishing to Kafka in one method is a dual write: if the send fails
> after the commit the event is lost, and if the transaction rolls back after the send there is an
> event for something that never happened. Sending after commit and Kafka transactions both leave a
> gap between two commits. So I write the event to an outbox table in the same transaction as the
> change, and a relay, or Debezium reading the WAL, publishes it. That is at least once, so every
> event carries an id from the outbox row, consumers dedupe on it, and with several relays I use
> `FOR UPDATE SKIP LOCKED` without letting a later event of an aggregate overtake an earlier one."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```

This removes the Kafka and Postgres containers and everything in them: the topic, the offsets and
the tables.
