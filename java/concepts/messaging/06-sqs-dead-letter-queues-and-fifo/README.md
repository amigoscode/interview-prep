# SQS Dead-Letter Queues and FIFO — A Poison Message, a Redrive, and Events in the Wrong Order

> **In `start/`, `./check` FAILS on purpose: 11 of 25 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4 and 6 turn the other 14 green.

A bank's ledger service reads account events from an SQS queue: "deposit 100 into ACC-04",
"withdraw 60 from ACC-04". Three workers poll the queue and update the balances in Postgres. One
event arrives cut off half way, so it is not valid JSON. It fails, comes back a second later, fails
again, and keeps doing that for ever: nothing ever takes it off the queue. Then a deposit times out
once and is retried, and by the time it lands, the withdrawal sent after it has already been
declined. This project lets you watch both happen, add a dead-letter queue, redrive the messages
after fixing the bug, and move the events to a FIFO queue, where you meet the price of ordering.

It answers the interview questions students most often get wrong:

- "What is a poison message, and what does SQS do with one?"
- "What is a dead-letter queue? What does `maxReceiveCount` mean, exactly?"
- "You fixed the bug. How do you get the messages out of the dead-letter queue?"
- "Does a standard SQS queue keep messages in order?"
- "What does a FIFO queue guarantee? What is a message group? What is deduplication?"
- "What happens to a FIFO message group when one of its messages keeps failing?"
- "Standard or FIFO: which would you choose, and what does each cost?"

New to dead-letter queues? The words you need are explained in
[`TASKS_GUIDED.md`](TASKS_GUIDED.md): poison message, redrive policy, `maxReceiveCount`, dead-letter
queue and redrive in Task 1; message group and deduplication id in Task 6. This project is the sequel to
[SQS Visibility Timeout](../05-sqs-visibility-timeout/), which explains receive, delete, in flight,
visibility timeout and receive count. You can start here, but that one comes first.

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring JDBC, Jackson
- **AWS SDK for Java v2** (`SqsClient`), used directly, so every redrive policy, receive, delete and
  message move is a line of code you can read
- **ElasticMQ 1.7.1** in Docker, an SQS-compatible emulator (see below)
- **PostgreSQL 17** in Docker: the balances, the ledger, and a log of every attempt at every message
- JUnit 5, AssertJ, Awaitility, Testcontainers

## What you need

- JDK 25
- Docker, running

No AWS account, no signup, no token, no AWS CLI.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # ElasticMQ on port 9326, Postgres on port 5466
./demo                    # watch two broken events come back every second
./check                   # 11 of 25 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts the application, creates a new queue and its dead-letter queue, sends account events, runs
three workers against them and prints what happened. Ends with a `RESULT` line: `POISON`,
`OUT OF ORDER`, `STILL FAILING`, `DUPLICATE`, `DLQ NOT EMPTY`, `MISSED ALARM` or `OK`.

```
./demo                                    20 deposits; one is not valid JSON, one has no reference
./demo --queue fifo                       the same on a FIFO queue: see who waits behind the broken one
./demo --scenario redrive                 two events wait in the dead-letter queue: send them back
./demo --scenario ordering                20 accounts, deposit 100 then withdraw 60; 7 deposits fail once
./demo --scenario ordering --queue fifo   the same on a FIFO queue
./demo --events 50 --workers 5            more events, more workers
./demo --queue fifo --pause               visibility timeout 5 s: time to run ./inspect
./demo --help
```

### `./inspect` — look inside both queues

Shows the source queue and its dead-letter queue exactly as SQS reports them
(`ApproximateNumberOfMessages`, `ApproximateNumberOfMessagesNotVisible`, `RedrivePolicy`,
`FifoQueue`, `ContentBasedDeduplication`, `QueueArn`), the messages in the dead-letter queue with
their receive counts, send times and bodies, every event that failed and why, and every account's
balance with its ledger entries in the order they were handled. `./inspect --watch` refreshes every
second.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.** They run real
workers against a real ElasticMQ and a real Postgres, started by Testcontainers. The queues in the
tests have a 1 second visibility timeout, and the tests wait for conditions; they never assert how
long something took.

## The code

```
start/src/main/java/com/amigoscode/sqsdlq/
├── sqs/
│   ├── Queues.java                creates the queue and its dead-letter queue. Tasks 2 and 6
│   ├── EventPublisher.java        sends account events. Task 6
│   ├── DeadLetters.java           peek into the dead-letter queue, send its messages back. Task 4
│   ├── DeadLetterAlarm.java       the alarm on the dead-letter queue. Task 4
│   └── SqsConfig.java             the SqsClient: endpoint, fake region, dev-only credentials
├── account/
│   ├── AccountEventHandler.java   read the JSON, fraud check, update the balance. Task 4
│   ├── Ledger.java                balances and ledger entries in Postgres. Task 4
│   ├── EventJson.java             JSON in and out
│   └── Attempts.java              writes event_attempt: one row per attempt at a message
├── worker/
│   ├── WorkerSettings.java        MaxNumberOfMessages and WaitTimeSeconds per queue type. Task 6
│   ├── EventWorker.java           receive, handle, delete the ones that worked
│   └── WorkerGroup.java           runs each worker on its own thread
└── demo/                          the demo and inspect tools. Nothing to change here
```

## About ElasticMQ

The project runs against [ElasticMQ](https://github.com/softwaremill/elasticmq)
(`softwaremill/elasticmq-native:1.7.1`), an open-source server that speaks the SQS API. The AWS SDK
talks to it exactly as it talks to SQS; only the endpoint is different. Every behaviour this project
relies on was checked against it: `RedrivePolicy` set in `CreateQueue` or `SetQueueAttributes`, the
move to the dead-letter queue, `DeadLetterQueueSourceArn`, `StartMessageMoveTask`, FIFO queues,
message groups, `MessageDeduplicationId` and content-based deduplication.

Why not LocalStack? Since March 2026 the `localstack/localstack` image asks for an auth token at
start-up, which means an account. ElasticMQ needs nothing.

It is an emulator, not SQS. The differences that matter here:

| | Real SQS | ElasticMQ 1.7.1 |
|---|---|---|
| Dead-letter queue type | "The dead-letter queue of a FIFO queue must also be a FIFO queue. Similarly, the dead-letter queue of a standard queue must also be a standard queue." | Accepts a standard dead-letter queue for a FIFO queue. Not enforced |
| Retention in the dead-letter queue | Standard: the clock keeps running from the original send. FIFO: it restarts on the move | No `MessageRetentionPeriod` attribute at all. `SentTimestamp` is kept for both types |
| A redriven message | "considered new messages with a new `messageID` and `enqueueTime`" | Keeps its message id |
| `ListMessageMoveTasks` | Lists the last 10 move tasks | **Crashes the server** (the JVM exits). This project never calls it |
| `StartMessageMoveTask` with no `DestinationArn` on a queue that is not a dead-letter queue | Not used here | Never answers: the call times out after about 21 seconds |
| `ListDeadLetterSourceQueues` | Lists the queues whose redrive policy points here | Misses a redrive policy set with `SetQueueAttributes` |
| Standard queue order | Best-effort: "Occasionally, messages might be delivered in an order different from which they were sent" | Send order, unless a retry or a second worker changes it |
| FIFO throughput | 300 calls per second per API action by default, more in high throughput mode | No limit |
| Delete with an old receipt handle | Succeeds, the message may not be deleted | Refused with `ReceiptHandleIsInvalid` |

In production you would probably not write the receive loop yourself. Spring Cloud AWS gives you
`@SqsListener`; version 4.2.2 supports Spring Boot 4.0, and it needs `spring-boot-starter-json` on
the classpath (this project has it already, for Jackson). It is left out on purpose: the redrive
policy, the queue type, the group id and the deduplication id are yours to choose either way, and
they are the lesson.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See the poison message | `./check 1` (passes: it documents the problem) |
| 2 | Add a dead-letter queue | `./check 2` |
| 3 | Inspect the dead-letter queue | `./check 3` (passes: the rules of dead-letter queues) |
| 4 | Fix the bug, redrive, alarm | `./check 4` |
| 5 | See a standard queue reorder events | `./check 5` (passes: it documents the problem) |
| 6 | Move the events to a FIFO queue | `./check 6` |
| 7 | FIFO and poison messages, then compare | `./check 7` (passes: the rules of FIFO queues) |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 25 of 25.

`start/` and `solution/` use the same containers. Every start drops the tables and creates them
again, and every `./demo` run makes new queues, so switching between them is safe.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**No redrive policy (Task 2).** `Queues.create` makes a dead-letter queue, but never tells the source
queue about it. A message that always fails is received, fails, comes back after the visibility
timeout, and does that for ever. Fix: a `RedrivePolicy` on the source queue, with the dead-letter
queue's ARN and `maxReceiveCount` 3. After the third failed receive, the next receive moves the
message to the dead-letter queue instead of returning it.

**The bug, the redrive and the alarm (Task 4).** A deposit paid in at a branch has no reference, and
`AccountEventHandler` calls `reference().strip()` on it. Fix the bug first. Then move the messages
back with `StartMessageMoveTask`: the redrive in `start/` receives and re-sends them, which copies
them and leaves the originals in the dead-letter queue. Make the handler idempotent with
`insert into processed_event ... on conflict do nothing` in its transaction, because a redrive plus
a copy re-sent by hand brings the same event twice. And alarm on the first dead-letter message, not
the tenth.

**Order (Tasks 5 and 6).** A standard queue promises no order. A deposit that fails once comes back a
second later, after the withdrawal behind it. A FIFO queue with `MessageGroupId` = account id keeps
each account's events in order and lets different accounts run in parallel. `MessageDeduplicationId`
= event id drops a second send of the same event within 5 minutes. And a FIFO worker receives one
message at a time: in a batch, the withdrawal would be handled right after its deposit failed.

**FIFO and poison (Task 7).** A message that keeps failing at the head of a group blocks the whole
group until it reaches the dead-letter queue. Then the group moves on without it, so the order is
broken anyway. `maxReceiveCount` is now the length of an outage for one account.

| | Standard queue | FIFO queue |
|---|---|---|
| Order | None promised | Per message group |
| Duplicates | Possible (at-least-once) | Deduplicated on send for 5 minutes; the consumer can still see one after a crash |
| Throughput | Nearly unlimited | 300 calls per second per API action by default; much more in high throughput mode |
| A poison message | Wastes receives until it is dead-lettered; nobody waits | Blocks its whole group until it is dead-lettered |
| Dead-letter queue | Standard | FIFO |

</details>
