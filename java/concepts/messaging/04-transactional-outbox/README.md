# The Transactional Outbox — Dual Writes, Lost and Ghost Events

> **In `start/`, `./check` FAILS on purpose: 13 of 24 checks pass.** That is the exercise, not a
> broken checkout. Tasks 3, 5 and 6 turn the other 11 green.

An order service saves every order in Postgres and publishes an `OrderPlaced` event to Kafka. A
billing service reads the events and creates an invoice for each order. The code is three lines in
one `@Transactional` method: save the order, `kafkaTemplate.send(...)`, take the item out of stock.
Kafka goes down for five seconds and **20 of 100 orders are never invoiced**: they are in the
database, their events are gone. On another day four customers try to buy something that has just
sold out, their orders roll back, and **billing invoices four orders that do not exist**. This
project lets you watch both happen, see why the two obvious fixes do not work, and fix it with the
transactional outbox. Then you look at what the outbox costs: duplicates, several relays, ordering
and a table that grows for ever.

It is the fourth project of the messaging track. Keys, partitions and consumer groups are explained
in [`01-kafka-keys-and-ordering`](../01-kafka-keys-and-ordering/), at least once delivery and
idempotent consumers in [`02-offsets-and-delivery-guarantees`](../02-offsets-and-delivery-guarantees/).
This project uses them, and explains each word again where it matters.

It answers the interview questions students most often get wrong:

- "You save to the database and publish an event. What can go wrong?"
- "Why not just send the event after the commit?"
- "Kafka has transactions. Why can't you use them to make it atomic?"
- "What is the transactional outbox? Who reads the outbox table?"
- "Is the outbox exactly once?"
- "You run three instances of the service. Does every instance publish every event?"
- "How do you keep the events of one order in order?"
- "What about CDC and Debezium? What is the inbox pattern?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring for Apache Kafka 4.0 (Kafka client 4.1), Spring JDBC
- **Apache Kafka 4.1** in Docker (the official `apache/kafka` image, KRaft mode, no ZooKeeper)
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, Testcontainers

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d --wait   # Kafka on port 9204, Postgres on port 5464
./demo                        # 100 orders, Kafka down for 5 seconds: 20 orders lose their event
./check                       # 13 of 24 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two. Kafka needs about
10 seconds to start; `--wait` waits for it.

When you are finished: `docker compose down`. That also deletes the topic and the tables.

## The three tools

### `./demo` — see what happens

Starts the real application, places orders from 8 threads (8 customers at once) and counts what
ends up in Postgres and what ends up on the topic. Every run starts from empty tables and an empty
topic. Ends with a `RESULT` line.

```
./demo                                  the dual write while Kafka is down for 5 seconds
./demo --scenario ghost                 the dual write, and 4 orders roll back after the send
./demo --scenario after-commit          the first obvious fix: send after the commit
./demo --scenario kafka-tx              the second obvious fix: a Kafka transaction
./demo --scenario outbox                OrderService.placeOrder (your fix) and the relay
./demo --scenario relay-crash           the relay crashes after publishing, before marking the rows
./demo --scenario two-relays            two relays poll the same outbox
./demo --orders 1000                    more orders
./demo --pause                          keep Kafka down for 20 seconds, so you can run ./inspect
./demo --help
```

### `./inspect` — look inside the outbox

Shows the outbox rows by status with their age, the oldest event still waiting, which relay sent
how many rows, the orders in Postgres against the distinct events on the topic (read with
`isolation.level=read_committed`, as billing reads it), and the duplicates billing has seen. Run it
in a second terminal while `./demo --scenario outbox --pause` is running. `./inspect --watch`
refreshes every 2 seconds.

### `./check` — are the acceptance criteria met?

`./check 3` runs the tests for Task 3 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way. The integration tests start their own Kafka
and Postgres with Testcontainers, so they do not touch the ones from `compose.yaml`.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/java/com/amigoscode/outbox/
├── order/
│   ├── OrderService.java          placeOrder and cancelOrder. THE FIRST BUG IS HERE
│   ├── Orders.java                the orders and stock tables
│   └── OrderEvent.java            OrderPlaced / OrderCancelled, key = order id, event id in a header
├── outbox/
│   ├── Outbox.java                writes a row to the outbox table
│   ├── OutboxRelay.java           publishes the outbox to Kafka. TWO MORE BUGS ARE HERE
│   ├── OutboxCleanup.java         deletes old rows. AND ONE HERE
│   └── RelayWorker.java           runs the relays in the background
├── billing/
│   ├── BillingListener.java       @KafkaListener, consumer group "billing"
│   └── Billing.java               one invoice per order. ANOTHER BUG IS HERE
├── naive/                         the dual write and the two obvious fixes, kept for comparison
├── fault/                         CrashSwitch and KafkaOutage: how the demo and the tests break things
└── demo/                          the demo and inspect tools. Nothing to change here
start/src/main/resources/schema.sql    the tables, including the outbox
```

The classes in `naive/` stay as they are for ever, so you can always compare against them. You fix
`OrderService`, `OutboxRelay`, `OutboxCleanup` and `Billing`.

### Read this first: how the demo takes Kafka down

A demo cannot pull a network cable. `KafkaOutage` sets `max.message.bytes=1` on the `orders` topic,
so the broker refuses every record and stores nothing. For the order service that looks exactly
like a broker that is down: `send()` returns at once, and a moment later, in the background, the
record fails. Pausing the Docker container would be worse: a request that reached the paused broker
is still written when it wakes up, after the producer has already reported it as failed, so the
counts would change from run to run.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: the dual write loses events and invents them | `./check 1` (passes: it documents the bug) |
| 2 | Why the obvious fixes do not work | `./check 2` (passes: it documents the holes) |
| 3 | The transactional outbox | `./check 3` |
| 4 | Inspect the outbox | you answer questions |
| 5 | The relay delivers at least once | `./check 5` |
| 6 | Several relays, ordering and cleanup | `./check 6` |
| 7 | Alternatives and the interview answer | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 24 of 24.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**The bug.** `OrderService.placeOrder` writes to two systems, Postgres and Kafka, and nothing makes
the two writes succeed or fail together. If the send fails after the commit, the order has no event.
If the send works and the transaction then rolls back, the event has no order.

**Fix 1, the outbox (Task 3).** `placeOrder` and `cancelOrder` write the event to the `outbox` table,
in the same transaction as the order: `outbox.add(OrderEvent.placed(order.id()))` instead of
`kafka.send(...)`. One database, one transaction, one commit. The relay publishes the rows later and
retries until Kafka takes them.

**Fix 2, duplicates (Task 5).** The relay publishes, then marks the rows as sent. A crash in between
publishes them again: at least once. The relay must send the event id of the row (not a new one per
send), and billing must remember the event ids it has handled, in the same transaction as the
invoice, and skip a repeat.

**Fix 3, several relays (Task 6).** Two relays read the same unsent rows and both publish them.
`for update skip locked` lets each relay lock its batch and skip the rows another relay holds. A
`not exists` on an earlier unsent row of the same order keeps a later event from overtaking an
earlier one. And the cleanup must only delete rows that were sent, never rows that are still
waiting.

</details>
