# Zero-Downtime Migrations — Changing the Schema While the App Serves Traffic

> **In `start/`, `./check` FAILS on purpose: 14 of 25 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 5 turn the other 11 green.

A customer table is in production. The team wants to rename `name` to `full_name`. The migration is
one line, it runs in a millisecond, and the moment it commits **every request from the old version
of the app fails**: during a rolling deploy the old version (v1) and the new version (v2) run at the
same time, against the same database, and v1 still asks for `name`.

This project lets you watch that happen, then make the same change the way a senior engineer is
expected to explain it in an interview: expand and contract over several releases, a backfill that
does not lock the table, migrations that give up instead of queueing everyone behind them, and
indexes built without blocking writes.

It answers the interview questions that separate a senior answer from a junior one:

- "How do you change a database schema while the app keeps serving traffic?"
- "Rename a column without downtime."
- "How would you backfill a new column on a table with 50 million rows?"
- "Your migration is instant. Why did the site go down while it ran?"
- "How do you add an index to a busy table?"
- "Can you roll back the app after the migration has run?"

## How the project models a rolling deploy

Each version of the app is a real Spring Boot application with its own web server and its own
connection pool, like one pod. `./demo` and the tests start several of them **side by side in one
JVM, against one database**:

```
                 load balancer (the demo sends requests to each version in turn)
                  /                                    \
   app v1: reads and writes "name"          app v2: starts, runs its migration, serves
                  \                                    /
                           one PostgreSQL database
```

A version knows which schema it expects (`release/Plan.java`) and runs the Flyway migrations up to
its own number when it starts, exactly like an app that runs Flyway on startup. A deploy is: the new
version starts and migrates while the old one keeps serving, then both serve for a while (the
**deploy window**), then the old one stops. During the window each version creates customers and
reads the ones the other version created. A request counts as an error when it fails, or when it
returns the wrong name.

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC, `JdbcClient`, no JPA)
- **Flyway 11** through `spring-boot-starter-flyway`, plus `flyway-database-postgresql`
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
docker compose up -d      # Postgres on port 5471
./demo                    # watch the rename break v1 during the deploy
./check                   # 14 of 25 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Every run starts from an empty database.

```
./demo                                   Task 1: v2 renames the column while v1 serves
./demo --scenario expand-contract        Task 2: the same rename over four deploys, v1 to v5
./demo --scenario backfill               Task 3: fill a new column while the app writes
./demo --scenario lock-queue             Task 4: a migration waits for a lock, everyone queues behind it
./demo --scenario index                  Task 5: add an index while the app inserts rows
./demo --scenario invalid-index          Task 5: what a failed CREATE INDEX CONCURRENTLY leaves behind
./demo --scenario lock-queue --pause     hold the interesting moment for 30 seconds, for ./inspect
./demo --help
```

Every run ends with a `RESULT:` line, for example
`RESULT: BROKEN. during the deploy window v1 failed 50 of 50 requests (v2 failed 0 of 50).`

### `./inspect` — look inside the database

Shows the Flyway history, the columns and indexes of `customer` (including invalid ones), every
session that is inside a transaction or waiting, who it is waiting for (`pg_blocking_pids`), and
which locks are held and which are waited for. Run it on its own after a demo, or in a second
terminal while `./demo --scenario ... --pause` runs. `./inspect --watch` refreshes every second.

### `./check` — are the acceptance criteria met?

`./check 2` runs the checks for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/
├── java/com/amigoscode/migrations/
│   ├── customer/        the app: one controller, and one CustomerStore per way of using the table
│   ├── release/         Plan (which code and migrations each version has), ReleaseConfig,
│   │                    LockTimeoutRetry (Task 4)
│   ├── backfill/        Backfill (Task 3) and V3__Backfill_full_name, a Flyway Java migration
│   ├── deploy/          Pod (one running version), Rollout (a rolling deploy). Nothing to change here
│   └── demo/            the demo and inspect tools. Nothing to change here
└── resources/db/
    ├── baseline/        V1: the customer table in production today
    ├── rename/          V2 renames the column (Task 1, stays broken for ever)
    ├── expand_contract/ empty: your migrations for Task 2
    ├── lock_queue/      V2 adds a column (Task 4)
    └── index/           V2 adds an index (Task 5)
```

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same six tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See the rename break v1 | `./check 1` (passes: it documents the bug) |
| 2 | Expand and contract over four deploys | `./check 2` |
| 3 | Backfill in batches, without locking the table | `./check 3` |
| 4 | Stop a migration from queueing everyone: `lock_timeout` and retry | `./check 4` |
| 5 | Build an index without blocking writes, through Flyway | `./check 5` |
| 6 | Compare, checklist, and what to say in an interview | you answer questions |

Tasks 4 and 5 include checks that pass from the start: they pin down facts about Postgres 17 (which
`ALTER TABLE` forms rewrite the table, what an invalid index is) so you can quote them.

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 25 of 25.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

Related projects: [Indexes](../../junior-mid/03-indexes/),
[Locking](../../junior-mid/08-locking/),
[Testing with a real database](../../junior-mid/18-testing-with-a-real-database/) (Flyway and
Testcontainers).

<details>
<summary>Spoiler: the fixes</summary>

**Expand and contract (Task 2).** One release per step, and every step keeps the version before it
working:

| Release | Migration it ships | Code |
|---|---|---|
| v2 | V2 add `full_name` (nullable, no default) | writes both columns, reads `name` |
| v3 | V3 backfill `full_name` (Java, batched) | writes both columns, reads `full_name` |
| v4 | V4 drop NOT NULL on `name` | writes and reads only `full_name` |
| v5 | V5 drop `name` | same as v4 |

**Backfill (Task 3).** Keyset batches of N rows, one transaction and one COMMIT per batch, only rows
where `full_name is null`, so a re-run carries on.

**Lock queues (Task 4).** `SET LOCAL lock_timeout = '2s'` at the top of the migration, and a
`FlywayMigrationStrategy` that runs `migrate()` again when it failed with SQLSTATE 55P03.

**Indexes (Task 5).** `CREATE INDEX CONCURRENTLY` alone in its migration (Flyway runs it outside a
transaction by itself), and `spring.flyway.postgresql.transactional-lock=false`. Without that
property, Flyway 11 holds a transaction open on a second connection, and the concurrent build waits
for it for ever.

</details>
