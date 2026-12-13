# Interview Tasks — Zero-Downtime Migrations

> **In `start/`, `./check` FAILS on purpose: 14 of 25 checks pass.** Tasks 2 to 5 turn the other 11
> green. Task 1 documents the bug and Task 6 is a comparison: you run things, look, and answer
> questions.

Do the tasks in order. Every fix ends with an **Inspect it** part: a green check tells you the fix
works, the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not touch `db/rename/`: it
stays broken so you can compare against it. Nothing in `deploy/` or `demo/` needs changing.

**How a deploy works here:** read "How the project models a rolling deploy" in the
[README](README.md) first. Release vN runs the migrations up to VN when it starts. During the deploy
window the old and the new version serve side by side and read each other's rows.

---

## Task 1: See the Rename Break v1 (10 min)

**Story:** *Product wants `customer.name` called `full_name`. A colleague wrote
`ALTER TABLE customer RENAME COLUMN name TO full_name`, tested it locally, and it took a millisecond.
It shipped with v2. Customer support says that for a few minutes during the deploy, half of all
requests failed. Reproduce it before anyone writes another migration.*

**Steps:**
1. `docker compose up -d`, then `./demo`. Which version failed, how many of its requests, and with
   what error? Did v2 fail any?
2. Read `db/rename/V2__rename_name_to_full_name.sql`, and the two stores the versions use
   (`NameColumnStore`, `FullNameColumnStore`). When exactly did v1 start failing: when v2 was
   deployed, or when v2's migration committed?
3. `./inspect`. What is in the Flyway history, and what columns does `customer` have now?
4. Think about the other order: run the migration after every instance runs v2. What fails then?

**Acceptance Criteria** (`./check 1`, already passing: these checks document the bug)
- [ ] You can explain why the migration is correct and the deploy still failed
- [ ] You can say which version failed, and why the new version was fine
- [ ] You can explain why "migrate first, then deploy" and "deploy first, then migrate" both fail
- [ ] `RenameIT` passes: v1 fails every request in the window, v2 none

**Hints:**
- During a rolling deploy, for a while, **two versions of your code share one schema**
- A rollback is the same situation the other way round: old code, new schema

---

## Task 2: Expand and Contract (40 min)

**Story:** *Do the same rename again, with no failed request. You may use as many releases as you
need. Releases v1 to v5 already exist in `release/Plan.java`, with the code each one should run:*

| Release | Code (`CustomerCode`) |
|---|---|
| v1 | reads `name`, writes `name` (already written) |
| v2 | writes `name` and `full_name`, reads `name` |
| v3 | writes `name` and `full_name`, reads `full_name` |
| v4 | reads and writes only `full_name` (already written) |
| v5 | same code as v4 |

*Write the code of v2 and v3 (`WriteBothReadNameStore`, `WriteBothReadFullNameStore`) and the
migrations V2, V4 and V5 in `src/main/resources/db/expand_contract/`. V3, the backfill, is written
for you in Java (`backfill/V3__Backfill_full_name.java`).*

**Acceptance Criteria** (`./check 2`)
- [ ] Deploy 1, V2 adds full_name: v1 and v2 serve side by side with 0 errors and read each other's
      customers — `ExpandContractIT.deploy1`
- [ ] Deploy 2, V3 backfills full_name: v2 and v3, 0 errors, and v3 reads the names of customers v1
      created — `ExpandContractIT.deploy2`
- [ ] Deploy 3, V4 makes name nullable: v3 and v4, 0 errors while v4 stops writing name —
      `ExpandContractIT.deploy3`
- [ ] Deploy 4, V5 drops name: v4 and v5, 0 errors — `ExpandContractIT.deploy4`
- [ ] Flyway history: V1 to V5 applied in order, five separate successful migrations
- [ ] After the last deploy: `customer` has `full_name`, no `name`, and every customer has a full name
- [ ] `./demo --scenario expand-contract` prints `RESULT: OK`

**Hints:**
- For each migration ask: "which versions can be running when this commits?" It has to work for
  all of them, including the one you might roll back to
- A new column must not break v1. What must it not have?
- v4 inserts without `name`. What in V1 stops that?
- If you delete or rename a migration file, run `./mvnw -q clean` once: a copy stays in
  `target/classes` and Flyway still finds it

**Inspect it:**
1. `./demo --scenario expand-contract`, then `./inspect`. Read the history: what `type` is V3, and
   why is it not SQL?
2. Make v2 read `full_name` instead of `name` and run the demo. Do you get 500s? What do you get?
   Put it back.
3. Write V4 as `alter table customer drop column name` instead. Which version fails, and on which
   requests? Put it back (and `./mvnw -q clean`).
4. Fill in this table: for each step, which release ships it, and why not one release earlier?
   *add column, write both, backfill, switch reads, stop writing old, drop old.*

---

## Task 3: Backfill Without Locking the Table (20 min)

**Story:** *In production the table has 40 million customers. V3 copies `name` into `full_name`
with one `UPDATE`. Before it ships, prove what that does to the app while it runs, and fix
`backfill/Backfill.java`.*

**Steps:**
1. `./demo --scenario backfill`. The backfill pauses before its COMMIT. Did the app's UPDATE of a
   customer wait? For whom? How many rows did other sessions see filled while it was paused?

**Acceptance Criteria** (`./check 3`)
- [ ] Batches of 100: while batch 3 is still open, other sessions already see batches 1 and 2
      committed (200 rows) — `BackfillIT.commitsAfterEveryBatch`
- [ ] While the backfill is paused in batch 1, the app can still update a customer the backfill has
      not reached yet — `BackfillIT.writersAreNotBlocked`
- [ ] Every customer ends up with a full_name, and a value a newer version already wrote is kept
      (already passing: keep it that way)
- [ ] Running the backfill a second time changes nothing (already passing: keep it that way)
- [ ] `./demo --scenario backfill` prints `RESULT: OK`

**Hints:**
- Call the listener after each batch's UPDATE and before its COMMIT: that is where the checks pause it
- Keyset, not OFFSET: "the next N ids after the last one I did"
- `UPDATE ... RETURNING id` tells you the last id of the batch

**Inspect it:**
1. `./demo --scenario backfill --pause` and `./inspect` in a second terminal. What state is the
   backfill session in while paused? Is anybody waiting?
2. A write to a customer **inside** the batch being processed: does it wait? For how long at most?
3. Why does V3 return `false` from `canExecuteInTransaction()`? What happens to rows already done if
   the backfill crashes halfway, and what happens when it runs again?

---

## Task 4: Lock Queues (25 min)

**Story:** *v2 of another team adds `loyalty_points int not null default 0`. "It is metadata-only
since Postgres 11, it is instant." The deploy started at 14:02 and the site was down until 14:09.
Nobody can explain it. Reproduce it, then make the migration safe.*

**Steps:**
1. `./demo --scenario lock-queue`. In Part 1, what lock does the ALTER want, and who is it waiting
   for? Who is the SELECT waiting for: the old transaction, or the ALTER?
2. `./demo --scenario lock-queue --pause` and `./inspect` in a second terminal. Find the three
   sessions in LOCKS. Which lock is held, which two are waited for?
3. Part 2 runs your migration. What happens to the SELECT, and to v2?

**Acceptance Criteria** (`./check 4`)
- [ ] Your V2 migration gives up with lock_not_available (55P03) while an old transaction has the
      table open, instead of waiting — `LockTimeoutRetryIT.givesUpOnLockTimeout`
- [ ] `LockTimeoutRetry` tries again: attempt 1 times out, the old transaction ends, attempt 2
      applies V2 and v2 starts — `LockTimeoutRetryIT.retriesAndSucceeds`
- [ ] The four `LockQueueIT` checks stay green: the queue itself, and which `ALTER TABLE` forms
      rewrite the table in Postgres 17
- [ ] `./demo --scenario lock-queue` prints `RESULT: OK`

**Hints:**
- Put the setting in the migration itself. `SET` and `SET LOCAL` differ in how long they last.
  Spring Boot's Flyway uses the application's own connection pool
- On Postgres a failed SQL migration is rolled back completely and Flyway records nothing
- `LockTimeoutRetry.isLockTimeout` is already written

**Inspect it:**
1. Read the three fact checks in `LockQueueIT`. Which `ADD COLUMN` forms rewrite the table, and how
   does the test know without timing anything?
2. Which forms still need an ACCESS EXCLUSIVE lock, even when they do not rewrite?
3. What would a 2 second `lock_timeout` cost the queued requests in the worst case? And without it?

---

## Task 5: Build Indexes Concurrently (25 min)

**Story:** *v2 adds an index on `customer.email` for a new lookup. Make sure adding it does not stop
customers from signing up.*

**Steps:**
1. `./demo --scenario index`. Did the app's INSERT wait? Which lock does `CREATE INDEX` want?
2. `./demo --scenario invalid-index`. What did the failed build leave behind? What did
   `IF NOT EXISTS` do? What would a re-run of the migration do?

**Acceptance Criteria** (`./check 5`)
- [ ] Your V2 index migration lets the app's INSERT through while the index is being built —
      `IndexMigrationIT.writersAreNotBlocked`
- [ ] Once the old transaction commits, the migration finishes, v2 starts, and the index is valid —
      `IndexMigrationIT.migrationFinishesWithAValidIndex` (passes now: keep it green)
- [ ] The three `IndexIT` fact checks stay green
- [ ] `./demo --scenario index` prints `RESULT: OK`

**Hints:**
- `CONCURRENTLY` cannot run inside a transaction. Find out what Flyway 11 does about that before you
  add any config: look at the demo output
- If the demo says `STUCK`, read the SESSIONS table: who is the build waiting for, and what is that
  session's `who`?
- Look for a `spring.flyway.postgresql.*` property

**Inspect it:**
1. In the SESSIONS and LOCKS output of the fixed run, what lock does the build hold, and what is it
   waiting for while the old transaction is open?
2. An invalid index with `ready = t`: what does it cost you, even though no query uses it?
3. How would you find invalid indexes across a whole database? (Look at the `./inspect` query.)

---

## Task 6: Compare, and Prepare the Answer (15 min)

**Story:** *Your tech lead asks for a one-page checklist for schema changes, and the interviewer
asks the question in the title.*

**Steps:**
1. `./demo` and `./demo --scenario expand-contract` again. Compare the number of releases, and the
   number of failed requests.
2. Write the checklist: for each kind of change (add column, rename, drop, change type, add NOT
   NULL, add index), say whether it is safe in one release and what to watch.
3. Explain how a feature flag changes "switch reads" in Task 2.
4. v4 is live and has a bug. You roll back to v3. Why does that work? Would rolling back from v5 to
   v3 work?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain expand and contract in under a minute, with the release each step belongs to
- [ ] You can explain why "it is metadata-only" does not mean "it is safe"
- [ ] You can say how to backfill a large table and how to add an index to a busy one
- [ ] You can explain why a rollback of the app must still work against the new schema

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- How do you rename a column without downtime? (Expand and contract. Add the new column, make the
  app write both, backfill, switch reads to the new column, stop writing the old one, and drop it in
  a later release. Each step is its own release, so the old and the new version can always run side
  by side, and you can always roll back one release.)
- Why did a one-line rename take the site down? (During a rolling deploy the old version still
  runs, and a rename is incompatible with it. The migration does not have to be slow to cause an
  outage. It only has to break the code that is still running.)
- Why not migrate after the deploy instead? (Then the new code runs against the old schema and
  fails. Any change has to be compatible with the version before and the version after it. That is
  the whole idea.)
- Why does v2 read the old column? (Rows the old version inserts during the deploy window have no
  value in the new column yet. Reading the new column before the backfill returns empty values with
  a 200, which is worse than a 500 because nobody notices.)
- When is the backfill safe to run? (When every running version writes both columns. Otherwise rows
  written after the backfill are missing again.)
- How do you backfill a table with 50 million rows? (In batches, keyset by primary key, one short
  transaction per batch, only rows that still need it, so it can be stopped and re-run. Throttle it
  if replicas fall behind. One UPDATE would hold a lock on every row until the end, block every
  writer of those rows, and create one huge transaction.)
- "Adding a column with a default is instant since Postgres 11." Is it safe then? (Only a constant
  or stable default like `now()` is catalogue-only. A volatile one, like `clock_timestamp()` or
  `gen_random_uuid()`, rewrites the table. And even the instant one needs an ACCESS EXCLUSIVE lock.
  If any transaction has the table open, the ALTER waits, and every query on the table queues behind
  the ALTER, even plain SELECTs.)
- How do you protect against that queue? (`SET LOCAL lock_timeout` in the migration, a few seconds
  at most, so it gives up instead of blocking everyone, and a retry. Also look for long-running
  transactions before a deploy, and keep `idle_in_transaction_session_timeout` set.)
- Which type changes rewrite the table? (`int` to `bigint` does. Widening `varchar(50)` to
  `varchar(100)` or to `text` does not. A rewrite holds ACCESS EXCLUSIVE for its whole duration. For
  a big table, use expand and contract with a new column instead.)
- How do you add NOT NULL to an existing column safely? (`ADD CONSTRAINT ... CHECK (col IS NOT NULL)
  NOT VALID`, then `VALIDATE CONSTRAINT`, which does not block writes. Since Postgres 12, `SET NOT
  NULL` then uses the valid constraint and skips the full scan.)
- How do you add an index to a busy table? (`CREATE INDEX CONCURRENTLY`. A plain `CREATE INDEX`
  takes a SHARE lock, which blocks every INSERT, UPDATE and DELETE until it finishes. The concurrent
  build takes a weaker lock, but it cannot run in a transaction, it is slower, and it waits for every
  older transaction.)
- What happens when a concurrent index build fails? (It leaves an INVALID index behind: the planner
  ignores it, writes may still maintain it, a re-run fails with "already exists", and `IF NOT
  EXISTS` silently skips it. Drop it with `DROP INDEX CONCURRENTLY` and build it again, or `REINDEX
  INDEX CONCURRENTLY`.)
- Can you always roll back the app? (Only if the previous version still works with the current
  schema. Expand and contract guarantees it for one release back. Destructive steps, like dropping a
  column, come last and only after no version that could be rolled back to uses it.)
- Where do feature flags fit? (They separate deploying code from switching behaviour. You can ship
  v3 with "read full_name" behind a flag, turn it on gradually and turn it off without a deploy. The
  schema rules stay the same: the flag must never point code at a column that is not there or not
  filled.)

## Tips for Interviewers

- The weak answer is "we run migrations in a maintenance window" or "Flyway handles it". Ask what
  happens to the requests the old version serves while the migration runs.
- Ask the candidate to put the six steps into releases. The common mistake is the backfill in the
  same release as "add column": rows the old version writes after the backfill are missing.
- Ask "it is metadata-only, so why did it take the site down?" A senior candidate talks about the
  lock queue and `lock_timeout` without being led there.
- Ask how they would know the backfill is hurting production: replication lag, lock waits, row lock
  waits in `pg_stat_activity`. Not "it was slow".
- For Flyway users: ask how they run `CREATE INDEX CONCURRENTLY`. Very few know that Flyway 11 with
  PostgreSQL waits for ever on it unless `postgresql.transactional.lock` is false.
- A candidate who says "we just roll back" should be asked what the old code does with the new
  schema.
