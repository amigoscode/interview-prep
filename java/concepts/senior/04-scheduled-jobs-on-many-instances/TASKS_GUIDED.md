# Guided Tasks — Scheduled Jobs on Many Instances

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to run,
the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Pids, and which instance wins a race, will differ on your machine. The counts and the `RESULT` line
should match.

**Before you start**

```bash
cd start
docker compose up -d
```

Read "How the project models three instances" in the [README](README.md). In one sentence: every
instance is a real Spring Boot app, the three share a frozen clock, and the demo calls the
`@Scheduled` method itself, at the moment the cron would, holding runs at exact points so that "two
instances run at the same moment" happens every time.

---

## Task 1: See Every Instance Run the Job

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: no-lock. The reminder job as it was written for one instance, now on 3 instances.
Each instance runs the job on its own schedule. Write: check-then-act.
3 instances, 50 customers, each with one unpaid invoice that fell due on Sun 5 Jul.
Cron: 0 0 9-17 * * *, every hour from 09:00 to 17:00, London time.

It is Mon 6 Jul 09:00:00 in London. The cron fires on every instance at the same moment.

  instance-1  got in, loaded 50 invoices to remind
  instance-2  got in, loaded 50 invoices to remind
  instance-3  got in, loaded 50 invoices to remind
  instance-3  finished, sent 50 of 50
  instance-2  finished, sent 50 of 50
  instance-1  finished, sent 50 of 50

Overdue invoices:                   50
Reminders sent:                     150
  by instance-1:                     50
  by instance-2:                     50
  by instance-3:                     50
Customers reminded more than once:  50 of 50

RESULT: DUPLICATED. 3 instances, 50 overdue invoices, 150 reminders (3 instances ran the job at the same time)
```

### What just happened

`NoLockReminderJob` is a normal Spring job: `@Scheduled(cron = "${app.reminders.cron}")` on a method
that calls `reminders.sendAll()`. Spring finds the `@Scheduled` method when the application context
starts, and registers it with that context's scheduler. Three instances means three contexts, three
schedulers, three registrations. Nothing in Spring knows the other two exist. That is not a Spring
bug: an in-process scheduler is exactly that, in-process. The clocks are synchronised by NTP, so all
three crons fire within the same second, and the three runs overlap.

### "But the job marks every invoice as reminded"

It does. `InvoiceStore.dueForReminder` only loads invoices where `reminder_sent_at is null`, and
`ReminderSender.sendNaive` sets it after sending. Look at the order:

| Time | instance-1 | instance-2 | instance-3 |
|---|---|---|---|
| 1 | loads 50 invoices, all `reminder_sent_at = null` | | |
| 2 | | loads the same 50, still all null | |
| 3 | | | loads the same 50, still all null |
| 4 | sends 50, sets `reminder_sent_at` | sends 50, sets it again | sends 50, sets it again |

Every run decided what to send at its own step 1-3, before anybody wrote anything. The marker is
checked once, at load time, and never again. It is the same check-then-act race as the lost update in
[Locking](../../junior-mid/08-locking/), between three processes instead of two threads.

### Make the runs not overlap

```bash
./demo --one-by-one
```

```
  instance-1  got in, loaded 50 invoices to remind
  instance-1  finished, sent 50 of 50
  instance-2  got in, loaded 0 invoices to remind
  instance-2  finished, sent 0 of 0
  instance-3  got in, loaded 0 invoices to remind
  instance-3  finished, sent 0 of 0

RESULT: OK. 3 instances, 50 overdue invoices, 50 reminders, sent by instance-1 (instance-2 and instance-3 sent none)
```

Same code, correct result, because each run finished before the next started. That is why the bug
never showed up in testing with one instance, and why it shows up at once in production: there, the
crons fire together and a real run (thousands of emails through a mail API) takes minutes.

Run `./demo` again (without `--one-by-one`), then `./inspect`: every customer has `reminders = 3`,
`sent_by = instance-1,instance-2,instance-3` and the flag `DUPLICATE`.

### Check

```bash
./check 1
```

```
Task 1: See every instance run the job
  [PASS] No lock: three instances whose runs overlap all run the job, and every customer gets three reminders (this documents the bug)
  [PASS] No lock: one instance on its own sends exactly one reminder per overdue invoice (the job itself is fine)
  [PASS] No lock: when the runs do not overlap, the second and third instance find nothing left to send (the bug needs overlap)
  3 of 3 pass
```

These pass on purpose. `NoLockReminderJob` and `sendNaive` stay broken for ever, so you can always
compare.

---

## Task 2: One Runner, Elected With ShedLock

**The idea:** keep the lock outside the instances, in the database they all share. On every tick,
each instance tries to take it. One succeeds and runs the job; the others skip this tick.

### Before

```bash
./demo --scenario shedlock
./check 2
```

All three instances get in, `RESULT: DUPLICATED ... 150 reminders`, and 0 of 4 checks pass.
`ShedLockReminderJob` is the same job as `NoLockReminderJob` so far.

ShedLock's 7.x line is built against Spring Framework 7 and Boot 4 (7.5.0's own build uses Spring
7.0.2 and Boot 4.0.1); 6.x is for Spring 6 and Boot 3. The pom already has `shedlock-spring` and
`shedlock-provider-jdbc-template` at 7.5.0.

### Step 1: the table

At the end of `src/main/resources/schema.sql`, replace the Task 2 comment with:

```sql
create table shedlock (
    name       varchar(64)  primary key,
    lock_until timestamptz  not null,
    locked_at  timestamptz  not null,
    locked_by  varchar(255) not null
);
```

One row per lock name. These are the column names ShedLock's JDBC provider uses by default.

### Step 2: turn ShedLock on, and tell it where the table is

In `job/SchedulingConfig.java`, add `@EnableSchedulerLock` next to `@EnableScheduling`:

```java
@Configuration
@EnableScheduling
@EnableSchedulerLock(defaultLockAtMostFor = "50m")
public class SchedulingConfig {
```

and replace the Task 2 comment with a `LockProvider` bean:

```java
@Bean
LockProvider lockProvider(DataSource dataSource, @Value("${app.instance}") String instance) {
    return new JdbcTemplateLockProvider(JdbcTemplateLockProvider.Configuration.builder()
            .withJdbcTemplate(new JdbcTemplate(dataSource))
            .withLockedByValue(instance)
            .forceUtcTimeZone()
            .build());
}
```

Imports: `javax.sql.DataSource`, `org.springframework.jdbc.core.JdbcTemplate`, and from
`net.javacrumbs.shedlock`: `core.LockProvider`, `provider.jdbctemplate.JdbcTemplateLockProvider`,
`spring.annotation.EnableSchedulerLock`.

- **`withLockedByValue(instance)`** is what goes in `locked_by`. The default is the host name, and all
  three instances here run on one machine, so without it every row says the same thing (your
  laptop's name). In Kubernetes the host name is the pod name, so the default is fine there. ShedLock
  uses `locked_by` so that an instance only unlocks or extends its own lock.
- **`forceUtcTimeZone()`** writes the timestamps in UTC whatever the JVM's zone is.
- `SchedulingConfig` already calls `ClockProvider.setClock(clock)`. ShedLock asks its own static
  `ClockProvider` what time it is, not Spring, and the demo and tests need to move that clock too. In
  production you would leave the clock alone and add `.usingDbTime()`, so every instance compares
  `lock_until` with the database's clock instead of its own.

### Step 3: lock the job

In `ShedLockReminderJob`:

```java
@Override
@Scheduled(cron = "${app.reminders.cron}")
@SchedulerLock(name = "invoice-reminders", lockAtMostFor = "50m", lockAtLeastFor = "5m")
public void run() {
    reminders.sendAll();
}
```

Import `net.javacrumbs.shedlock.spring.annotation.SchedulerLock`.

`@EnableSchedulerLock` defaults to `interceptMode = PROXY_METHOD`: ShedLock wraps the bean in a proxy
and takes the lock around every call to a `@SchedulerLock` method, whoever calls it. That is why the
demo calling `run()` gets exactly what the scheduler would get.

### After

```bash
./demo --scenario shedlock
```

```
  instance-1  got in, loaded 50 invoices to remind
  instance-1  finished, sent 50 of 50
  instance-2  did not get in: the lock is held
  instance-3  did not get in: the lock is held

The shedlock table after the run:
  name               locked_by   locked_at  lock_until  (London time)
  invoice-reminders  instance-1  09:00:00   09:05:00    held: lock_until is in the future

It is Mon 6 Jul 09:00:02 in London. instance-2's clock is 2 seconds behind, so its tick fires now,
after the run has finished.
  instance-2  did not get in: lock_until is still in the future (lockAtLeastFor)

RESULT: OK. 3 instances, 50 overdue invoices, 50 reminders, sent by instance-1 (instance-2 and instance-3 sent none)
```

`./check 2`: 4 of 4.

### How ShedLock takes the lock

There is no lock in the database-engine sense. The lock is the `lock_until` column, and taking it is
one statement that only one instance can win. On Postgres, ShedLock 7.5 runs:

```sql
INSERT INTO shedlock(name, lock_until, locked_at, locked_by)
VALUES(:name, :lockUntil, :now, :lockedBy)
ON CONFLICT (name) DO UPDATE SET lock_until = :lockUntil, locked_at = :now, locked_by = :lockedBy
WHERE shedlock.lock_until <= :now
```

(once the row exists, an `UPDATE ... WHERE name = :name AND lock_until <= :now`). 1 row changed: you
have the lock until `now + lockAtMostFor`. 0 rows: someone else has it. Releasing it is another
update:

```sql
UPDATE shedlock SET lock_until = :unlockTime WHERE name = :name AND locked_by = :lockedBy
```

where `unlockTime` is the later of "now" and `locked_at + lockAtLeastFor`. Nothing is held while the
job runs: no row lock, no open transaction, no connection. `./demo --scenario lock-expiry --pause`
holds two runs inside the job; `./inspect` shows the row, nothing in `pg_locks`, every connection idle.

### lockAtMostFor and lockAtLeastFor

- **`lockAtMostFor = 50m`** is what `lock_until` is set to when the lock is taken. If the instance dies
  holding the lock, nobody releases it, and it simply expires. Rule: much longer than the job ever
  takes, shorter than the gap between ticks (an hour here), so a crash costs at most one tick.
- **`lockAtLeastFor = 5m`**: on release, `lock_until` becomes `locked_at + 5m` if that is later than
  now. The run above finished at 09:00:00 and `lock_until` is 09:05. That is what stopped
  instance-2's late tick.

See it without `lockAtLeastFor`: remove it, run `./demo --scenario shedlock`, and you get

```
  invoice-reminders  instance-1  09:00:00   09:00:00    free: lock_until has passed
...
  instance-2  got in and ran the job AGAIN: the lock was already free
```

It found nothing to send only because `reminder_sent_at` was already set. A job without such a
marker (recalculate the interest, export the day's file) would have done everything twice. Put
`lockAtLeastFor = "5m"` back.

---

## Task 3: One Runner, Elected With a Postgres Advisory Lock

**The idea:** Postgres has locks that mean whatever the application wants: advisory locks, named by a
number. `pg_try_advisory_lock(7001)` returns true if this session now holds lock 7001, false if
another session does. No table, no library.

### The pitfall first

```bash
./demo --scenario advisory-session
```

```
The mail server is slow today: instance-1's run will take over an hour.

  instance-1  got in, loaded 50 invoices to remind
  instance-2  did not get in: the lock is held
  instance-3  did not get in: the lock is held

The advisory lock in pg_locks, while instance-1 sends:
  pid    holder      granted  session state
  827    instance-1  true     idle

It is Mon 6 Jul 09:30:00 in London. instance-1's pool retires its idle connections (HikariCP closes a
connection after maxLifetime, 30 minutes by default; a network blip closes them all).
The advisory lock in pg_locks now:
  (none)

It is Mon 6 Jul 10:00:00 in London. instance-1 is still sending. The 10:00 tick fires on the other instances.
  instance-2  got in, loaded 50 invoices to remind
  instance-3  did not get in: the lock is held

Every run has finished.
  instance-1  pg_advisory_unlock returned false: the connection it ran on does not hold the lock

RESULT: DUPLICATED. 3 instances, 50 overdue invoices, 100 reminders (2 instances ran the job at the same time)
```

### What just happened

`SessionAdvisoryLockReminderJob` does what most people write first: `select pg_try_advisory_lock(7001)`
through `JdbcClient`, return if false, run the job, and `select pg_advisory_unlock(7001)` in a
`finally`. A session-level advisory lock belongs to the **database session**, which is one connection. It is held
until that session unlocks it or ends. But `jdbc.sql(...)` borrows a connection from the pool for one
statement and gives it straight back. So:

- **While the job runs, the lock sits on an idle pooled connection.** That is the `idle` in
  `pg_locks`: the session holding the lock is not running anything, it is waiting in the pool. Any
  code in this instance that borrows it next (an HTTP request, the next tick) is now "holding the
  lock" without knowing. Session locks are re-entrant: `pg_try_advisory_lock(7001)` on a session that
  already holds 7001 returns true again.
- **When the pool closes that connection, Postgres releases the lock.** HikariCP retires a connection
  at `maxLifetime` (30 minutes by default) once it is idle; a network blip or a database failover
  closes them all. The job is still running, the lock is gone, and the next tick on another instance
  takes it.
- **The unlock runs on whatever connection the pool hands out.** That one does not hold the lock, so
  Postgres says `WARNING: you don't own a lock of type ExclusiveLock` and returns false. Had the
  original connection still been alive, the lock would have stayed on it, leaked, until the pool
  closed it.

### Before

`./check 3`: 3 of 5 pass: the two `Session-level` checks (they document the pitfall above) and "one
instance runs the job", because while no connection is closed the session lock does keep the others
out. `AdvisoryLockReminderJob` is a copy of the session version.

### The fix

Make the lock belong to this run and nothing else: take one connection, start a transaction on it,
take a **transaction-level** lock, do the work, commit. In `AdvisoryLockReminderJob`, inject a
`DataSource dataSource` instead of the `JdbcClient jdbc` (field, constructor parameter and
assignment), and replace `run()`:

```java
@Override
@Scheduled(cron = "${app.reminders.cron}")
public void run() {
    try (Connection lockConnection = dataSource.getConnection()) {
        lockConnection.setAutoCommit(false);
        if (!tryTransactionLock(lockConnection)) {
            lockConnection.commit();
            return;
        }
        try {
            // The work runs on other connections from the pool and commits as it goes.
            // lockConnection just sits there, inside its transaction, holding the lock.
            reminders.sendAll();
        } finally {
            lockConnection.commit(); // ends the transaction, and that releases the lock
            listener.lockReleased(instance, true);
        }
    } catch (SQLException e) {
        throw new IllegalStateException("could not take the advisory lock", e);
    }
}

private static boolean tryTransactionLock(Connection connection) throws SQLException {
    try (PreparedStatement statement = connection.prepareStatement("select pg_try_advisory_xact_lock(?)")) {
        statement.setLong(1, LOCK_KEY);
        try (ResultSet result = statement.executeQuery()) {
            result.next();
            return result.getBoolean(1);
        }
    }
}
```

Imports: `java.sql.Connection`, `java.sql.PreparedStatement`, `java.sql.ResultSet`,
`java.sql.SQLException`, `javax.sql.DataSource`.

- `pg_try_advisory_xact_lock` is released when the transaction ends, and cannot be released any other
  way (`pg_advisory_unlock` on it returns false). Commit, rollback, or the connection dying: those are
  the only ways out.
- The connection is **in use** for the whole run. The pool cannot hand it to anyone else, and HikariCP
  does not close a connection that is in use; it closes it when it comes back.
- If the instance crashes, the connection drops, the transaction ends, the lock is free. No
  `lockAtMostFor` to tune.

### After

```bash
./demo --scenario advisory
```

```
The advisory lock in pg_locks, while instance-1 sends:
  857    instance-1  true     idle in transaction
...
The advisory lock in pg_locks now:
  857    instance-1  true     idle in transaction
...
  instance-2  did not get in: the lock is held
  instance-3  did not get in: the lock is held

RESULT: OK. 3 instances, 50 overdue invoices, 50 reminders, sent by instance-1 (instance-2 and instance-3 sent none)
```

`./check 3`: 5 of 5.

### Inspect

`./demo --scenario advisory --pause`, then `./inspect` in a second terminal:

```
ADVISORY LOCKS IN pg_locks (key 7001 is the reminder job; holder = the instance the connection belongs to)
  pid   holder      key   granted  session_state        in_transaction_for  last_statement
  ----  ----------  ----  -------  -------------------  ------------------  ------------------------------------
  5268  instance-1  7001  t        idle in transaction  13 s                select pg_try_advisory_xact_lock($1)

CONNECTIONS BY INSTANCE (each instance has its own pool of up to 3)
  instance    state                connections
  ----------  -------------------  -----------
  instance-1  idle                 2
  instance-1  idle in transaction  1
```

`pg_locks` shows a bigint key as `classid` (high 32 bits) and `objid` (low 32 bits); `inspect` puts
them back together. The cost is visible too: one of instance-1's three connections is taken for the
whole run, and it is a transaction open for as long as the job takes. Two things can still end it
behind your back: `idle_in_transaction_session_timeout` (off by default; if your DBA sets it to 5
minutes, a 10-minute job loses its lock), and a proxy. Through PgBouncer in transaction mode a
session-level lock does not work at all, because consecutive statements may run on different server
connections.

---

## Task 4: When the Lock Expires: Make the Write Idempotent

**The idea:** every lock in a distributed system can be lost without the holder noticing: it expires,
the session dies, the process pauses for a long GC. So the lock cannot be what keeps the data right.
Make each reminder's write decide, atomically, whether this run is the one that sends it.

### See the lock expire

You need Task 2 done for this.

```bash
./demo --scenario lock-expiry
```

```
The shedlock table while instance-1 sends:
  name               locked_by   locked_at  lock_until  (London time)
  invoice-reminders  instance-1  09:00:00   09:50:00    held: lock_until is in the future

It is Mon 6 Jul 10:00:00 in London. instance-1 is still sending. lock_until (09:50) has passed.
The 10:00 tick fires on the other instances.
  instance-2  got in, loaded 50 invoices to remind
  instance-3  did not get in: the lock is held

The shedlock table now:
  name               locked_by   locked_at  lock_until  (London time)
  invoice-reminders  instance-2  10:00:00   10:50:00    held: lock_until is in the future

Every run has finished. ShedLock's unlock only touches a row this instance still holds
(where locked_by = 'instance-1'), so instance-1's unlock left instance-2's lock alone.
...
RESULT: DUPLICATED. 3 instances, 50 overdue invoices, 100 reminders (2 instances ran the job at the same time)
```

At 10:00 instance-1 still believes it holds the lock. Nothing told it otherwise, and ShedLock has no
way to: the lock is a timestamp in a row. instance-2's `UPDATE ... WHERE lock_until <= :now` won
fairly. Both runs loaded the same 50 invoices.

It also shows why `withLockedByValue` matters. With the default, every instance writes the same host
name into `locked_by`; try it, and after both runs `lock_until` is 10:00, free: instance-1's unlock
matched `locked_by` and released instance-2's lock in the middle of its run.

"Set `lockAtMostFor` to 3 hours" moves the problem to the day the run takes 4, and makes a real crash
cost three hours of no reminders. ShedLock can extend a lock while the job runs
(`KeepAliveLockProvider`, or `LockExtender` from inside the job), but a frozen process cannot extend
anything.

### Before

`./check 4`: 1 of 4 (the expiry check, which passes once ShedLock is set up). `sendOnce` is a copy of
`sendNaive`.

### The fix

In `ReminderSender`, replace the body of `sendOnce`:

```java
@Transactional
public boolean sendOnce(Invoice invoice) {
    int claimed = jdbc.sql("""
                    update invoice
                       set reminder_sent_at = :now
                     where id = :id
                       and reminder_sent_at is null
                    """)
            .param("now", now())
            .param("id", invoice.id())
            .update();
    if (claimed == 0) {
        return false;
    }
    writeToOutbox(invoice);
    return true;
}
```

The `UPDATE` comes first now, and it is the decision. When two runs reach the same invoice, the first
`UPDATE` locks the row and sets `reminder_sent_at`. The second waits for that row lock, then Postgres
re-checks its `WHERE` against the committed row: `reminder_sent_at is null` is false, 0 rows. Only the
run that changed the row writes the email. Both statements are in one transaction, so a crash between
them cannot leave an invoice marked but not sent.

### After

`./demo --scenario lock-expiry` now ends with
`RESULT: OK. 3 instances, 50 overdue invoices, 50 reminders. 2 instances ran the job at the same time,
and the conditional write stopped the duplicates.` And with **no lock at all**:

```bash
./demo --scenario no-lock --write conditional
```

```
  instance-1  got in, loaded 50 invoices to remind
  instance-2  got in, loaded 50 invoices to remind
  instance-3  got in, loaded 50 invoices to remind
  instance-2  finished, sent 50 of 50
  instance-1  finished, sent 0 of 50
  instance-3  finished, sent 0 of 50

RESULT: OK. 3 instances, 50 overdue invoices, 50 reminders. 3 instances ran the job at the same time, and the conditional write stopped the duplicates.
```

Which instance wins which invoice varies from run to run; the total does not. Correct, and wasteful:
three instances loaded 50 invoices and tried 150 updates to send 50 emails.
That is the honest job description of the lock: **the lock is an optimisation, the idempotent write
is the guarantee.** The lock saves work and keeps the load off the database; the write keeps the data
right when the lock fails. `./check 4`: 4 of 4. `./demo --scenario advisory-session` now also says
`OK`: the pool still loses the lock, and the write no longer cares.

A real email is a call to a mail API, not a row: claim with the conditional `UPDATE`, write the email
to an outbox table in the same transaction (which is what `email_outbox` is here), and let a separate
sender deliver it with an idempotency key. A unique constraint on the outbox is a good last line of
defence too.

### Fencing tokens

The conditional write works because the invoice row itself says whether the work is done. When it
cannot, the general answer is a **fencing token**: a number that goes up every time the lock is
granted. The holder sends its number with every write, and the storage rejects any write with a lower
number than the last one it accepted. instance-1 holds token 33, its lock expires, instance-2 gets 34
and writes; when instance-1 wakes up and writes with 33, the write is refused.

ShedLock cannot give you one: its lock is a timestamp, and `locked_at` is not something the protected
resource checks. Task 5's queue has one, the `attempts` column.

---

## Task 5: Share the Work: a Queue With FOR UPDATE SKIP LOCKED

**The idea:** do not elect anyone. Put one row per piece of work in a table, and let every instance
claim a few rows at a time, do them, and come back for more. The database makes sure no two
instances claim the same row.

`QueueReminderJob` runs on every instance on every tick: it adds a task per overdue invoice
(`insert ... on conflict (invoice_id) do nothing`, so three instances adding the same invoices is
harmless), then calls `ReminderQueue.claim` and `complete` until nothing is left.

### Before

```bash
./demo --scenario queue
```

```
  state  claimed_by  tasks  max_attempts
  -----  ----------  -----  ------------
  DONE   instance-1  25     3
  DONE   instance-2  20     3
  DONE   instance-3  5      3

RESULT: DUPLICATED. 3 instances, 150 reminders, work split 50/50/50, 100 duplicates
```

The demo makes the workers claim in rounds (`deploy/Rounds.java`): each one runs its `SELECT`, then
waits inside its claim transaction until the others have run theirs. All three `SELECT`s found the
same five READY rows, all three claimed them (`max_attempts 3`), all three sent. `./check 5`: 2 of 6.

### Step 1: FOR UPDATE ... SKIP LOCKED

Try `FOR UPDATE` alone first. In `ReminderQueue.claim`, add a line `for update` to the end of the
`SELECT`, after `limit :batchSize`, and run `./demo --scenario queue`:

```
(The rounds were called off: a worker waited more than 10 seconds for another one's row lock.)
...
RESULT: OK. 3 instances, 50 reminders, work split 15/15/20
```

No duplicates: `FOR UPDATE` locks the selected rows, so a second worker's `SELECT` waits for them,
then re-checks `state = 'READY'` against the committed row and moves on. But it **waits**. The workers
queue up behind each other's row locks, one claims while the others stand still. The demo noticed a
worker stuck for 10 seconds and gave up on its rounds. Correct, and no faster than one instance.

Now add `skip locked`:

```sql
 limit :batchSize
   for update skip locked
```

`SKIP LOCKED` means: rows another transaction has locked right now are not waited for, they are left
out of the result. Three workers claiming at the same moment get three different sets of rows, at
once.

```bash
./demo --scenario queue --batch 1
```

```
  state  claimed_by  tasks  max_attempts
  -----  ----------  -----  ------------
  DONE   instance-1  17     1
  DONE   instance-2  16     1
  DONE   instance-3  17     1

RESULT: OK. 3 instances, 50 reminders, work split 17/16/17
```

`max_attempts 1`: every task was claimed exactly once. With the default batch of 5 you get a split
like 20/15/15.

### Step 2: the lease

```bash
./demo --scenario queue-crash
```

```
  instance-3  claimed 5, then stopped
...
It is Mon 6 Jul 10:00:00 in London. The 10:00 tick. The claims instance-3 made at 09:00 are an hour old.

  state    claimed_by  tasks  max_attempts
  -------  ----------  -----  ------------
  CLAIMED  instance-3  5      1
  DONE     instance-1  25     1
  DONE     instance-2  20     1

RESULT: STUCK. 45 of 50 reminders sent. 5 tasks are still claimed by instance-3, which no longer exists.
```

A claim is committed before the work starts (so no row lock is held during the slow part). If the
worker dies, the row says CLAIMED for ever. Give every claim a lease: a CLAIMED task whose
`claimed_at` is older than `app.queue.lease` (5 minutes) is free again.

```java
List<Long> ids = jdbc.sql("""
                select id
                  from reminder_task
                 where state = 'READY'
                    or (state = 'CLAIMED' and claimed_at < :leaseExpiredBefore)
                 order by id
                 limit :batchSize
                   for update skip locked
                """)
        .param("leaseExpiredBefore", utc(now.minus(lease)))
        .param("batchSize", batchSize)
        .query(Long.class)
        .list();
```

`now` comes from the injected clock, not the database's `now()`, so the tests can move time.

### Step 3: the fencing check

A lease brings back Task 4's problem: a worker that is slow, not dead, can come back after its lease
ran out, when another worker has already claimed and sent its task. The claim's `UPDATE` raises
`attempts` each time, so `attempts` is a fencing token: only the latest claim may complete. Replace
the first statement of `complete`:

```java
int done = jdbc.sql("""
                update reminder_task
                   set state = 'DONE'
                 where id = :id
                   and state = 'CLAIMED'
                   and claimed_by = :instance
                   and attempts = :attempts
                """)
        .param("id", task.id())
        .param("instance", instance)
        .param("attempts", task.attempts())
        .update();
if (done == 0) {
    return false;
}
```

and keep the outbox insert after it, in the same transaction.

### After

```bash
./demo --scenario queue-crash
```

```
reminder_task, by state and claimed_by:
  state  claimed_by  tasks  max_attempts
  -----  ----------  -----  ------------
  DONE   instance-1  20     1
  DONE   instance-2  30     2

RESULT: OK. 50 of 50 reminders sent, 0 duplicates. instance-3's tasks were claimed again once their lease ran out.
```

`max_attempts 2` on instance-2's row: those are the five it took over. `./check 5`: 6 of 6.

Electing one runner is simpler and keeps the job single-threaded. A queue spreads the work over every
instance and survives a crash without waiting for a lock to expire, at the price of a table to look
after (index on `state`, clean up DONE rows) and work that splits into independent items.

---

## Task 6: Time Zones and Missed Runs

### Run it

```bash
./demo --scenario missed-run
```

```
16 invoices fell due on each of Sun 5 Jul, Mon 6 Jul and Tue 7 Jul.

The cron is "0 0 9-17 * * *": on the hour, 09:00 to 17:00.
instance-1 started at Mon 6 Jul 06:00 London. Its runs today: 9, the first at 10:00 London (09:00 UTC),
the last at 18:00 London (17:00 UTC).
  Mon 6 Jul 10:00  the job runs and sends 16 reminders

Tue 7 Jul: a failed deploy. No instance is up all day. No run happens.

Wed 8 Jul: the deploy is fixed. instance-1 starts at 08:00 London. Its next run: Wed 8 Jul 10:00 London (09:00 UTC).
Spring keeps no record of runs. It does not know Tuesday was missed, and does not catch up.
  Wed 8 Jul 10:00  the job runs and sends 16 reminders

Invoices and reminders, by the day the invoice fell due:
  due Sun 5 Jul     16 invoices,  16 reminded
  due Mon 6 Jul     16 invoices,   0 reminded
  due Tue 7 Jul     16 invoices,  16 reminded

RESULT: MISSED. 16 overdue invoices never got a reminder (the ones Tuesday's run would have sent).
```

Two bugs.

### Bug 1: the cron runs in server time

`@Scheduled(cron = "0 0 9-17 * * *")` with no `zone` is read in the JVM's default time zone. The
instances run in UTC, like most containers (the demo and the tests set it, so the result does not
depend on your laptop). 09:00 UTC is 10:00 in London in summer and 09:00 in winter: the reminders
move by an hour twice a year, and the 17:00 UTC run lands at 18:00 London time in summer.

`application.properties` already has `app.reminders.zone=Europe/London`, and `DueReminders` uses it to
work out what "today" is. Only the crons ignore it. Add the zone to the `@Scheduled` of **all five
jobs** (`NoLockReminderJob`, `ShedLockReminderJob`, `SessionAdvisoryLockReminderJob`,
`AdvisoryLockReminderJob`, `QueueReminderJob`):

```java
@Scheduled(cron = "${app.reminders.cron}", zone = "${app.reminders.zone}")
```

Use a region (`Europe/London`), not an offset (`+01:00`): the region knows when summer time starts.
Even then, a local-time cron has two odd nights a year. Spring 7 with `zone = "Europe/London"`, checked
with `CronExpression`: a cron at 01:30 does not fire on 29 March 2026 (01:30 does not exist that night)
and fires twice on 25 October (00:30 and 01:30 UTC). One more reason the job must be safe to run twice.

### Bug 2: "fell due yesterday"

`InvoiceStore.dueForReminder` asks for `due_date = :yesterday`. Each run only looks at one day, so a
day with no successful run (all instances down, or every run failing because the mail provider's key
expired) loses that day's invoices for good. And `@Scheduled` will not make up the missed runs: a
restarted app schedules its next run from now, it has no memory of the past.

Write the job as "everything that is due and not done yet":

```java
public List<Invoice> dueForReminder(LocalDate today) {
    return jdbc.sql("""
                    select id, customer_id, due_date
                      from invoice
                     where due_date < :today
                       and paid_at is null
                       and reminder_sent_at is null
                     order by id
                    """)
            .param("today", today)
            .query(Invoice.class)
            .list();
}
```

This is only safe because of Task 4: `reminder_sent_at` makes "send it again" a no-op, so a query that
looks back as far as it likes cannot send anything twice.

### After

`./demo --scenario missed-run` now runs from 09:00 London (08:00 UTC) to 17:00 London (16:00 UTC), and
Wednesday's run "sends 32 reminders": Monday's and Tuesday's invoices.
`RESULT: OK. every overdue invoice got exactly one reminder, Tuesday's included.` `./check 6`: 4 of 4.
`./check`: 26 of 26.

---

## Task 7: Compare, and What to Say in an Interview

| | No lock | ShedLock | Advisory lock (xact, held connection) | SKIP LOCKED queue | Dedicated scheduler |
|---|---|---|---|---|---|
| Who runs | Every instance | The one that wins the row | The one that wins the lock | Every instance, each a share | One external trigger |
| Lock lives in | Nowhere | A row with `lock_until` | The Postgres session | Row locks, only while claiming | The scheduler |
| Holder crashes | n/a | Lock expires after `lockAtMostFor` | Released at once | Rows claimable after the lease | Depends on the tool |
| Run outlives the lock | n/a | Second runner starts (Task 4) | Cannot happen while the connection lives | Second claim after the lease, stopped by the fencing check | Overlap unless forbidden |
| Cost | Duplicates | A table, two tuned durations | A connection and an open transaction per run | A table, a lease, work that splits | Another moving part |
| Parallel work | Accidental | No | No | Yes | Only if you build it |

**Dedicated schedulers.** Quartz with a JDBC job store and `isClustered=true` keeps triggers in the
database: one node fires each trigger, it remembers runs, and misfire policies decide what to do with
a run that was missed. A Kubernetes CronJob with `concurrencyPolicy: Forbid` takes scheduling out of
the app altogether: one pod per run, history and retries for free. Kubernetes says plainly that a
CronJob may occasionally create two jobs, or none, so the job still has to be idempotent. A cloud
scheduler (EventBridge Scheduler, Cloud Scheduler) calling an endpoint is the same idea.

**When to use which.**

- ShedLock: you already have `@Scheduled` jobs in a Spring app, they are short, and running one a
  little late is fine. Most teams, most of the time.
- Advisory lock: you are on Postgres, do not want another table or library, and can afford a held
  connection per run. Mind the pool and any proxy in between.
- SKIP LOCKED queue: the work is many independent items and you want every instance to help, or you
  need work to survive crashes without waiting.
- Dedicated scheduler: the schedule matters on its own (exact times, no missed runs, history,
  alerting), or the job is heavy enough to deserve its own process.

And whichever you pick: **make the write idempotent.** Every one of them can, on a bad day, run the
job twice.

### How to say it in an interview

> "A `@Scheduled` job runs on every instance, because each application context has its own
> scheduler. On three pods it runs three times. To run it once, I take a lock in something the pods
> share: usually ShedLock with a JDBC table, `lockAtMostFor` comfortably above the longest run and
> below the interval, and `lockAtLeastFor` a few minutes to cover clock skew. On Postgres an advisory
> lock works too, but it has to be a transaction-level lock on a connection I hold for the run, not a
> session lock through the pool. Any lock can be lost, though: it expires, a session dies, a process
> pauses. So the real guarantee is an idempotent write: `UPDATE ... WHERE reminder_sent_at IS NULL`
> and only act if one row changed, or a fencing token. If the work is many independent items, I would
> rather not elect a leader at all: a queue table with `SELECT ... FOR UPDATE SKIP LOCKED`, a lease,
> and every instance helping. And I set the cron's zone explicitly and write the job as 'everything
> due and not done', because `@Scheduled` never catches up a missed run."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
