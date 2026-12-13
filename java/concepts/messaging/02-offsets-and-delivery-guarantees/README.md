# Offsets and Delivery Guarantees — At Most Once, At Least Once, Idempotent Consumers

> **In `start/`, `./check` FAILS on purpose: 11 of 22 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4 and 5 turn the other 11 green.

A payments service publishes a `PaymentReceived` event to Kafka for every payment into a customer's
wallet. The wallet service reads those events and credits the balances in Postgres. Then the wallet
service crashes in the middle of a batch. When it comes back, 70 of 100 payments are never
credited: the money is gone, and Kafka says everything was processed. Fix that, crash it again, and
now 30 payments are credited twice. This project lets you watch both happen, make the consumer
idempotent, and then look at what rebalances and Kafka's "exactly once" really do.

It is the second project of the messaging track, after
[`01-kafka-keys-and-ordering`](../01-kafka-keys-and-ordering/). Partitions, offsets and consumer
groups are explained there; this project uses them.

It answers the interview questions students most often get wrong:

- "What is the difference between at most once, at least once and exactly once?"
- "When does a Kafka consumer commit its offset? When does Spring Kafka commit it?"
- "Your consumer crashed. What happens to the messages it was working on?"
- "How do you make a consumer idempotent? Why not use the offset as the id?"
- "What is `max.poll.interval.ms`? What happens when processing takes too long?"
- "Kafka has exactly-once semantics. So I do not need an idempotent consumer, right?"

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
docker compose up -d --wait   # Kafka on port 9202, Postgres on port 5462
./demo                        # 100 payments, a crash, and 70 of them are never credited
./check                       # 11 of 22 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down -v`. That deletes every topic, offset and wallet.

## The three tools

### `./demo` — see what happens

Starts the real wallet service with its consumer stopped, publishes the payments (a backlog, as
after a deploy), starts the consumer, crashes it, starts it again, and prints what happened to every
payment: how often it was handed to the listener, how many statement lines (credits) it got, the
committed offsets, and every wallet's balance against what it should be. Every run starts from an
empty topic, an empty consumer group and empty tables. Ends with a `RESULT` line.

```
./demo                                     crash after 30 of 100 payments, then restart
./demo --crashes 2                         crash twice
./demo --events 1000 --crashes 0           a backlog of 1000, no crash (Task 5)
./demo --scenario rebalance                two consumers, one freezes for longer than max.poll.interval.ms
./demo --scenario kafka-transactions       a Kafka transaction crashes half way (Task 6)
./demo --pause                             wait at the interesting moments, so you can run ./inspect
./demo --help
```

How the crash works: `CrashSimulator` (in `wallet/`) is called by the listener after every payment.
When the demo or a test arms it, it throws `SimulatedCrash` at an exact payment. The error handler
stops the consumer on the spot: nothing more is committed and the consumer leaves the group. For
the offsets, that is the same as `kill -9`. The one difference is that a killed process does not
say goodbye, so Kafka would wait `session.timeout.ms` (45 seconds) before handing its partitions to
someone else.

### `./inspect` — look inside Kafka and Postgres

For consumer group `wallet`: the committed offset against the end offset of every partition, and
the members of the group with their partitions. Then the wallet tables: how many statement lines,
how many duplicates, how many rows in `processed_events`, and every wallet's balance against the
sum of the payments on the topic. Run it in a second terminal while `./demo --pause` is waiting.
`./inspect --watch` refreshes every 2 seconds.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way. The integration tests start their own
Kafka and Postgres with Testcontainers, so they do not touch the ones from `compose.yaml`.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/java/com/amigoscode/kafkadelivery/
├── payment/
│   ├── PaymentReceived.java        the event: event id, wallet id, amount in cents
│   ├── PaymentPublisher.java       the payments service's producer (key = wallet id)
│   └── PaymentTopic.java           the payments topic, 3 partitions
├── wallet/
│   ├── WalletListener.java         @KafkaListener, group "wallet", one batch per poll. THE FIRST BUG IS HERE
│   ├── Wallets.java                credits a payment in Postgres. THE SECOND BUG IS HERE
│   ├── FraudCheck.java             20 ms before every credit
│   ├── WalletErrorHandling.java    what happens when the listener throws
│   └── CrashSimulator.java         pulls the plug for the demo and the tests. Nothing to change
├── exactlyonce/CreditForwarder.java  a Kafka read-process-write transaction (Task 6)
├── lag/ConsumerLag.java            committed offset and end offset, from the AdminClient
└── demo/                           the demo and inspect tools. Nothing to change here
start/src/main/resources/
├── application.properties          one more bug is in here (Task 5)
└── schema.sql                      wallet and statement_line
```

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: at most once | `./check 1` (passes: it documents the bug) |
| 2 | Commit after processing: at least once | `./check 2` |
| 3 | At least once means duplicates | you answer questions |
| 4 | The idempotent consumer | `./check 4` |
| 5 | Rebalances and `max.poll.interval.ms` | `./check 5` |
| 6 | What "exactly once" in Kafka really means | `./check 6` (passes: it documents Kafka) |
| 7 | Compare and explain | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 22 of 22.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

Next in the track: [`../04-transactional-outbox/`](../04-transactional-outbox/), which solves the
other half of the problem: writing to your database and publishing to Kafka without losing either.

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**The bug.** `WalletListener` calls `ack.acknowledge()` before it credits the batch. With
`ack-mode=manual_immediate` that commits the offsets of the whole batch there and then. A crash
half way through the batch leaves offsets that say "done" for payments nobody credited. After the
restart Kafka starts after them: at most once.

**Fix 1, commit after processing (Task 2).** Move `ack.acknowledge()` after the loop. Now a crash
means the batch comes again from the last commit: at least once. Nothing is lost, but every payment
credited before the crash is credited twice.

**Fix 2, the idempotent consumer (Task 4).** A `processed_events` table with the event id as primary
key. `Wallets.credit` inserts the id with `on conflict do nothing` in the same transaction as the
credit, and stops if nothing was inserted. The id is the one the payments service put in the event:
an offset is not an identity, because the same event can be sent twice and land at two offsets.

**Fix 3, size the batch (Task 5).** `max.poll.interval.ms=5000` with the default 500 records per poll
and 20 ms per payment is a 10 second batch. Kafka takes the partitions away after 5 seconds, the
commit is refused and the same batch comes back, for ever. `spring.kafka.consumer.max-poll-records=100`
makes a batch 2 seconds.

**Kafka's exactly once (Task 6)** covers Kafka to Kafka: reading, writing and committing offsets in
one Kafka transaction, read by `read_committed` consumers. It does not cover your database.

</details>
