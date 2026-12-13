# SQS Visibility Timeout — Lose a Job, Run a Job Twice, Fix Both

> **In `start/`, `./check` FAILS on purpose: 6 of 23 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 6 and 7 turn the other 17 green.

An invoicing service puts one job per invoice on a queue: "render invoice INV-0007 and e-mail it to
the customer". Three worker instances poll the queue. The worker deletes each message as soon as it
receives it, then does the job. Three jobs crash half way through, and those three customers
never get their invoice. Nothing is left on the queue, and nothing was logged as lost. This project
lets you watch that happen, fix it, and then hit the problem the fix creates: a slow job outlives
its visibility timeout, a second worker picks it up, and a customer gets the same e-mail twice.

It answers the interview questions students most often get wrong:

- "What is the visibility timeout in SQS?"
- "When should a consumer delete a message: before or after processing it?"
- "What happens if processing takes longer than the visibility timeout?"
- "SQS standard queues are at-least-once. What does that mean for your code?"
- "Short polling or long polling? What is `WaitTimeSeconds`?"
- "You received 10 messages in one batch and 2 failed. What do you delete?"

New to SQS? The words you need are explained in Task 1 of [`TASKS_GUIDED.md`](TASKS_GUIDED.md):
queue, message, receive, delete, in flight, visibility timeout, receipt handle, receive count, long
polling, at-least-once delivery.

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring JDBC
- **AWS SDK for Java v2** (`SqsClient`), used directly, so every receive, delete and visibility
  change is a line of code you can read
- **ElasticMQ 1.7.1** in Docker, an SQS-compatible emulator (see below)
- **PostgreSQL 17** in Docker: the fake mail server writes every e-mail it sends to a table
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
docker compose up -d      # ElasticMQ on port 9325, Postgres on port 5465
./demo                    # watch 20 jobs go in and 17 e-mails come out
./check                   # 6 of 23 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts the application, sends jobs to a new queue, runs several workers against it until every
message is gone, and prints what happened to every job that did not simply run once. Ends with a
`RESULT` line: `LOST`, `DUPLICATE`, `WASTEFUL` or `OK`.

```
./demo                                          20 jobs, 3 workers, every 6th job crashes once
./demo --scenario slow                          every 10th job takes 3.5 s; the visibility timeout is 2 s
./demo --scenario slow --visibility-timeout 10  the same, with a timeout sized to the job
./demo --scenario duplicates                    every 5th job is sent to the queue twice
./demo --scenario polling                       5 jobs arrive one per second: count the receives
./demo --scenario polling --wait 20             the same with long polling
./demo --scenario batch                         one worker: count the receive and delete calls
./demo --jobs 50 --workers 5                    more jobs, more workers
./demo --pause                                  visibility timeout 15 s: time to run ./inspect
./demo --help
```

### `./inspect` — look inside the queue

Shows the queue's attributes exactly as SQS reports them (`ApproximateNumberOfMessages`,
`ApproximateNumberOfMessagesNotVisible`, `ApproximateNumberOfMessagesDelayed`, `VisibilityTimeout`),
the jobs a worker is busy with right now and their receive counts, the jobs that crashed and are
waiting to come back, and every job that ran more than once. Run it in a second terminal while
`./demo --pause` is running. `./inspect --watch` refreshes every second.

SQS has no call that lists in-flight messages, so the job sections come from a `job_run` table the
workers write when they start and finish a job.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.** They run real
workers against a real ElasticMQ and a real Postgres, started by Testcontainers. The queue in the
tests has a 2 second visibility timeout, and the tests wait for conditions; they never assert how
long something took.

## The code

```
start/src/main/java/com/amigoscode/sqsvisibility/
├── worker/
│   ├── InvoiceWorker.java        receive, process, delete. THE BUG IS HERE. Tasks 2, 4 and 7
│   ├── WorkerSettings.java       MaxNumberOfMessages and WaitTimeSeconds. Task 7
│   ├── WorkerGroup.java          runs each worker on its own thread, polling in a loop
│   └── WorkerStats.java          what each worker did: receives, deletes, crashes
├── job/
│   ├── InvoiceEmailJob.java      render the PDF, send the e-mail. Task 6
│   ├── JobRuns.java              writes job_run: one row per run, SENT means an e-mail went out
│   └── FakeInvoiceRenderer.java  the slow part of the job, and where the demo makes it crash
├── sqs/
│   ├── SqsConfig.java            the SqsClient: endpoint, fake region, dev-only credentials
│   ├── Queues.java               create a queue, send a job, read the attributes
│   └── SqsCallCounter.java       counts every SQS call, empty receives included
└── demo/                         the demo and inspect tools. Nothing to change here
```

## About ElasticMQ

The project runs against [ElasticMQ](https://github.com/softwaremill/elasticmq)
(`softwaremill/elasticmq-native:1.7.1`), an open-source server that speaks the SQS API. The AWS SDK
talks to it exactly as it talks to SQS; only the endpoint is different. Every behaviour this project
teaches was checked against it: the visibility timeout, `ChangeMessageVisibility`, long polling up
to 20 seconds, `ApproximateReceiveCount`, the queue attributes, and the batch calls with their
partial failures.

Why not LocalStack? Since March 2026 the `localstack/localstack` image asks for an auth token at
start-up, which means an account. ElasticMQ needs nothing.

It is an emulator, not SQS. The differences that matter here:

| | Real SQS (standard queue) | ElasticMQ |
|---|---|---|
| Delete with an old receipt handle | Documented as: "the request will succeed, but the message might not be deleted" | Refused with `ReceiptHandleIsInvalid`, message not deleted |
| Duplicates | Possible even if you do everything right (at-least-once) | Only when your code causes them |
| Short polling | Asks a sample of servers: can come back empty, or with fewer messages, while messages are waiting | One server: sees every message |
| Queue attributes | Approximate, can lag by about a minute | Exact |
| Cost | Every call is a billed request, empty receives included | Free |
| Reusing a deleted queue's name | Wait 60 seconds | At once |

In production you would probably not write the receive loop yourself. Spring Cloud AWS gives you
`@SqsListener`; version 4.2.2 (November 2026) supports Spring Boot 4.0 (4.3 moves to Boot 4.2). It
was checked against this project's ElasticMQ and Boot 4.0.2, and it needs a JSON starter
(`spring-boot-starter-json`) on the classpath to start. It is left out on purpose: it receives,
deletes and polls for you, and those three things are the lesson. Task 7 of the guide shows what it
does for you.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See the jobs go missing | `./check 1` (passes: it documents the rules of SQS) |
| 2 | Delete only after success | `./check 2` |
| 3 | Inspect the retry | you answer questions |
| 4 | Keep a slow job hidden with a heartbeat | `./check 4` |
| 5 | Inspect the duplicate and the stale receipt handle | you answer questions |
| 6 | Make the job idempotent | `./check 6` |
| 7 | Long polling and batches, then compare | `./check 7` |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 23 of 23.

`start/` and `solution/` use the same containers. Every start drops the two tables and creates them
again, and every `./demo` run makes a new queue, so switching between them is safe.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**Delete first (Task 2).** `InvoiceWorker` deletes the message, then runs the job. A crash after the
delete loses the job for good: SQS has nothing left to redeliver. Fix: delete only after the job
succeeds. A crash then leaves the message in flight, and when its visibility timeout runs out SQS
hands it to the next receive, with `ApproximateReceiveCount` 2. That is at-least-once processing.
A job that crashes every time keeps coming back: in production a redrive policy moves it to a
dead-letter queue after `maxReceiveCount` receives.

**The slow job (Task 4).** The visibility timeout is a lease, not a lock. When a job takes longer
than the timeout, the message becomes visible again, a second worker receives it, and the job runs
twice. The first worker's delete then uses a receipt handle that is no longer the newest one.
Fixes: make the timeout longer than the slowest job (simple, but a crash now waits that long to be
retried), or keep it short and extend it with `ChangeMessageVisibility` while you work: a
heartbeat. Stop the heartbeat when a job crashes, so the message comes back.

**At-least-once (Task 6).** Even with a heartbeat, the same job can arrive twice: the producer
retried a send, the worker crashed after the e-mail and before the delete, or SQS itself delivered
a copy twice. Make the job idempotent: `insert into processed_job ... on conflict (job_id) do
nothing` inside the job's transaction. One statement, so two workers cannot both pass the check; one
transaction, so a crash rolls the claim back and the retry can still do the job.

**Polling and batches (Task 7).** `WaitTimeSeconds=0` is short polling: an idle worker makes
hundreds of empty, billed receives a second. `WaitTimeSeconds=20` is long polling: the receive waits
until a message arrives or 20 seconds pass. `MaxNumberOfMessages=10` takes up to 10 messages per
receive, and `DeleteMessageBatch` deletes them in one call. Delete only the ones that succeeded,
and read `failed()` in the response: a batch call can return HTTP 200 and still fail some entries.

| | Delete first | Delete after success | + heartbeat | + idempotent job |
|---|---|---|---|---|
| Crash half way | Job lost | Retried after the timeout | Retried after the timeout | Retried after the timeout |
| Job slower than the timeout | Runs once | Runs twice | Runs once | Runs once |
| Same job sent twice | Runs twice | Runs twice | Runs twice | Runs once |
| Delivery guarantee | At most once | At least once | At least once | At least once, effectively once |

</details>
