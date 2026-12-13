# Guided Tasks — Zero-Downtime Migrations

The same six tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to run,
the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Pids, ids and timings will differ on your machine. The counts and the `RESULT` line should match.

**Before you start**

```bash
cd start
docker compose up -d
```

Read "How the project models a rolling deploy" in the [README](README.md). In one sentence: every
version of the app is a real Spring Boot app, and the demo runs two of them at once against one
database, the way a rolling deploy does for a few minutes.

---

## Task 1: See the Rename Break v1

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: rename. v2 renames customer.name to full_name in one migration.
A rolling deploy: v2 starts and migrates while v1 is still serving, then v1 is stopped.

Before the deploy
  v1 starts. Flyway applies V1 create customer. v1 reads name, writes name.
  v1 serves. 3 customers created over HTTP, 1000 more loaded with SQL.

Deploy 1 of 1: v1 -> v2
  v2 starts. Flyway applies V2 rename name to full name. v2 reads full_name, writes full_name.
  Deploy window: v1 and v2 both serve. The load balancer sends 50 requests to each, in turn:
    v1  POST /customers        -> 500 ERROR: column "name" of relation "customer" does not exist
    v2  POST /customers        -> 201 id 1004
    v1  GET  /customers/1004   -> 500 ERROR: column "name" does not exist
    v2  GET  /customers/1      -> 200 "Ada Lovelace"
    v1  GET  /customers/1      -> 500 ERROR: column "name" does not exist
    v2  GET  /customers/1      -> 200 "Ada Lovelace"
    ...
    v1: 50 requests, 50 failed
    v2: 50 requests, 0 failed
  v1 stopped. Every instance now runs v2.

RESULT: BROKEN. during the deploy window v1 failed 50 of 50 requests (v2 failed 0 of 50).
```

### What just happened

The migration is one line, and it is correct:

```sql
alter table customer rename column name to full_name;
```

v2 ran it when it started, before it served its first request. From that moment the column `name`
no longer exists. v1 is still running, because in a rolling deploy the old instances are only
stopped once the new ones are healthy. Every SQL statement v1 sends mentions `name`, so every v1
request fails. v2 is perfectly happy.

In production the deploy window lasts as long as the rollout: one instance at a time, with health
checks in between, is minutes. A load balancer that sends half the traffic to the old version turns
that into "half the requests failed for five minutes".

### "Then migrate after the deploy"

Turn it round: deploy v2 everywhere first, migrate afterwards. Now v2 runs against the old schema
and asks for `full_name`, which does not exist yet. Same outage, other version. And a rollback is the
same problem again: the old code against the new schema.

There is no order of "migrate" and "deploy" that makes a rename safe in one release. The fix is to
make every schema change **compatible with the version before it and the version after it**.

### Look at the database

`./inspect` shows V1 and V2 in the Flyway history, both with `success = t`. From the database's
point of view nothing went wrong.

### Check

```bash
./check 1
```

```
Task 1: See the rename break v1
  [PASS] Rename: v2 serves every request in the same window: the new version is fine, the old one is broken
  [PASS] Rename: once v2's migration has run, every v1 request in the deploy window fails (this documents the bug)
  2 of 2 pass
```

These pass on purpose. They pin the bug down. `db/rename/` stays broken for ever, so you can always
compare.

---

## Task 2: Expand and Contract

**The idea:** never change a column the running code uses. Add the new thing next to the old one
(expand), move the code over one release at a time, and remove the old thing only when no version
that can still run uses it (contract).

The six steps, and the release each one ships in:

| Step | Ships with | Why not one release earlier |
|---|---|---|
| Add `full_name` (nullable, no default) | v2 (migration V2) | It is the first step |
| Write both columns | v2 (code) | The column does not exist before V2 |
| Backfill `full_name` from `name` | v3 (migration V3) | v1 is still writing rows without `full_name` during deploy 1 |
| Read `full_name` | v3 (code) | Old rows are empty until the backfill has run |
| Stop writing `name` | v4 (code, and V4 drops its NOT NULL) | v2 still reads `name` during deploy 2 |
| Drop `name` | v5 (migration V5) | v3 still writes `name` during deploy 3 |

Read the right-hand column as a rule: **each step waits until the version that would break has been
stopped everywhere.** Each row is also safe to roll back one release, because the previous version
was running against exactly this schema a moment ago.

### Before

```bash
./demo --scenario expand-contract
```

```
Deploy 1 of 4: v1 -> v2
  v2 did not start: No migration with a target version 2 could be found. Ensure target is specified correctly and the migration exists.

RESULT: BROKEN. deploy 1 (v1 -> v2): v2 did not start: No migration with a target version 2 could be found. ...
```

v2 migrates to V2 when it starts, and there is no V2 yet. `./check 2` prints 0 of 6.

### Step 1: V2, add the column

Create `src/main/resources/db/expand_contract/V2__add_full_name.sql`:

```sql
alter table customer add column full_name text;
```

Nullable and without a default, on purpose. v1 never mentions `full_name`, so its inserts keep
working: they leave it null. A `NOT NULL` column would break every v1 insert. And it is a catalogue
change only: Postgres does not touch the existing rows (you will prove that in Task 4).

```bash
./demo --scenario expand-contract
```

```
Deploy 1 of 4: v1 -> v2
  v2 starts. Flyway applies V2 add full name. v2 reads name, writes name and full_name.
    v1  POST /customers        -> 201 id 1004
    v2  POST /customers        -> 500 Task 2: v2 is not written yet
    ...
    v1: 50 requests, 0 failed
    v2: 50 requests, 50 failed
```

The schema change is safe already: v1 has 0 errors. Now v2 itself.

### Step 2: v2 writes both, reads the old one

In `customer/WriteBothReadNameStore.java`:

```java
@Override
public long insert(String name, String email) {
    return jdbc.sql("insert into customer (name, full_name, email) values (:name, :name, :email) returning id")
            .param("name", name)
            .param("email", email)
            .query(Long.class)
            .single();
}

@Override
public Optional<Customer> find(long id) {
    return jdbc.sql("select id, name, email from customer where id = :id")
            .param("id", id)
            .query(Customer.class)
            .optional();
}
```

**Try the tempting mistake first.** Change the `find` query to
`select id, full_name as name, email ...` and run the demo:

```
    v1  GET  /customers/1005   -> 200 "v2 customer 1"
    v2  GET  /customers/1004   -> 200 but the name is null, expected "v1 customer 1"
    v1  GET  /customers/1      -> 200 "Ada Lovelace"
    v2  GET  /customers/1      -> 200 but the name is null, expected "Ada Lovelace"
    ...
    v1: 50 requests, 0 failed
    v2: 50 requests, 33 failed
```

No 500, no error in any log: rows v1 wrote have no `full_name` yet. Reading the new column before the
backfill returns empty data with a 200, worse than an outage because nobody notices. Put `name` back.

### Step 3: v3 reads the new one, still writes both

V3 is already written: `backfill/V3__Backfill_full_name.java` is a Flyway **Java** migration that
calls `Backfill.run(...)`. It runs when v3 starts, which is after v1 has gone: from then on every
running version writes `full_name`, so no row can end up empty after the backfill. (Task 3 is about
how it runs.)

In `customer/WriteBothReadFullNameStore.java`, the same `insert` as v2, and:

```java
@Override
public Optional<Customer> find(long id) {
    return jdbc.sql("select id, full_name as name, email from customer where id = :id")
            .param("id", id)
            .query(Customer.class)
            .optional();
}
```

Why does v3 still write `name`? Because v2 is running beside it during deploy 2 and reads `name`,
and because if v3 has a bug you roll back to v2, and v2 must find a name on every row v3 created.

### Step 4: V4, so v4 can stop writing name

v4 (`FullNameColumnStore`, already written) inserts only `full_name`. Run the demo now and it stops at
deploy 3 because V4 does not exist. Here is what happens if V4 exists but forgets one thing (for
example a V4 that does nothing):

```
Deploy 3 of 4: v3 -> v4
    v3  POST /customers        -> 201 id 1072
    v4  POST /customers        -> 500 ERROR: null value in column "name" of relation "customer" violates not-null constraint
```

`name` is still `NOT NULL`, from V1. Create `V4__make_name_nullable.sql`:

```sql
alter table customer alter column name drop not null;
```

v3 keeps writing `name`, which is still fine. Dropping NOT NULL does not scan or rewrite the table.

**The other tempting mistake:** "v4 does not use `name`, so drop it in V4". Try
`alter table customer drop column name;` as V4:

```
Deploy 3 of 4: v3 -> v4
  v4 starts. Flyway applies V4 drop name. v4 reads full_name, writes full_name.
    v3  POST /customers        -> 500 ERROR: column "name" of relation "customer" does not exist
    ...
    v3: 50 requests, 17 failed
    v4: 50 requests, 0 failed
```

The version that breaks is not the new one, it is the one still running. Every POST from v3 fails.

> **If you delete or rename a migration file, run `./mvnw -q clean` once.** Maven copies resources to
> `target/classes` and does not remove old copies. Flyway finds both and stops with "Found more than
> one migration with version 4".

### Step 5: V5, the contract

Create `V5__drop_name.sql`:

```sql
alter table customer drop column name;
```

It ships with v5, whose code is the same as v4. During deploy 4 only v4 and v5 run, and neither
touches `name`. Rolling back from v5 to v4 is fine too.

### After

```bash
./demo --scenario expand-contract
```

```
Deploy 2 of 4: v2 -> v3
  v3 starts. Flyway applies V3 backfill full name. v3 reads full_name, writes name and full_name.
    v2  GET  /customers/1039   -> 200 "v3 customer 1"
    v3  GET  /customers/1038   -> 200 "v2 customer 1"
...
RESULT: OK. 4 deploys, migrations V2 to V5: the old version had 0 errors and the new version 0 errors in every deploy window.
```

```bash
./check 2
```

6 of 6 pass.

### Inspect it

```bash
./inspect
```

```
FLYWAY HISTORY (flyway_schema_history)
  rank  version  description         type  success
  ----  -------  ------------------  ----  -------
  1     1        create customer     SQL   t
  2     2        add full name       SQL   t
  3     3        Backfill full name  JDBC  t
  4     4        make name nullable  SQL   t
  5     5        drop name           SQL   t

COLUMNS OF customer
  column_name  type                      nulls     has_default
  -----------  ------------------------  --------  -----------
  id           bigint                    NOT NULL  yes
  email        text                      NOT NULL
  created_at   timestamp with time zone  NOT NULL  yes
  full_name    text                      null
```

- Five separate versions, one per release. V3 is `JDBC`: a Java migration. Spring Boot hands every
  `JavaMigration` bean to Flyway (see `ReleaseConfig.backfillFullName`), and Flyway reads its
  version and description from the class name, `V3__Backfill_full_name`.
- `full_name` is still nullable. In real life one more release would add `NOT NULL`, safely:
  `ADD CONSTRAINT ... CHECK (full_name IS NOT NULL) NOT VALID` (a brief ACCESS EXCLUSIVE lock, no
  scan), then `VALIDATE CONSTRAINT` (scans, but only takes SHARE UPDATE EXCLUSIVE, so reads and
  writes go on), then `SET NOT NULL`, which Postgres 12 and later can prove from the valid
  constraint without scanning again. On Postgres 17 with `client_min_messages = debug1` you see it
  say so: `existing constraints on column "customer.full_name" are sufficient to prove that it does
  not contain nulls`.
- Every app write path counts. This project only inserts. A real v2 must also write both columns in
  every UPDATE, or a customer who renames themselves during deploy 1 ends up with two different names.

### How to say it in an interview

> "I would never rename in one step, because during a rolling deploy the old version is still
> running against the new schema. I would expand and contract: add the new column, nullable; ship a
> version that writes both and still reads the old one; backfill once no version writes only the old
> column; switch reads; stop writing the old column; and drop it a release later. Every migration
> must work with the version before it, which is also what makes a rollback safe."

---

## Task 3: Backfill Without Locking the Table

**The idea:** an `UPDATE` locks every row it changes until its transaction ends. One UPDATE over
the whole table is one transaction holding a lock on every row. Batches with a commit each hold a
few rows for a moment.

### Before

```bash
./demo --scenario backfill
```

```
  Backfill (pid 13769) ran UPDATE number 1: 10000 rows changed, not committed yet.
  App (pid 13770) runs: update customer set email = ... where id = 10000
    -> WAITING. pg_blocking_pids says it waits for pid [13769], the backfill.
  Rows with full_name filled, as other sessions see them right now: 0 of 10000

SESSIONS
  pid    who       state                waiting_on           blocked_by_pid  last_statement
  -----  --------  -------------------  -------------------  --------------  ------------------------------------------------------------
  13769  backfill  idle in transaction  Client: ClientRead                   update customer set full_name = name where full_name is null
  13770  app-v2    active               Lock: transactionid  13769           update customer set email = 'new.address@example.com' where

  Backfill finished: 10000 rows in 1 batch, 1 commit.

RESULT: BLOCKED. the app's UPDATE of customer 10000 waited for the backfill: one transaction held a lock on all 10000 rows until its single COMMIT.
```

The demo pauses the backfill before a COMMIT through the `Listener` in `Backfill`: no sleeps, the
demo and the checks wait for a state.

- The app's UPDATE of customer 10000 waits on `Lock: transactionid`. Row locks are not listed one
  by one in `pg_locks`. They are written on the row itself, and a session that finds a locked row
  waits for the **transaction** that locked it to end.
- Nobody else sees any progress (0 of 10000) until the very end.

With 40 million rows it runs for many minutes, every customer who edits their profile waits, and if
it fails at minute 39 everything is rolled back. It also keeps old row versions alive for vacuum.

### The fix

In `backfill/Backfill.java`, replace the `EVERY_ROW` constant and the `run` method. Leave the
`Listener` and `Result` types as they are:

```java
private static final String NEXT_BATCH = """
        update customer
           set full_name = name
         where id in (select id
                        from customer
                       where id > ?
                         and full_name is null
                       order by id
                       limit ?)
        returning id
        """;

public static Result run(Connection connection, int batchSize, Listener listener) throws SQLException, InterruptedException {
    boolean autoCommit = connection.getAutoCommit();
    connection.setAutoCommit(false);
    try (PreparedStatement update = connection.prepareStatement(NEXT_BATCH)) {
        long lastId = 0;
        int batches = 0;
        long total = 0;
        while (true) {
            update.setLong(1, lastId);
            update.setInt(2, batchSize);
            int rows = 0;
            try (ResultSet ids = update.executeQuery()) {
                while (ids.next()) {
                    lastId = Math.max(lastId, ids.getLong(1));
                    rows++;
                }
            }
            if (rows == 0) {
                connection.commit();
                return new Result(batches, total);
            }
            batches++;
            total += rows;
            listener.batchUpdated(batches, rows);
            connection.commit();
        }
    } catch (SQLException | InterruptedException | RuntimeException e) {
        connection.rollback();
        throw e;
    } finally {
        connection.setAutoCommit(autoCommit);
    }
}
```

Add `import java.sql.ResultSet;`. What each part is for:

- **Keyset batches.** `where id > ? order by id limit ?` uses the primary key index to find the next
  batch straight away. `OFFSET` would re-read every row it skips and get slower with every batch.
- **One COMMIT per batch.** Locks are released at every commit. A writer waits at most for one batch.
- **`full_name is null`.** Rows a newer version already filled are left alone, and a second run, after
  a crash, carries on where the first stopped.
- **`returning id`** gives the last id of the batch, so the next batch starts after it.

### After

```bash
./demo --scenario backfill
```

```
  Backfill (pid 13785) ran UPDATE number 3: 1000 rows changed, not committed yet.
  App (pid 13786) runs: update customer set email = ... where id = 10000
    -> done, 1 row updated. It did not wait.
  Rows with full_name filled, as other sessions see them right now: 2000 of 10000
...
  Backfill finished: 10000 rows in 10 batches, 10 commits.

RESULT: OK. the app's UPDATE finished while the backfill was running; 10 batches, each committed before the next, held at most 1000 row locks at a time.
```

Paused in batch 3, batches 1 and 2 are already visible to everyone: 2000 of 10000.

```bash
./check 3
```

4 of 4 pass.

### Inspect it

- **`./demo --scenario backfill --pause` and `./inspect`:** the backfill is `idle in transaction`,
  nobody waits. A write to a row **inside** the open batch still waits, for that one batch: batching
  bounds lock waits, it does not remove them.
- **Why V3 is not transactional.** `V3__Backfill_full_name.canExecuteInTransaction()` returns
  `false`. If Flyway wrapped the migration in one transaction, all the commits would be one
  transaction again. The price: a crash halfway leaves some rows done. That is why the backfill only
  touches rows that still need it.
- **In production** you would also throttle on replication lag, and many teams run a big backfill as
  a separate job rather than inside app startup.

### How to say it in an interview

> "I would backfill in batches keyed on the primary key, a few thousand rows per transaction, only
> rows that still need it, so it can be stopped and re-run. One big UPDATE locks every row until it
> commits and blocks every writer of those rows, and it is all or nothing. I would watch lock waits
> and replication lag while it runs, and throttle it if needed."

---

## Task 4: Lock Queues

**The idea:** every `ALTER TABLE` here needs the strongest table lock, ACCESS EXCLUSIVE, even the
instant ones. Lock requests queue in order. If the ALTER has to wait, everybody who comes after it
waits too.

### See the queue

```bash
./demo --scenario lock-queue
```

```
Part 1: without lock_timeout
  long-transaction  runs: begin; select count(*) from customer;  and stays open
  migration         runs: alter table customer add column note text         -> waiting
  app-v1            runs: select * from customer where id = 1               -> waiting, behind the migration

SESSIONS
  pid   who               state                waiting_on          blocked_by_pid  last_statement
  ----  ----------------  -------------------  ------------------  --------------  -----------------------------------------
  3165  long-transaction  idle in transaction  Client: ClientRead                  select count(*) from customer
  3166  migration         active               Lock: relation      3165            alter table customer add column note text
  3168  app-v1            active               Lock: relation      3166            select * from customer where id = 1

LOCKS
  pid   who               locked_object  mode                 status
  ----  ----------------  -------------  -------------------  -------
  3165  long-transaction  customer       AccessShareLock      held
  3166  migration         customer       AccessExclusiveLock  WAITING
  3168  app-v1            customer       AccessShareLock      WAITING
```

Read LOCKS from the top:

- **3165** is a transaction that read the table and stayed open: a report, a request stuck on a slow
  HTTP call, someone's `psql` session. It holds ACCESS SHARE, the weakest lock. It blocks nothing...
- **3166**, the migration, wants ACCESS EXCLUSIVE, which conflicts with everything, so it waits.
- **3168** is a plain `SELECT`. Its ACCESS SHARE does not conflict with 3165 at all, and still it
  waits. `blocked_by_pid` says **3166**: it waits for the migration, which is ahead of it in the queue.

Every query on `customer` from now on lines up behind them. The ALTER would take a millisecond, but
it is waiting, and while it waits it blocks everyone: the "instant migration took the site down for
seven minutes" story.

To hold this moment and look yourself: `./demo --scenario lock-queue --pause` and `./inspect` in a
second terminal. (`./inspect` reads `pg_attribute` and `pg_index` directly. `information_schema.columns`
and `pg_get_indexdef()` would themselves wait in this queue. Even the monitoring queues.)

### Which ADD COLUMN forms are cheap

`LockQueueIT` pins it down for Postgres 17. A rewrite writes the table to a new file, so the checks
compare `pg_class.relfilenode` before and after, with no timing:

| Change | Rewrites the table? |
|---|---|
| `add column note text` | No |
| `add column loyalty_points int not null default 0` | No, since Postgres 11 |
| `add column joined_at timestamptz not null default now()` | No (`now()` is evaluated once) |
| `add column seen_at timestamptz not null default clock_timestamp()` | **Yes** (volatile) |
| `add column public_id uuid not null default gen_random_uuid()` | **Yes** (volatile) |
| `alter column code type bigint` (from `int`) | **Yes** |
| `alter column nickname type varchar(100)` (from `varchar(50)`), or `text` | No |

A rewrite holds ACCESS EXCLUSIVE for the whole rewrite: an outage by itself on a big table. And all
of them, rewrite or not, need ACCESS EXCLUSIVE first, so all of them can start a queue.

### Step 1: give up instead of queueing

Edit `src/main/resources/db/lock_queue/V2__add_loyalty_points.sql`:

```sql
set local lock_timeout = '2s';

alter table customer add column loyalty_points int not null default 0;
```

If the ALTER cannot get its lock within 2 seconds, Postgres cancels it with SQLSTATE 55P03, the
queue behind it moves on, and the migration fails.

Why `SET LOCAL`? Flyway runs this migration in a transaction, and `SET LOCAL` ends with it. Spring
Boot's Flyway borrows a connection from the app's own pool. A plain `SET` stays on that connection
when it goes back to the pool: with a one-connection Hikari pool, `show lock_timeout` afterwards says
`2s` after `SET` and `0` after `SET LOCAL`.

```bash
./demo --scenario lock-queue
```

```
Part 2: v2 starts and runs your V2 migration, with the same old transaction open
  app-v2            starts and runs V2: alter table customer add column ...  -> waiting
  app-v1            runs: select * from customer where id = 1               -> waiting, behind the migration
  SELECT behind the migration: finished
  v2 did not start: ERROR: canceling statement due to lock timeout

RESULT: FAILED. the migration gave up on its lock_timeout and nothing tried again: v2 did not start: ERROR: canceling statement due to lock timeout
```

The queue is released after 2 seconds instead of never. But the deploy failed. On Postgres a failed
SQL migration is rolled back completely, DDL included, and Flyway records nothing in its history, so
it is safe to simply try again.

### Step 2: try again

Spring Boot calls a `FlywayMigrationStrategy` bean instead of `flyway.migrate()` when the app
starts. `ReleaseConfig` already registers `LockTimeoutRetry` as that bean, with 5 attempts. Replace
its `migrate` method:

```java
@Override
public void migrate(Flyway flyway) {
    for (int attempt = 1; ; attempt++) {
        try {
            flyway.migrate();
            return;
        } catch (FlywayException e) {
            if (!isLockTimeout(e) || attempt == maxAttempts) {
                throw e;
            }
            try {
                listener.beforeRetry(attempt, e);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw e;
            }
        }
    }
}
```

Only a lock timeout is retried: any other failure is a real bug. In production the listener waits a
little longer each time (`waitBeforeRetrying`). The check and the demo pass their own listener, which
ends the old transaction after the first failure, so the result is the same on every run.

```bash
./demo --scenario lock-queue
```

```
  app-v2            starts and runs V2: alter table customer add column ...  -> waiting
  app-v1            runs: select * from customer where id = 1               -> waiting, behind the migration
  attempt 1 gave up: ERROR: canceling statement due to lock timeout
  SELECT behind the migration: finished
  v2 started

RESULT: OK. attempt 1 gave up on lock_timeout (55P03) and let the queued SELECT through; attempt 2 applied V2.
```

```bash
./check 4
```

6 of 6 pass.

### Inspect it

- `lock_timeout` is a trade-off: queued requests wait at most that long per attempt, instead of as
  long as the oldest open transaction. Before a deploy, look for old transactions (`pg_stat_activity`
  by `xact_start`), and set `idle_in_transaction_session_timeout`.
- Retrying is not a fix for a rewrite. A volatile default or a type change still holds ACCESS
  EXCLUSIVE for the whole rewrite once it gets the lock. For those, use expand and contract with a new
  column, like Task 2.

### How to say it in an interview

> "Even a metadata-only ALTER needs an ACCESS EXCLUSIVE lock. If a long transaction has the table
> open, the ALTER waits, and every query behind it waits too, so an instant migration can take the
> site down. I set a short lock_timeout in the migration with SET LOCAL, so it gives up and lets the
> queue go, and I retry the migration. And I know which changes rewrite the table: a volatile default
> or a type change like int to bigint."

---

## Task 5: Build Indexes Concurrently

### Before

```bash
./demo --scenario index
```

```
  long-transaction  runs: begin; insert into customer ...;  and stays open
  app-v2            starts and runs V2 (your index migration)        -> waiting for the old transaction
  app-v1            runs: insert into customer ...                   -> WAITING, blocked by pid [10266]

LOCKS
  pid    who               locked_object          mode              status
  -----  ----------------  ---------------------  ----------------  -------
  10264  app-v2            flyway_schema_history  AccessShareLock   held
  10266  app-v2            customer               ShareLock         WAITING
  10268  app-v1            customer               RowExclusiveLock  WAITING

RESULT: BLOCKED. the app's INSERT waited behind CREATE INDEX: its SHARE lock lets nobody write until the index is built.
```

A plain `CREATE INDEX` takes a SHARE lock: reads go on, but no INSERT, UPDATE or DELETE until the
index is built. Here it is also stuck behind an open write, so it queues the app's INSERT behind
itself, exactly like Task 4. On a large table the build itself takes minutes, and writes stop for
all of them. (Notice session 10264, also `app-v2`. You will meet it again.)

### Step 1: CONCURRENTLY

Edit `src/main/resources/db/index/V2__index_customer_email.sql`:

```sql
create index concurrently customer_email_idx on customer (email);
```

`CONCURRENTLY` takes SHARE UPDATE EXCLUSIVE, which does not conflict with writes. The price: it
scans the table twice, waits for every older transaction to finish, and it **cannot run inside a
transaction block** (`IndexIT` checks the error, SQLSTATE 25001). Flyway 11 notices that by itself
and runs the script outside a transaction, with no extra config. (The demo turns Flyway's log off;
with it on you would see `Migrating schema "public" to version "2 - index customer email"
[non-transactional]`.) Keep the statement alone in its migration. Mixed with an ordinary statement, Flyway refuses:
`Detected both transactional and non-transactional statements within the same migration (even though
mixed is false)`.

```bash
./demo --scenario index
```

```
  app-v1            runs: insert into customer ...                   -> done. It did not wait.
...
  long-transaction commits.
  10 seconds later the index build is still waiting, now for pid [11364]:
  pid    who     state                waiting_on          blocked_by_pid  last_statement
  -----  ------  -------------------  ------------------  --------------  ------------------------------------------------------------
  11364  app-v2  idle in transaction  Client: ClientRead                  SELECT COUNT(*) FROM pg_namespace WHERE nspname=$1
  11367  app-v2  active               Lock: virtualxid    11364           create index concurrently customer_email_idx on customer (em
  Nobody else is left. It would wait for ever. Ending app-v2's sessions.

RESULT: STUCK. CREATE INDEX CONCURRENTLY let writers through, then waited for an open transaction that only Flyway itself had (pid [11364]).
```

The INSERT went through. Then the old transaction committed, and the build kept waiting, for
**11364**, which is v2 itself: Flyway's second connection, `idle in transaction`. By default Flyway
on PostgreSQL takes its migration lock with a transaction-level advisory lock and keeps that
transaction open while it migrates. A concurrent build waits for every transaction older than it,
including that one, which only ends when the migration ends. It waits for ever, even with nobody
else connected to the database. (`./check 5` now fails the other way: the INSERT passes, the
migration never finishes.)

### Step 2: the Flyway property

Add to `src/main/resources/application.properties`:

```properties
# Task 5: Flyway takes its lock in a session, not in an open transaction.
spring.flyway.postgresql.transactional-lock=false
```

Flyway then uses a session-level advisory lock, and no transaction stays open beside the build.

```bash
./demo --scenario index
```

```
  long-transaction  runs: begin; insert into customer ...;  and stays open
  app-v2            starts and runs V2 (your index migration)        -> waiting for the old transaction
  app-v1            runs: insert into customer ...                   -> done. It did not wait.

LOCKS
  pid   who               locked_object  mode                      status
  ----  ----------------  -------------  ------------------------  -------
  3236  long-transaction  customer       RowExclusiveLock          held
  3241  app-v2            customer       ShareUpdateExclusiveLock  held
  3241  app-v2            virtualxid     ShareLock                 WAITING

  long-transaction commits.
  v2 started

RESULT: OK. the app's INSERT did not wait, and v2 started once the index was built.
```

The build holds SHARE UPDATE EXCLUSIVE and waits on the old transaction's **virtualxid**, not on the
table. The app writes freely the whole time.

```bash
./check 5
./check
```

`./check` should now print 25 passes and no failures.

### When a concurrent build fails

```bash
./demo --scenario invalid-index
```

```
  create unique index concurrently customer_email_key on customer (email);
    -> ERROR 23505: could not create unique index "customer_email_key"
  create unique index concurrently if not exists customer_email_key on customer (email);
    -> ok (NOTICE: relation "customer_email_key" already exists, skipping)
  create unique index concurrently customer_email_key on customer (email);   (a re-run of the same migration)
    -> ERROR 42P07: relation "customer_email_key" already exists

INDEXES ON customer
  index               valid  ready  unique  columns
  ------------------  -----  -----  ------  -------
  customer_email_key  f      f      t       email
  customer_pkey       t      t      t       id

  explain select * from customer where email = 'customer5@example.com';  (with enable_seqscan off)
  QUERY PLAN
  -------------------------------------------------
  Seq Scan on customer
    Filter: (email = 'customer5@example.com'::text)
```

A failed concurrent build cannot roll back (there is no transaction), so it leaves the index
behind, marked `valid = f`:

- The planner ignores it: a sequential scan even with sequential scans switched off.
- If it got far enough (`ready = t`, like the stuck build above left behind), every write still
  updates it. Cost with no benefit.
- Flyway does **not** record the failed non-transactional migration, so on the next start it runs
  the script again, which fails with "already exists".
- `IF NOT EXISTS` looks like the fix and is the trap: it skips the invalid index and reports success.
  With Flyway, that records the migration as applied while the index is unusable.

Fix it: remove the duplicate, then `DROP INDEX CONCURRENTLY customer_email_key` and build it again
(`IndexIT` does exactly that), or `REINDEX INDEX CONCURRENTLY customer_email_key`. Find them all with
`select indexrelid::regclass from pg_index where not indisvalid`.

### How to say it in an interview

> "A plain CREATE INDEX blocks writes for the whole build, so on a busy table I use CREATE INDEX
> CONCURRENTLY. It cannot run in a transaction, so it goes alone in its own migration; Flyway runs it
> non-transactionally, and with Flyway on Postgres I set postgresql.transactional-lock to false,
> otherwise the build waits for Flyway's own open transaction. If it fails it leaves an invalid index,
> which I drop and rebuild, and I never paper over it with IF NOT EXISTS."

---

## Task 6: Compare, and Prepare the Answer

### Rename against expand and contract

| | One-step rename | Expand and contract |
|---|---|---|
| Releases, failed requests | 1 release, v1 failed 50 of 50 | 4 releases, 0 in every window |
| Roll back one release | Broken | Works at every step |

### Checklist for a schema change

| Change | One release? | Watch out for |
|---|---|---|
| Add a nullable column, or with a constant default | Yes | ACCESS EXCLUSIVE: `SET LOCAL lock_timeout` and retry |
| Add a column with a volatile default | No | Rewrites the table: add it nullable, backfill, then set the default |
| Add NOT NULL | No | Write the column everywhere first; `CHECK ... NOT VALID`, `VALIDATE`, `SET NOT NULL` |
| Rename a column or table | No | Expand and contract |
| Drop a column | Only once no running or rollback version uses it | Stop reading and writing it one release earlier |
| Change a type (`int` to `bigint`) | No | Rewrites the table: new column, dual write, backfill, switch |
| Add an index | Yes | `CONCURRENTLY`, alone in its migration, Flyway transactional lock off, check for invalid indexes |
| Backfill | Yes, once every writer fills the new column | Batches, keyset, idempotent, throttled |

And for every migration: **which versions can be running when it commits, and does each of them
still work?** Include the version you would roll back to.

### Feature flags

A flag separates shipping code from switching behaviour. v3 could ship "read `full_name`" behind a
flag that is off, then turn it on for 1% of traffic, then everyone, and turn it off again without a
deploy if something looks wrong. It does not change the schema rules: the flag must never point the
code at a column that does not exist yet or is not backfilled yet, and the old path must keep working
until the flag is gone.

### Rollback

Rolling back from v4 to v3 works because v3 ran against exactly this schema a moment ago, in
deploy 3's window. Rolling back from v5 to v3 does not: v3 writes `name`, which V5 dropped. That is
why the contract is a separate, later release, done only when you are sure you will not go back that
far. Flyway's "undo" migrations do not help here: they change the schema back, they do not make the
old code compatible with the data the new code wrote. The safe plan is to roll the code back, not the
schema.

### How to say it in an interview

> "During a rolling deploy two versions of the app share one schema, and after a rollback the old
> version runs against the new schema. So every migration has to be compatible with the version
> before and after it. For a rename that means expand and contract: add the column, write both,
> backfill in batches, switch reads, stop writing the old column, and drop it a release later. I also
> watch the locks: every ALTER needs ACCESS EXCLUSIVE, so the migration gets a short lock_timeout and a
> retry, and indexes are built CONCURRENTLY. Feature flags let me switch reads gradually, but the
> schema rules stay the same."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
