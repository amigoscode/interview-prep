# Retries and Dead Letter Topics — Poison Pills, Back-off and Replay

> **In `start/`, `./check` FAILS on purpose: 10 of 26 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 6 turn the other 16 green.

A fulfilment service reads order events from Kafka and asks the warehouse to reserve stock. One
morning a producer starts sending one order as JSON instead of the agreed text format. The
fulfilment consumer cannot read it, and it never gets past it: it tries again thousands of times a
second, and the 170 good orders behind it on the same partition wait for ever. This
project lets you watch that happen, bound the damage, park the bad event in a dead letter topic,
and send it back once the bug is fixed.

It is the third project of the messaging track. It assumes you know what a topic, a partition, an
offset and a consumer group are; [01 Kafka keys and ordering](../01-kafka-keys-and-ordering/)
explains them.

It answers the interview questions students most often get wrong:

- "What is a poison pill, and what happens when a consumer gets one?"
- "What does Spring Kafka do by default when a listener throws?"
- "What is a dead letter topic? What goes in it, and what do you do with it?"
- "Should every exception be retried?"
- "Blocking or non-blocking retries? What does each cost?"
- "How do you reprocess the dead letters once the bug is fixed?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring for Apache Kafka 4.0 (Kafka client 4.1)
- **Apache Kafka 4.1** in Docker (the official `apache/kafka` image, KRaft mode, no ZooKeeper)
- JUnit 5, AssertJ, Testcontainers

## What you need

- JDK 25
- Docker, running

You do not need the Kafka command line tools: the tools below talk to Kafka from Java.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d --wait   # Kafka on port 9203
./demo                        # one poison event, and its partition stops
./check                       # 10 of 26 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`. That also deletes every topic and offset.

## The three tools

### `./demo` — see what happens

Starts the real application with its consumers stopped, publishes 500 order events with one bad
event first (`order-0001`), starts the consumers and prints what happened to the bad event and to
the good events behind it. Every run skips what earlier runs left on the topics. Ends with a
`RESULT` line.

```
./demo                                  order-0001 is JSON the deserializer cannot read
./demo --scenario invalid               order-0001 has quantity 0: it fails validation on every try
./demo --scenario timeout               the warehouse times out twice for order-0001, then answers
./demo --scenario timeout --timeouts 5  ... five times
./demo --scenario emails                order-0001 is PLACED then CANCELLED; its PLACED email fails twice
./demo --scenario replay                send the dead letters in orders-dlt back to orders
./demo --events 2000                    more events
./demo --pause                          wait 20 s before the consumers start and 30 s after, for ./inspect
./demo --help
```

### `./inspect` — look inside Kafka

Asks the broker: every topic with its end offsets, every consumer group with its committed offsets
and lag, every dead letter topic with how many dead letters are still waiting to be replayed, the
newest dead letters with their headers decoded, and the retry topics. `./inspect --headers` also
prints every header of the newest dead letter as stored. `./inspect --watch` refreshes every 2
seconds.

### `./check` — are the acceptance criteria met?

`./check 3` runs the tests for Task 3 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way. The integration tests start their own
Kafka with Testcontainers, so they do not touch the one from `compose.yaml`.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/java/com/amigoscode/kafkaretries/
├── order/
│   ├── OrderEvent.java              order-0042;PLACED;SKU-7;2 on the wire
│   ├── OrderEventDeserializer.java  text -> OrderEvent; anything else throws MalformedOrderException
│   ├── OrderEventPublisher.java     the order service's producer (key = order id)
│   └── OrderTopics.java             the orders topic, 3 partitions
├── fulfilment/
│   ├── FulfilmentListener.java      @KafkaListener, group "fulfilment": validate, then reserve stock
│   ├── OrderValidator.java          throws InvalidOrderException
│   ├── SimulatedWarehouse.java      throws WarehouseTimeoutException when told to
│   └── ErrorHandling.java           what happens when a listener throws. EMPTY: Tasks 3 and 4
├── email/
│   ├── EmailListener.java           @KafkaListener, group "emails": one email per event (Task 5)
│   └── SimulatedEmailGateway.java   throws EmailTimeoutException when told to
├── dlt/DeadLetterReplayer.java      sends dead letters back to orders (Task 6)
├── lag/ConsumerLag.java             lag from the AdminClient, used by ./inspect
└── demo/                            the demo and inspect tools. Nothing to change here
start/src/main/resources/application.properties   the deserializer is configured here (Task 2)
```

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See one poison event stop a partition, and see what Spring Kafka does by default | `./check 1` (passes: it documents the defaults) |
| 2 | `ErrorHandlingDeserializer` | `./check 2` |
| 3 | Bounded retries and a dead letter topic | `./check 3` |
| 4 | Not every error deserves a retry | `./check 4` |
| 5 | Blocking and non-blocking retries | `./check 5` |
| 6 | Replay the dead letters, once | `./check 6` |
| 7 | Compare and explain | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 26 of 26.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**The bug.** The consumer uses `OrderEventDeserializer` directly. A record it cannot read makes
`poll()` itself throw. Spring Kafka's error handler cannot skip a record it never received, so the
consumer asks for the same record again, for ever, with no pause. Every event behind it on that
partition waits. And there is no error handler of our own: Spring Kafka's default tries a failing
event 10 times and then drops it, with one ERROR log line as the only trace.

**Fix 1 (Task 2).** `ErrorHandlingDeserializer` wraps `OrderEventDeserializer`. A record it cannot
read reaches the container with the exception attached, the error handler gets a
`DeserializationException`, and the partition moves on.

**Fix 2 (Task 3).** A `DefaultErrorHandler` bean with a `DeadLetterPublishingRecoverer` and
`FixedBackOff(500, 2)`: 3 attempts, then the record goes to `orders-dlt` (same partition, original
bytes, `kafka_dlt-*` headers saying why), then its offset is committed. The topic `orders-dlt` must
exist with as many partitions as `orders`.

**Fix 3 (Task 4).** `addNotRetryableExceptions(InvalidOrderException.class)`: a broken business
rule goes to the dead letter topic on the first failure. Timeouts keep their retries.

**Fix 4 (Task 5).** `@RetryableTopic` on `EmailListener`: a failed email moves to
`orders-emails-retry`, so the partition carries on, and the emails behind it overtake it. Plus a
`@DltHandler` of your own: Spring Kafka 4.0.2's built-in one fails here, and every failure sends
the dead letter to the dead letter topic again.

**Fix 5 (Task 6).** `DeadLetterReplayer` remembers how far it got: it starts at the committed offset
of its group `dlt-replay` and commits after each record it has re-published.

</details>
