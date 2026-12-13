# Kafka Keys and Ordering — Partitions, Consumer Groups and Lag

> **In `start/`, `./check` FAILS on purpose: 15 of 25 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4 and 5 turn the other 10 green.

An order service publishes what happens to each order to Kafka: `CREATED`, `PAID`, `SHIPPED`, or
`CANCELLED`. A shipping service reads those events and keeps a small state machine per order. After
a deploy it works through a backlog of 280 events, and about half of the 100 orders arrive out of
order: the shipping service sees `SHIPPED` before `PAID`, and some orders end up in the wrong status. This
project lets you watch that happen, fix it with one argument, and then look at the traps that are
still there after the fix.

It is the first project of the messaging track. You do not need to know Kafka: every word is
explained the first time it comes up.

It answers the interview questions students most often get wrong:

- "Does Kafka guarantee the order of messages?"
- "What is a partition? What is an offset? What is a consumer group?"
- "What does the message key do?"
- "I have 3 partitions and 10 consumers. What happens?"
- "Two services read the same topic. Does each get every message?"
- "Can messages with the same key still arrive out of order?"
- "What is consumer lag, and how do you measure it?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring for Apache Kafka 4.0 (Kafka client 4.1)
- **Apache Kafka 4.1** in Docker (the official `apache/kafka` image, KRaft mode, no ZooKeeper)
- JUnit 5, AssertJ, Testcontainers

## What you need

- JDK 25
- Docker, running

You do not need the Kafka command line tools (`kafka-topics.sh` and friends): the tools below talk
to Kafka from Java, through the same client your application uses.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Kafka on port 9201
./demo                    # 100 orders, and the shipping service sees them out of order
./check                   # 15 of 25 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two. Kafka needs about
10 seconds to start; `docker compose up -d --wait` waits for it.

When you are finished: `docker compose down`. That also deletes every topic and offset, so the next
`docker compose up -d` starts from an empty Kafka.

## The three tools

### `./demo` — see what happens

Starts the real application with its consumers stopped, publishes the events of 100 orders (as
after a deploy or a crash: a backlog), then starts the consumers and prints where every event went
and what the consumers saw. Every run skips what earlier runs left on the topic. Ends with a
`RESULT` line.

```
./demo                                  events published without a key
./demo --scenario key                   events published by OrderEventPublisher.publish (your fix)
./demo --scenario emails                which order customers got their emails in
./demo --scenario resize                partitions are added half way through
./demo --orders 1000                    more orders
./demo --concurrency 5                  run 5 shipping consumers instead of shipping.concurrency
./demo --pause                          wait 20 s before the consumers start and 30 s after, for ./inspect
./demo --help
```

### `./inspect` — look inside Kafka

Asks the broker, through the AdminClient: every topic and partition with its leader and offsets,
every consumer group with its members and the partitions each member owns, the lag of every group
on every partition, and the idempotent producers writing to `orders`. Run it in a second terminal
while `./demo --pause` is running. `./inspect --watch` refreshes every 2 seconds.
`./inspect --order order-0042` also finds every event of one order and the partition its key maps to.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way. The integration tests start their own
Kafka with Testcontainers, so they do not touch the one from `compose.yaml`.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/java/com/amigoscode/kafkaordering/
├── order/
│   ├── OrderEventPublisher.java       the order service's producer. THE FIRST BUG IS HERE
│   ├── KeylessSpreadPartitioner.java  picks the partition (see "Read this first" below)
│   └── OrderTopic.java                the orders topic, 3 partitions
├── shipping/
│   ├── ShippingListener.java          @KafkaListener, consumer group "shipping"
│   └── OrderTracker.java              the per-order state machine
├── notification/
│   ├── NotificationListener.java      @KafkaListener, consumer group "notifications"
│   └── CustomerNotifier.java          turns an event into an email
├── lag/ConsumerLag.java               lag from the AdminClient, used by ./inspect
└── demo/                              the demo and inspect tools. Nothing to change here
start/src/main/resources/application.properties   two more bugs are in here
```

`OrderEventPublisher.publishWithoutKey` stays broken for ever, so you can always compare against it.
You fix `publish`.

### Read this first: why the demo uses its own partitioner

Kafka's default partitioner does **not** spread records without a key one by one. It is "sticky": it
fills a batch of about 16 KB for one partition, then moves on to the next. A demo of 280 small events
would land on a single partition and look fine. In production, with a steady stream of events, the
events of one order are minutes apart, so they end up in different batches and on different
partitions anyway. `KeylessSpreadPartitioner` moves on after every keyless record, so 100 orders
show you in a second what a busy day shows you in production. For records **with** a key it does
exactly what Kafka's default partitioner does. Task 1 has a check that proves both.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See the events arrive out of order | `./check 1` (passes: it documents the bug) |
| 2 | Fix it with a key | `./check 2` |
| 3 | Inspect partitions, offsets and keys | you answer questions |
| 4 | Partitions are the unit of parallelism | `./check 4` |
| 5 | Ordering traps a key does not fix | `./check 5` |
| 6 | Consumer lag | `./check 6` (passes: it documents how lag works) |
| 7 | Compare and explain | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 25 of 25.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**The bug.** `OrderEventPublisher.publish` sends every event without a key. Without a key the
events of one order land on different partitions. Kafka keeps order only **within** a partition, and
each partition is read by a different consumer at its own speed, so `SHIPPED` can be processed
before `PAID`.

**Fix 1, a key (Task 2).** `kafka.send("orders", event.orderId(), event.toValue())`. The partition is
`murmur2(key) % partitions`, so every event of one order goes to the same partition, is read by the
same consumer, one after the other.

**Fix 2, concurrency (Task 4).** `shipping.concurrency=5` on a topic with 3 partitions leaves 2
consumers idle: a partition belongs to exactly one consumer of a group. Set it to 3. If you need more
parallelism you need more partitions, which is the first trap of Task 5.

**Fix 3, the traps (Task 5).** `@Async` on `CustomerNotifier.emailCustomer` hands each event to a
thread pool, so the emails of one order race each other although they were read in order: remove it.
`spring.kafka.producer.acks=1` silently switches the idempotent producer off, and without it a retried
batch can land after the batch behind it: remove the line (the Kafka 4 defaults are `acks=all`,
`enable.idempotence=true`, `max.in.flight.requests.per.connection=5`). And adding partitions to a
topic moves about half of the keys to a new partition: there is no code fix, you plan the partition
count up front.

</details>
