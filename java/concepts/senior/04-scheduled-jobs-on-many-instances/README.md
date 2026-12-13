# Scheduled Jobs on Many Instances — One Runner, or Shared Work

> **In `start/`, `./check` FAILS on purpose: 10 of 26 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 6 turn the other 16 green.

A billing service has a `@Scheduled` job: on the hour, from 09:00 to 17:00, it emails a payment
reminder to every customer with an overdue invoice. It was written and tested on one instance. Then
the service is scaled to three instances, and **every overdue customer gets three reminders**:
Spring runs a `@Scheduled` method on every instance that has the bean, and nothing in Spring knows
there are three of them.

This project lets you watch that happen, then fix it the ways a senior engineer is expected to
explain in an interview: elect one runner with ShedLock or a Postgres advisory lock, see each lock
fail, make the write itself safe, share the work with `FOR UPDATE SKIP LOCKED` instead of electing
anyone, and get time zones and missed runs right.

It answers the interview questions that separate a senior answer from a junior one:

- "You have a `@Scheduled` job and you scale to three pods. What happens?"
- "How do you make sure a scheduled job runs on only one instance?"
- "What is ShedLock? What are `lockAtMostFor` and `lockAtLeastFor` for?"
- "Can you use a Postgres advisory lock for this? What goes wrong with a connection pool?"
- "What if the job takes longer than the lock lasts?"
- "How do several workers take jobs from one table without doing the same job twice?"
- "Your server runs in UTC. When does `0 0 9 * * *` fire? What happens to a run while every pod is down?"

## How the project models three instances

Each instance is a real Spring Boot application with its own web server, its own connection pool
(HikariCP, 3 connections) and its own scheduler, like one pod. `./demo` and the tests start three of
them **side by side in one JVM, against one database**:

```
   instance-1             instance-2             instance-3
   @Scheduled job         @Scheduled job         @Scheduled job
   pool of 3              pool of 3              pool of 3
          \                     |                     /
                     one PostgreSQL database
        invoice, email_outbox, shedlock, reminder_task
```

**A tick.** In production the scheduler calls the `@Scheduled` method when the cron says so, on
every instance, within the same second. Waiting for real cron ticks would make the project slow and
the results random, so the instances share one frozen clock (an injected `Clock` bean). The
scheduler never fires by itself. Instead `./demo` and the tests call the same method on the same
bean, at the moment the cron would. ShedLock's proxy, the advisory lock and the queue all run exactly
as they would for a real tick.

**Overlap, every time.** A gate (`deploy/Gate.java`) holds a run inside the job, right after it has
loaded the invoices it is going to remind, until every other instance's tick has either got into the
job too or given up. So "instance-1 is still sending when instance-2's tick fires" happens on every
run instead of once a month. Moving the shared clock forward ("it is now 10:00") is how a long run,
an expired lock or a lease is shown, without waiting an hour.

Sending an email is a row in `email_outbox`. One row is one email a customer received.

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC, `JdbcClient`, `@Scheduled`, no JPA)
- **ShedLock 7.5.0** (`shedlock-spring` and `shedlock-provider-jdbc-template`). The 7.x line is the one
  built for Spring Framework 7 and Boot 4; 6.x is for Spring 6 and Boot 3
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
docker compose up -d      # Postgres on port 5474
./demo                    # watch three instances send 150 reminders for 50 invoices
./check                   # 10 of 26 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Every run starts from an empty database.

```
./demo                                  Task 1: every instance runs the job
./demo --one-by-one                     Task 1: the same, but the runs do not overlap
./demo --scenario shedlock              Task 2: one runner, elected with ShedLock
./demo --scenario advisory-session      Task 3: a session-level advisory lock and a pool (stays broken)
./demo --scenario advisory              Task 3: a transaction-level advisory lock on a held connection
./demo --scenario lock-expiry           Task 4: the run takes longer than lockAtMostFor
./demo --scenario no-lock --write conditional   Task 4: no lock at all, only the safe write
./demo --scenario queue --batch 1       Task 5: every instance takes work from a queue
./demo --scenario queue-crash           Task 5: a worker dies holding claimed tasks
./demo --scenario missed-run            Task 6: time zones, and a day with no run
./demo --instances 5 --invoices 200     more instances, more invoices
./demo --scenario lock-expiry --pause   hold the interesting moment for 30 seconds, for ./inspect
./demo --help
```

Every run ends with a `RESULT:` line, for example
`RESULT: DUPLICATED. 3 instances, 50 overdue invoices, 150 reminders` or
`RESULT: OK. 3 instances, 50 reminders, work split 17/16/17`.

### `./inspect` — look inside the database

Shows the `shedlock` table (who holds the lock, until when), every advisory lock in `pg_locks` with
the instance whose connection holds it and that session's state, each instance's connections, the
reminders per customer with duplicates flagged, and the queue by state and `claimed_by`. Run it after
a demo, or in a second terminal while `./demo --scenario ... --pause` waits.
`./inspect --watch` refreshes every second.

### `./check` — are the acceptance criteria met?

`./check 2` runs the checks for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/
├── java/com/amigoscode/scheduling/
│   ├── invoice/   InvoiceStore (which invoices are due: Task 6), ReminderSender (sendNaive stays
│   │              broken, sendOnce: Task 4)
│   ├── job/       one ReminderJob per strategy, picked by app.reminders.strategy:
│   │              NoLock (stays broken), ShedLock (Task 2), SessionAdvisoryLock (stays broken),
│   │              AdvisoryLock (Task 3). SchedulingConfig: clock, scheduler, ShedLock (Task 2)
│   ├── queue/     ReminderQueue and QueueReminderJob (Task 5)
│   ├── deploy/    Instance (one running app), Cluster, Gate, Rounds, MutableClock. Nothing to change here
│   └── demo/      the demo and inspect tools. Nothing to change here
└── resources/
    ├── schema.sql              the tables (the shedlock table goes here in Task 2)
    └── application.properties  the cron, the zone, the strategy, the queue's lease
```

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See every instance run the job | `./check 1` (passes: it documents the bug) |
| 2 | Elect one runner with ShedLock | `./check 2` |
| 3 | Elect one runner with a Postgres advisory lock, and see the pool pitfall | `./check 3` |
| 4 | Let the lock expire, and make the write itself idempotent | `./check 4` |
| 5 | Share the work: a queue with `FOR UPDATE SKIP LOCKED` and a lease | `./check 5` |
| 6 | Time zones and missed runs | `./check 6` |
| 7 | Compare, and what to say in an interview | you answer questions |

Tasks 3, 5 and 6 include checks that pass from the start: they pin down facts about Postgres and
Spring (a session-level lock lives on a connection, Spring does not catch up missed runs) so you can
quote them.

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 26 of 26.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

Related projects: [Locking](../../junior-mid/08-locking/),
[Idempotency](../../junior-mid/09-idempotency/),
[Constraints and races](../../junior-mid/11-constraints-and-races/),
[Zero-downtime migrations](../01-zero-downtime-migrations/) (the same several-instances-in-one-JVM
setup).

<details>
<summary>Spoiler: the fixes</summary>

**ShedLock (Task 2).** The `shedlock` table, `@EnableSchedulerLock(defaultLockAtMostFor = "50m")`, a
`JdbcTemplateLockProvider` with `withLockedByValue(instance)`, and
`@SchedulerLock(name = "invoice-reminders", lockAtMostFor = "50m", lockAtLeastFor = "5m")` on the job.

**Advisory lock (Task 3).** Take one connection from the pool, `setAutoCommit(false)`,
`select pg_try_advisory_xact_lock(7001)`, run the job, `commit()`. The lock lives exactly as long as
that transaction, on a connection the pool cannot close while it is in use.

**Idempotent write (Task 4).** `update invoice set reminder_sent_at = :now where id = :id and
reminder_sent_at is null`, and send only when it changed 1 row. The lock is an optimisation; this is
the correctness guarantee.

**Queue (Task 5).** Claim with `select ... where state = 'READY' or (state = 'CLAIMED' and
claimed_at < :leaseExpiredBefore) order by id limit :n for update skip locked`, then mark them
claimed. Complete with `where id = :id and claimed_by = :me and attempts = :attempts`: the attempt
number is a fencing token.

**Time (Task 6).** `zone = "${app.reminders.zone}"` on every `@Scheduled`, and
`where due_date < :today and reminder_sent_at is null` instead of "fell due yesterday".

</details>
