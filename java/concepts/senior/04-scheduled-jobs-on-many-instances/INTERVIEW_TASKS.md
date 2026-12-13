# Interview Tasks — Scheduled Jobs on Many Instances

> **In `start/`, `./check` FAILS on purpose: 10 of 26 checks pass.** Tasks 2 to 6 turn the other 16
> green. Task 1 and Task 7 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order. Each task ends with inspection steps: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not fix `NoLockReminderJob`,
`SessionAdvisoryLockReminderJob` or `ReminderSender.sendNaive`: they stay broken so you can compare.
Read "How the project models three instances" in the [README](README.md) first.

---

## Task 1: See Every Instance Run the Job (15 min)

**Story:** *The billing service was scaled from one instance to three for Black Friday. On Monday
morning support gets angry emails: customers received the same payment reminder three times, a
second apart. Nobody changed the job. Reproduce it before you touch anything.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many reminders went out for 50 overdue invoices? Which
   instance sent which?
2. Open `NoLockReminderJob` and `DueReminders`. What does Spring do with a `@Scheduled` method when
   three copies of the app are running?
3. Open `ReminderSender.sendNaive`. The invoice gets `reminder_sent_at`, and `InvoiceStore` only
   picks invoices where it is null. So why did each instance still send all 50?
4. `./demo --one-by-one`. Now the runs do not overlap. How many reminders? Why does that not mean the
   job is safe?
5. `./demo --instances 5 --invoices 200`. Predict the count before you run it.
6. `./inspect`. Find a customer flagged `DUPLICATE` and read who sent each reminder.

**Acceptance Criteria** (`./check 1`, already passing: these tests document the bug)
- [ ] You can say why Spring runs the job on every instance, and that it is not a Spring bug
- [ ] You can name the gap between "load the invoices" and "mark one as reminded" that lets three
      runs send the same reminder
- [ ] You can explain why the runs have to overlap for the bug to show, and why in production they
      always do (the cron fires at the same second everywhere)

**Hints:**
- Look at what each instance loaded, and when, compared with when anyone wrote `reminder_sent_at`
- This is the same check-then-act race as the lost update in [Locking](../../junior-mid/08-locking/),
  only between three processes instead of two threads

---

## Task 2: One Runner, Elected With ShedLock (25 min)

**Story:** *The quickest fix the team knows: ShedLock. Only the instance that gets the lock runs the
job, the others skip that tick. Set it up with the JDBC provider and make the lock behave well when
the job is quick and when the clocks of the instances are a few seconds apart.*

**Acceptance Criteria** (`./check 2`)
- [ ] Three overlapping ticks: one instance runs the job, the other two skip it, 50 reminders
      — `ShedLockIT.onlyOneInstanceRunsTheJob`
- [ ] While the job runs, the `shedlock` row names the instance holding the lock, with `lock_until` =
      `locked_at` + 50 minutes — `ShedLockIT.theLockRowSaysWhoHoldsItAndUntilWhen`
- [ ] A tick 2 seconds late, after the run has finished, still skips: the lock is kept until
      `locked_at` + 5 minutes — `ShedLockIT.aLateTickAfterTheRunStillSkips`
- [ ] At the next hour's tick the lock is free again — `ShedLockIT.theNextHourTheLockIsFreeAgain`
- [ ] `./demo --scenario shedlock` prints `RESULT: OK`

**Hints:**
- The dependencies are already in the pom: `shedlock-spring` and `shedlock-provider-jdbc-template`,
  version 7.5.0 (the 7.x line is the one for Spring Framework 7 and Boot 4)
- ShedLock needs three things: a table (in `schema.sql`), a `LockProvider` bean plus
  `@EnableSchedulerLock`, and `@SchedulerLock` on the method. `@SchedulerLock` needs a `name`
- The tests expect `locked_by` to be the instance name (`app.instance`). What is ShedLock's default,
  and why is it useless here?
- `SchedulingConfig` already points ShedLock's `ClockProvider` at the shared clock, so the tests can
  move time for ShedLock too

**Inspect:**
1. `./demo --scenario shedlock`. Read the `shedlock` row after the run. Why is `lock_until` 09:05 and
   not 09:00, when the job finished at 09:00?
2. Remove `lockAtLeastFor`, run it again, and read what the late tick did. Put it back.
3. `./demo --scenario lock-expiry --pause` holds two runs inside the job. Run `./inspect`. Is there a
   row lock, an advisory lock or an open transaction? What exactly is "the lock"?

**Acceptance Criteria for the inspection** (no tests: you answer)
- [ ] You can say what `lockAtMostFor` and `lockAtLeastFor` each protect against, and how to choose
      them for an hourly job
- [ ] You can explain how ShedLock takes and releases a lock in terms of one SQL statement each

---

## Task 3: One Runner, Elected With a Postgres Advisory Lock (25 min)

**Story:** *A colleague says: "We do not need a library or a table, Postgres has locks built in."
They wrote `SessionAdvisoryLockReminderJob`. Then they copied it into `AdvisoryLockReminderJob` for
you to finish. Find out why the first one is not safe, and fix the copy.*

**Steps first:**
1. `./demo --scenario advisory-session`. Read the `pg_locks` table while instance-1 sends. Which
   instance holds the lock, and what is that session doing?
2. Read what happens at 09:30, and who runs the job at 10:00. What did `pg_advisory_unlock` return at
   the end, and why?

**Acceptance Criteria** (`./check 3`)
- [ ] The session-level lock is held by an idle connection in the pool while the job runs, and is
      gone when the pool retires that connection (two checks that pass from the start: they document
      the pitfall)
- [ ] Three overlapping ticks: one instance runs the job, 50 reminders
      — `AdvisoryLockIT.onlyOneInstanceRunsTheJob` (already passing: keep it that way)
- [ ] While the job runs, the lock is held by a connection that is inside a transaction
      — `AdvisoryLockIT.theLockIsHeldByAConnectionInsideATransaction`
- [ ] Retiring idle connections mid-run does not release the lock, and the next tick still skips
      — `AdvisoryLockIT.retiringIdleConnectionsDoesNotReleaseTheLock`
- [ ] `./demo --scenario advisory` prints `RESULT: OK` and "sent by instance-1"

**Hints:**
- A session-level advisory lock belongs to a database session, which is a connection. Which
  connection does `jdbc.sql(...)` use, and for how long?
- `pg_try_advisory_xact_lock` is released when the transaction ends, and only then
- Take a connection from the `DataSource` yourself and keep it for the whole run

**Inspect:**
1. `./demo --scenario advisory --pause` and `./inspect`: the `ADVISORY LOCKS` and
   `CONNECTIONS BY INSTANCE` tables. What is the lock connection's state, and for how long has it been
   in a transaction?
2. What would `idle_in_transaction_session_timeout` do to this lock? And PgBouncer in transaction
   mode?

**Acceptance Criteria for the inspection** (no tests: you answer)
- [ ] You can explain, in one sentence, why a session-level advisory lock and a connection pool do not
      mix
- [ ] You can name two things that end a session behind your back
- [ ] You can say what the transaction-level lock costs (a connection and an open transaction for the
      whole run)

---

## Task 4: When the Lock Expires: Make the Write Idempotent (20 min)

**Story:** *Black Friday again. The mail provider throttles, and the 09:00 run takes over an hour.
`lockAtMostFor` is 50 minutes. At 10:00 the next tick fires, finds the lock expired, and a second
instance starts the same job. Customers get two reminders. Raising `lockAtMostFor` only moves the
problem. Fix it so that duplicates are impossible whatever the lock does.*

**Steps first:**
1. `./demo --scenario lock-expiry`. Read the three `shedlock` tables. Who holds the lock at 10:00?
   What did instance-1's unlock do at the end?

**Acceptance Criteria** (`./check 4`)
- [ ] A run that outlives `lockAtMostFor` loses its lock, and the next tick starts the job on a second
      instance while the first is still running — `LockExpiryIT.aRunLongerThanLockAtMostForLosesItsLock`
      (this passes once Task 2 is done: it documents the expiry)
- [ ] Two instances run the job at once, and each invoice still gets exactly one reminder
      — `LockExpiryIT.theConditionalWriteStopsTheDuplicates`
- [ ] No lock at all, three overlapping runs, 50 reminders and none twice
      — `LockExpiryIT.withoutAnyLockTheWriteStillSendsEachReminderOnce`
- [ ] `sendOnce` twice for the same invoice: the first sends, the second sends nothing and returns
      false — `LockExpiryIT.sendOnceSendsOnlyOnce`
- [ ] `./demo --scenario lock-expiry` and `./demo --scenario no-lock --write conditional` print
      `RESULT: OK`

**Hints:**
- Fix `ReminderSender.sendOnce`, nothing else
- Read the `where` clause of the `UPDATE` in `sendNaive`. What would make it fail for the second
  instance?
- `JdbcClient.update()` returns the number of rows changed

**Inspect:**
1. `./demo --scenario no-lock --write conditional`. No lock at all. Read "finished, sent N of 50" for
   each instance. What did the losers do?
2. `./demo --scenario advisory-session` again. What does it print now, and why?

**Acceptance Criteria for the inspection** (no tests: you answer)
- [ ] You can explain why the lock is an optimisation and the conditional write is the guarantee
- [ ] You can explain what a fencing token is, and why ShedLock cannot give you one

---

## Task 5: Share the Work: a Queue With FOR UPDATE SKIP LOCKED (30 min)

**Story:** *Finance wants reminders out faster: one instance sending 40,000 emails takes too long.
Instead of electing one runner, let all three take invoices from a shared queue at the same time.
No invoice may be sent twice, and if an instance dies holding work, someone else must pick it up.
Fix `ReminderQueue`.*

**Acceptance Criteria** (`./check 5`)
- [ ] Three instances drain 50 tasks together: all done, 50 reminders, no duplicates, split 17/17/16
      — `QueueIT.threeInstancesShareTheWork`
- [ ] While one worker's claim transaction is still open, another worker claims different tasks
      instead of the same ones or waiting — `QueueIT.aSecondWorkerSkipsTheRowsTheFirstHasLocked`
- [ ] A crashed worker's tasks stay claimed while its lease runs
      — `QueueIT.aCrashedWorkersTasksWaitForTheLease` (already passing: keep it that way)
- [ ] Once the lease (5 minutes) has run out, they are claimed again and done exactly once
      — `QueueIT.aCrashedWorkersTasksAreClaimedAgainAfterTheLease`
- [ ] A worker whose lease ran out, and whose task was claimed again, cannot complete it
      — `QueueIT.aWorkerThatLostItsLeaseCannotCompleteTheTask`
- [ ] Enqueueing on every instance still gives one task per invoice
      — `QueueIT.enqueueingIsIdempotent` (already passing)
- [ ] `./demo --scenario queue --batch 1` prints `RESULT: OK. 3 instances, 50 reminders, work split ...`
      and `./demo --scenario queue-crash` prints `RESULT: OK`

**Hints:**
- Three changes in `ReminderQueue`: the claim's `SELECT` (two of them) and `complete`
- Try `for update` alone first and run `./demo --scenario queue`. What happens to the workers?
- The lease is `app.queue.lease`, already injected as `lease`. Compare `claimed_at` with the clock,
  not with the database's `now()`, or the tests cannot move time
- `attempts` goes up on every claim. What does it tell a worker that comes back late?

**Inspect:**
1. `./demo --scenario queue-crash --pause` and `./inspect`: the `QUEUE` table. Which tasks have
   `max_attempts` 2?
2. Run `./demo --scenario queue --instances 5 --invoices 500 --batch 10`. Is there a leader?

**Acceptance Criteria for the inspection** (no tests: you answer)
- [ ] You can say what `FOR UPDATE` and `SKIP LOCKED` each do, and what each one alone gets wrong
- [ ] You can explain the lease, and the fencing check in `complete`
- [ ] You can say when a queue is better than electing a leader, and when it is not

---

## Task 6: Time Zones and Missed Runs (20 min)

**Story:** *Two complaints. Customers in the UK get their first reminder at 10:00 in summer, and the
last one at 18:00 when the office has closed. And after Tuesday's failed deploy, when no instance was
up all day, the invoices that fell due on Monday never got a reminder at all.*

**Steps first:**
1. `./demo --scenario missed-run`. When are the runs, in London and in UTC? Which invoices were never
   reminded?

**Acceptance Criteria** (`./check 6`)
- [ ] Without a `zone`, Spring reads a cron in the JVM's default time zone (passes from the start: it
      documents the trap)
- [ ] Every reminder job's cron runs on London time: first run 08:00 UTC in July, 09:00 UTC in January
      — `TimeIT.everyJobRunsOnLondonTime`
- [ ] Spring does not catch up missed runs (passes from the start: it documents it)
- [ ] After a day with no runs, the next run reminds every overdue invoice with no reminder yet,
      each exactly once — `TimeIT.theNextRunCatchesUpOnAMissedDay`
- [ ] `./demo --scenario missed-run` prints `RESULT: OK`

**Hints:**
- `@Scheduled` has a `zone` attribute. The zone is already a property. There are five jobs
- `InvoiceStore.dueForReminder`: "fell due yesterday" or "overdue and not reminded yet"?

**Acceptance Criteria for the inspection** (no tests: you answer)
- [ ] You can say what zone a cron without `zone` uses, and why that changes twice a year
- [ ] You can explain why a job should be written as "everything that is due and not done", and what
      makes that safe to run again

---

## Task 7: Compare, and What to Say in an Interview (15 min)

**Story:** *"How do you run a scheduled job on a cluster?" is the question. Collect the evidence, then
answer it.*

**Steps:**
1. Run each of these and note who ran the job and the `RESULT` line:
   - `./demo`
   - `./demo --scenario shedlock`
   - `./demo --scenario advisory`
   - `./demo --scenario lock-expiry`
   - `./demo --scenario queue --batch 1`
2. For each fix, say what happens when the instance running the job is killed halfway.
3. Fill in the comparison table in `TASKS_GUIDED.md` Task 7 from memory, then check it.
4. When would you take the job out of the app altogether: Quartz in clustered mode, a Kubernetes
   CronJob, a cloud scheduler?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can give the one-minute answer without notes
- [ ] You can say when each of ShedLock, an advisory lock, a SKIP LOCKED queue and a dedicated
      scheduler is the right choice
- [ ] You say "and the write is idempotent" before the interviewer asks

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- You scale an app with a `@Scheduled` job to three pods. What happens? (The job runs on all three.
  Spring schedules the method in every application context that has the bean, and the pods do not
  know about each other. If the job sends emails or charges cards, everything happens three times.)
- How do you run it on one instance only? (Take a lock that lives outside the instances, in the
  database or another shared store. Whoever gets it runs the job, the others skip that tick.
  ShedLock does that with a table; a Postgres advisory lock does it without one. Or remove the
  scheduling from the app and use one external trigger.)
- What are `lockAtMostFor` and `lockAtLeastFor`? (`lockAtMostFor` is how long the lock lasts if the
  holder never releases it, because it crashed. Set it well above the longest run and below the
  interval. `lockAtLeastFor` keeps the lock for a minimum time even if the job finishes at once, so an
  instance whose clock is a few seconds behind does not find the lock free and run the job again.)
- What happens if the job takes longer than `lockAtMostFor`? (The lock expires while the job is still
  running, the next tick on another instance takes it, and two runs overlap. ShedLock cannot detect
  this. You can extend the lock while running (`KeepAliveLockProvider`, or `LockExtender`), but the
  real answer is to make the job's writes idempotent.)
- Can you use a Postgres advisory lock? (Yes, `pg_try_advisory_lock` or `pg_try_advisory_xact_lock`.
  The trap is the connection pool: a session-level lock belongs to the connection, and with a pool
  that connection goes back to the pool after the statement. The lock outlives your code, can be
  released when the pool closes the connection, and the unlock may run on another connection and
  fail. Hold one connection for the whole run, and prefer the transaction-level lock. A
  session-level lock does not work at all through PgBouncer in transaction mode.)
- Why is the lock not enough? (A lock that expires, or a session that dies, lets a second runner in.
  GC pauses and network partitions make this unavoidable in a distributed system. The lock makes
  duplicates rare and saves work; the conditional write, `update ... where reminder_sent_at is
  null`, acting only on 1 row, makes them impossible.)
- What is a fencing token? (A number that goes up every time the lock or the work is handed out. The
  holder sends it with every write, and the storage refuses writes with an older token. A runner that
  lost its lock without knowing it is then stopped at the database. ShedLock has no token; the queue's
  `attempts` column is one.)
- How do several workers share a table of jobs safely? (`SELECT ... FOR UPDATE SKIP LOCKED LIMIT n`
  in a short transaction, mark the rows claimed, commit, then do the work. `FOR UPDATE` stops two
  workers taking the same row; `SKIP LOCKED` makes the second worker take other rows instead of
  waiting. Add a lease so a crashed worker's rows become claimable again, and check the claim when
  completing.)
- Your servers run in UTC. When does `@Scheduled(cron = "0 0 9 * * *")` fire? (At 09:00 in the JVM's
  default zone, so 09:00 UTC: 10:00 in London in summer, 09:00 in winter. Set `zone` explicitly.
  Around the clock changes a local-time cron can skip or repeat: with `zone = "Europe/London"`, a
  Spring cron at 01:30 does not run at all on the night the clocks go forward, and runs twice, an hour
  apart, on the night they go back. Another reason the job must be safe to run twice.)
- What happens to a run that was due while every instance was down? (Nothing. `@Scheduled` keeps no
  history; a restarted app schedules the next run from now. Write the job as "everything due and not
  done yet", with a marker that makes running it again harmless, and the next run catches up. Quartz
  has misfire policies if you really need a run to be made up.)
- When would you not use any of this in the app? (When the job must run exactly at a time even
  through deploys, needs history, retries and alerting, or is heavy enough to deserve its own
  process: a Kubernetes CronJob with `concurrencyPolicy: Forbid`, Quartz with a JDBC job store in
  clustered mode, or a cloud scheduler calling an endpoint. Even then, make the job idempotent: a
  CronJob can run twice too.)

## Tips for Interviewers

- The most common answer is "use ShedLock" and nothing else. Ask what happens when the job runs
  longer than `lockAtMostFor`. A senior candidate gets to "the write must be idempotent" on their own.
- Ask what `locked_by` is for. A candidate who has run ShedLock in Kubernetes knows it is the pod
  name, and that it is only for humans reading the table.
- Advisory locks separate people who have used them from people who have read about them. Ask:
  "Your code took the lock through `JdbcTemplate`. Which connection holds it now?"
- In Task 5, watch whether the candidate puts the email inside the claim transaction. Holding row
  locks during a slow external call is the pessimistic-lock mistake again; claim, commit, then work.
- For "missed runs", a strong candidate questions the job's query, not the scheduler: "process
  everything overdue" fixes the outage case and the failed-run case at once.
- Ask for the trade-off between electing a leader and sharing the work. Leader: simple, one runner,
  no parallelism. Queue: parallel and self-healing, but more moving parts and a table to look after.
