# Interview Tasks — SQS Visibility Timeout

> **In `start/`, `./check` FAILS on purpose: 6 of 23 checks pass.** Tasks 2, 4, 6 and 7 turn the
> other 17 green. Tasks 1, 3 and 5 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order. Every fix is followed by an inspection: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Leave `demo/` alone.

---

## Task 1: See the Jobs Go Missing (10 min)

**Story:** *Finance says three customers never received last month's invoice. The logs show three
worker crashes, and an empty queue. Before you change anything, reproduce it and find out exactly
what SQS did with those three messages.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many jobs were sent, how many messages were deleted,
   how many jobs were done? Which jobs are missing?
2. Read `InvoiceWorker.handle`. Put the two calls in the order they happen and say where the crash
   lands.
3. `./demo --verbose`. For one crashed job, find the line where it was deleted and the line where
   it crashed.
4. Look at the "SQS calls" line. How many `ReceiveMessage` calls were there for 20 jobs, and how
   many came back empty? Keep the number for Task 7.
5. Read the four tests in `SqsRulesIT`. In your own words: what is "in flight", what is the
   visibility timeout, what is a receipt handle, what is the receive count?

**Acceptance Criteria** (`./check 1`, already passing: these tests document how SQS behaves)
- [ ] You can explain why "20 deleted, 17 done" means 3 jobs are gone for good
- [ ] You can say what SQS would have done with the message if it had not been deleted
- [ ] You can name the delivery guarantee this worker gives (at most once, or at least once?)
- [ ] `SqsRulesIT` passes, 4 of 4

**Hints:**
- A receive does not remove a message from the queue. It hides it. Only a delete removes it
- After the delete, the only copy of the job is in the memory of a worker that is about to crash

---

## Task 2: Delete Only After Success (10 min)

**Story:** *A job may only leave the queue once the customer has their e-mail. If a worker dies
half way, the job must come back by itself. Fix `InvoiceWorker`.*

**Acceptance Criteria** (`./check 2`)
- [ ] A job that crashes is not deleted; its message stays in flight right after the crash
      — `DeleteAfterSuccessIT.aCrashedJobIsNotDeleted`
- [ ] The crashed job comes back after the visibility timeout and is sent on the second attempt,
      with receive count 2 — `DeleteAfterSuccessIT.aCrashedJobIsRetried`
- [ ] 20 jobs, 3 crash once, 3 workers: 20 e-mails, none lost, none twice, 20 messages deleted
      — `DeleteAfterSuccessIT.noJobIsLostUnderLoad`
- [ ] A job that crashes every time is never deleted and keeps coming back
      — `DeleteAfterSuccessIT.aPoisonMessageKeepsComingBack`
- [ ] `./demo` prints `RESULT: OK`
- [ ] The baseline tests still pass (`./check`)

**Hints:**
- You do not need any new SQS call. You need the same calls in a different order
- `process` already tells you whether the job succeeded

---

## Task 3: Inspect the Retry (15 min)

**Story:** *Your fix passes. Now show what the queue does between the crash and the retry.*

**Steps:**
1. `./demo` again. In "Jobs that did not simply run once", read the `started` column for one
   crashed job: how long after the crash did its second attempt start? Where does that number come
   from?
2. Open a second terminal. In the first, run `./demo --pause` (visibility timeout 15 s). Within 10
   seconds run `./inspect` in the second. What is `ApproximateNumberOfMessagesNotVisible`? What is
   `ApproximateNumberOfMessages`? Which jobs are waiting to come back, and with which receive count?
3. Back in terminal 1, which worker picked each crashed job up the second time? Is it the same
   worker that crashed? Does it matter?
4. Count the `ReceiveMessage` calls in the `--pause` run. What were idle workers doing for 15
   seconds?
5. `./check 2` includes a job that crashes every time. How many times would it run in a day with a
   2 second timeout? What would you add to stop it?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain the difference between `ApproximateNumberOfMessages` and
      `ApproximateNumberOfMessagesNotVisible`
- [ ] You can say who decides when a crashed job is retried, and what the receive count is then
- [ ] You can name the price of the fix: what can now happen that could not happen before?
- [ ] You can explain what a dead-letter queue and `maxReceiveCount` are for

---

## Task 4: Keep a Slow Job Hidden With a Heartbeat (25 min)

**Story:** *Some invoices have hundreds of lines and take seconds to render. Support forwards a
complaint: a customer got the same invoice twice, a second apart. The visibility timeout is 2
seconds and nobody wants to raise it, because then a crashed job waits that long to be retried.
Keep the timeout short, and make a worker keep its messages hidden for as long as it is working on
them.*

**Before you code:** `./demo --scenario slow`, then `./demo --scenario slow --visibility-timeout 10`.
Write down both `RESULT` lines and the "could not delete" lines.

**Acceptance Criteria** (`./check 4`)
- [ ] While a job outlives the visibility timeout, its message stays in flight and no second worker
      receives it — `VisibilityHeartbeatIT.aSlowJobIsNotReceivedTwice`
- [ ] The worker calls `ChangeMessageVisibility` while the job runs, and stops once it is done
      — `VisibilityHeartbeatIT.theWorkerExtendsTheVisibilityWhileItWorks`
- [ ] A job that crashes still comes back after the visibility timeout
      — `VisibilityHeartbeatIT.aCrashedJobStillComesBack`
- [ ] 2 workers, 4 jobs that each take longer than the timeout, one crashes once: 4 e-mails, none
      twice — `VisibilityHeartbeatIT.slowJobsUnderLoadRunOnce`
- [ ] `./demo --scenario slow` prints `RESULT: OK` with the 2 second timeout
- [ ] `./check 2` still passes

**Hints:**
- `ChangeMessageVisibility` sets a message's remaining invisible time, counted from the moment of
  the call. Call it again before that time runs out
- The worker is busy running the job, so something else has to make those calls: a scheduled task
- `JobQueue.visibilityTimeoutSeconds()` tells you the queue's timeout. Extend well before it ends,
  for example every third of it
- When a job crashes, stop extending that message. When the jobs are done, stop the heartbeat before
  deleting
- A receive can return more than one message (Task 7). Write the heartbeat for a list of messages

---

## Task 5: Inspect the Duplicate and the Stale Receipt Handle (15 min)

**Story:** *The tests are green. Now prove you know what went wrong before the fix, and what the
fix costs.*

**Steps:**
1. Comment out the heartbeat (or `git stash` your change), run `./demo --scenario slow`, and find
   INV-0010 in the history. Draw a timeline: who received it, when, with which receive count, and
   who deleted it. Put your change back.
2. In that run, one worker printed `could not delete INV-0010: ReceiptHandleIsInvalid`. Which
   worker, and why was its receipt handle no longer good? Read `SqsRulesIT.anOldReceiptHandleCannotDelete`.
3. Read the `DeleteMessage` page of the SQS API reference (search "SQS DeleteMessage"). What does
   real SQS do with an old receipt handle? Why can you not rely on the delete failing?
4. With the heartbeat in place: `./demo --scenario slow --pause` in one terminal, `./inspect --watch`
   in the other. Watch INV-0010's `running_ms` pass 15000 while
   `ApproximateNumberOfMessagesNotVisible` stays up. Count the `ChangeMessageVisibility` calls in
   the summary.
5. Compare the three fixes for the slow job: a bigger timeout, the heartbeat, and doing nothing but
   making the job safe to run twice. What does each one cost when a worker crashes?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain why the visibility timeout is a lease and not a lock
- [ ] You can say what a receipt handle identifies, and why a second receive invalidates the first
- [ ] You can say what ElasticMQ does with an old receipt handle and what the SQS documentation says
- [ ] You can give the trade-off between a long timeout and a heartbeat

---

## Task 6: Make the Job Idempotent (20 min)

**Story:** *The heartbeat stopped the slow-job duplicates. Then a producer retried a send after a
network timeout, and five customers got two invoices again. SQS standard queues promise at-least-once
delivery: you will see the same job twice sooner or later. Make running it twice harmless. Fix
`InvoiceEmailJob`.*

**Before you code:** `./demo --scenario duplicates`.

**Acceptance Criteria** (`./check 6`)
- [ ] The same job delivered twice, one after the other: 1 e-mail; the second delivery is skipped
      and its message deleted — `IdempotentJobIT.aSecondDeliveryIsSkipped`
- [ ] Two workers get the two copies at the same moment: 1 e-mail
      — `IdempotentJobIT.twoCopiesAtTheSameMomentSendOnce`
- [ ] A crash releases the claim: jobs that crash once are still sent on the retry, with exactly one
      `processed_job` row each — `IdempotentJobIT.aCrashReleasesTheClaim`
- [ ] 20 jobs, 4 sent twice, 3 workers: 20 e-mails, 4 skipped, 24 messages deleted
      — `IdempotentJobIT.duplicatesUnderLoadSendOnce`
- [ ] `./demo --scenario duplicates` prints `RESULT: OK`
- [ ] `./check 2` and `./check 4` still pass

**Hints:**
- The `processed_job` table already exists (see `schema.sql`). Its primary key is the job id
- "Select, and insert if absent" is two statements. Two workers can both pass the select.
  Postgres can check and insert in one: `insert ... on conflict do nothing`, then look at the row count
- If you claim the job and then crash, the retry must still be able to do the job. What undoes an
  insert when something fails?
- A skipped job is a success: its message must be deleted

---

## Task 7: Long Polling and Batches (20 min)

**Story:** *The SQS bill arrives. Most of it is `ReceiveMessage` calls that returned nothing. And
every message costs a receive and a delete of its own. Change `WorkerSettings.defaults()` and
`InvoiceWorker` so an idle worker waits instead of spinning, and a busy worker takes and deletes
messages ten at a time.*

**Before you code:** `./demo --scenario polling` and `./demo --scenario batch`. Write down the
receive and delete counts.

**Acceptance Criteria** (`./check 7`)
- [ ] Every receive asks SQS to wait up to 20 seconds (`WaitTimeSeconds=20`)
      — `PollingAndBatchesIT.theWorkerUsesLongPolling`
- [ ] A job sent while the worker waits on an empty queue is returned by that same receive
      — `PollingAndBatchesIT.aWaitingReceiveGetsTheNextJob`
- [ ] One receive returns up to 10 messages — `PollingAndBatchesIT.oneReceiveTakesTen`
- [ ] Finished jobs are deleted with one `DeleteMessageBatch` call
      — `PollingAndBatchesIT.oneDeleteCallForTheBatch`
- [ ] In a batch of 10 where 2 jobs crash, only those 2 come back
      — `PollingAndBatchesIT.aCrashInABatchDoesNotDeleteIt`
- [ ] `./check` prints 23 passes and no failures

**Hints:**
- 20 is the most SQS allows for `WaitTimeSeconds`, and 10 for `MaxNumberOfMessages`
- `DeleteMessageBatch` takes up to 10 entries, each with an id you choose and a receipt handle
- A batch call returns HTTP 200 even when some entries failed. Look at `failed()` in the response
- Messages that wait in your batch for their turn are in flight too. Is the heartbeat still covering
  them?

**Then compare.** Run each scenario once more and fill in a table: `RESULT`, receive calls, empty
receives, delete calls. Then run the same scenarios in `solution/` with `--wait 0` and compare.

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is the visibility timeout? (The time a received message stays hidden from every other
  receive. It starts when the message is received. If the consumer deletes the message in that
  time, it is gone. If not, it becomes visible again and the next receive gets it. The default is
  30 seconds, the maximum 12 hours.)
- When should a consumer delete a message? (After the work has succeeded, never before. Delete first
  gives at-most-once: a crash loses the job. Delete after gives at-least-once: a crash means a retry,
  and the consumer must cope with seeing a job twice.)
- What happens when processing takes longer than the visibility timeout? (The message becomes
  visible while the first consumer is still working, a second consumer receives it, and the work
  runs twice. The first consumer's delete then uses an old receipt handle.)
- How do you fix that? (Set the timeout above the longest processing time, or keep it short and
  extend it with `ChangeMessageVisibility` while working, a heartbeat. And make the processing
  idempotent anyway.)
- What is a receipt handle? (An id for one receive of a message, not for the message. Every receive
  gives a new one. You need it to delete the message or change its visibility. The message id stays
  the same across receives.)
- What happens if you delete with an old receipt handle? (The SQS documentation says the request
  succeeds but the message might not be deleted. ElasticMQ refuses it with `ReceiptHandleIsInvalid`.
  Either way you cannot use the delete to find out whether you still own the message.)
- What does at-least-once delivery mean for your code? (Every message will be delivered, and some
  will be delivered more than once, even if your consumer is perfect. Processing has to be
  idempotent: a unique key, a processed-messages table, or an operation that is naturally safe to
  repeat. FIFO queues add deduplication on the send side, but the consumer can still see a message
  twice after a crash.)
- Why `insert ... on conflict do nothing` and not "select, then insert"? (Two consumers can both run
  the select before either inserts, and both send. The unique key makes the database decide, in one
  statement. Inside the job's transaction, so a crash rolls the claim back.)
- What is a poison message, and what do you do with it? (A message that fails every time. Without a
  limit it comes back forever. A redrive policy with `maxReceiveCount` moves it to a dead-letter
  queue after that many receives, where someone can look at it.)
- Short polling or long polling? (Long polling: `WaitTimeSeconds` 1 to 20. The receive waits until
  a message arrives or the time is up, so an idle consumer makes about three calls a minute instead
  of hundreds a second. Short polling also only asks a sample of SQS servers, so it can come back
  empty while messages are waiting.)
- Why does SQS charge for empty receives? (Every API call is a request, and requests are what SQS
  bills. A busy loop of short polls on an empty queue is a bill for nothing.)
- You receive 10 messages and 2 fail. What do you delete? (The 8 that succeeded, with one
  `DeleteMessageBatch`. Check `failed()` in its response. The 2 failures are left alone and come back
  after the visibility timeout. Deleting the whole batch loses them; deleting none runs the 8 again.)
- What would `@SqsListener` do for you? (Spring Cloud AWS runs the receive loop with long polling,
  deletes the message when the listener method returns normally, and leaves it when the method
  throws. The trade-offs in this project stay yours: the visibility timeout, idempotency, the
  dead-letter queue.)

## Tips for Interviewers

- The most common wrong answer is "SQS locks the message while I process it". Ask what happens at
  second 31 of a 30-second timeout. A candidate who says "it gets redelivered" understands it.
- Ask the candidate to predict `./demo --scenario slow` after Task 2 and before Task 4. A strong
  candidate predicts a duplicate and a refused delete.
- In Task 4, watch whether the heartbeat stops when a job crashes. One that keeps extending a crashed
  message turns a retry into a message stuck in flight.
- In Task 6, watch for "select, then insert". It passes a slow, sequential test and fails the
  concurrent one. Ask what happens if two workers run the select at the same moment.
- In Task 7, ask what happens to messages 2 to 10 of a batch while message 1 is being processed.
  Their visibility timeout is running too. It separates people who have run SQS consumers from
  people who have read about them.
- For senior candidates: "Your consumer is idempotent. Do you still need the heartbeat?" (Yes.
  Without it every slow job is redelivered while it runs, and the second worker either waits on the
  claim or repeats work: wasted workers and wasted calls. And an e-mail can leave before the claim
  commits. Idempotency makes duplicates harmless; it does not make them free.)
