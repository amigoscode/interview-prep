# Guided Tasks — SQS Visibility Timeout

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Timings, worker names and which worker gets which job will differ on your machine. The counts and
the `RESULT` line should match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See the Jobs Go Missing

No code in this task. You are collecting evidence, and learning the words.

### Run it

```bash
./demo
```

```
Scenario: crash | jobs: 20 | workers: 3 | visibility timeout: 2 s
Will crash on their first attempt: INV-0006, INV-0012, INV-0018
Sent 20 messages to the queue "invoice-emails-20261211-002241". Starting the workers.

  00:22:42.154  worker-2 CRASHED while working on INV-0006
  00:22:42.287  worker-3 CRASHED while working on INV-0012
  00:22:42.415  worker-2 CRASHED while working on INV-0018

Jobs that did not simply run once (from the job_run table):
  job       worker    receive count  outcome            started    took
  INV-0006  worker-2              1  CRASHED            +    77 ms     61 ms
  INV-0012  worker-3              1  CRASHED            +   211 ms     61 ms
  INV-0018  worker-2              1  CRASHED            +   340 ms     60 ms

Jobs:                       20 (20 messages sent)
Messages received:          20
Messages deleted:           20
Runs that crashed:          3
Runs that sent an e-mail:   17
Jobs done:                  17
Queue now:                  0 visible, 0 in flight, 0 delayed
SQS calls:                  DeleteMessage 20, ReceiveMessage 904 (884 empty), SendMessage 20

RESULT: LOST. 20 jobs sent, 17 done, 3 gone from the queue.
```

20 messages sent, 20 deleted, 17 jobs done. Three customers will never get their invoice, and the
queue is empty, so nothing will ever retry them. No error says "lost": the crash was logged, but
nothing connects it to a missing e-mail.

### The words you need

You know Spring Boot; here is the SQS part, in the order a message lives through it.

- **Queue**: a list of messages kept by SQS. Producers send to it, consumers (here: workers) take
  from it. Several workers can poll the same queue; that is how you scale them.
- **Message**: one job. Here the body is just the job id, `INV-0006`.
- **Receive** (`ReceiveMessage`): asks the queue for up to N messages. It does **not** remove them.
  It hides them.
- **In flight**: a message that has been received and not deleted yet. SQS counts these in the
  queue attribute `ApproximateNumberOfMessagesNotVisible`. Waiting messages are
  `ApproximateNumberOfMessages`.
- **Visibility timeout**: how long a received message stays hidden. This queue uses 2 seconds (the
  SQS default is 30). If nobody deletes the message in that time, it becomes visible again and the
  next receive gets it.
- **Delete** (`DeleteMessage`): the only thing that removes a message for good. It is how a consumer
  says "done".
- **Receipt handle**: the delete does not name the message, it names one receive of it. Every
  receive returns a new receipt handle, and you delete with it.
- **Receive count** (`ApproximateReceiveCount`): how many times the message has been received. 1 the
  first time, 2 after it came back once.

### Find it in the code

Open `InvoiceWorker`:

```java
private void handle(Message message) {
    // Take the job off the queue so no other worker picks it up, then do it.
    delete(message);
    process(message);
}
```

The comment sounds sensible, but a receive already hides the message from other workers. The delete
adds one thing only: it throws away the queue's copy before the job is done.

```bash
./demo --verbose
```

```
  01:00:50.465  worker-3 deleted INV-0006
  01:00:50.466  worker-3 starts INV-0006
  01:00:50.529  worker-3 CRASHED while working on INV-0006
```

After the first line, the only copy of INV-0006 is in the memory of worker-3. One line later it
crashes. This is **at-most-once** processing: every job runs once or not at all.

(The "SQS calls" line says 904 receives for 20 jobs, 884 of them empty. Keep that for Task 7.)

### Check

```bash
./check 1
```

4 of 4 pass. These tests talk to the queue directly, not through the worker. Read `SqsRulesIT`: each test is a
few lines and shows one rule. They pass from the start and stay green: they are the rules your
worker has to play by.

---

## Task 2: Delete Only After Success

**The idea:** a receive already hides the message. Leave it in the queue while you work. If you
finish, delete it. If you crash, do nothing: SQS brings it back when the visibility timeout ends.

### Before

```bash
./check 2
```

0 of 4 pass.

### The fix

In `InvoiceWorker`, change `handle`:

```java
private void handle(Message message) {
    // Do the job first. Delete the message only when the job has succeeded.
    if (process(message)) {
        delete(message);
    }
}
```

`process` returns `false` when the worker crashed half way. Then nothing is deleted, and the message
stays in flight until its visibility timeout runs out.

### After

```bash
./demo
```

```
  00:24:00.198  worker-3 received INV-0006 again (receive count 2)
  00:24:00.327  worker-1 received INV-0012 again (receive count 2)
  00:24:00.451  worker-3 received INV-0018 again (receive count 2)

Jobs that did not simply run once (from the job_run table):
  job       worker    receive count  outcome            started    took
  INV-0006  worker-1              1  CRASHED            +    74 ms     55 ms
  INV-0006  worker-3              2  SENT               +  2077 ms     56 ms
  INV-0012  worker-3              1  CRASHED            +   203 ms     56 ms
  INV-0012  worker-1              2  SENT               +  2205 ms     55 ms
  INV-0018  worker-1              1  CRASHED            +   329 ms     59 ms
  INV-0018  worker-3              2  SENT               +  2328 ms     58 ms

Jobs:                       20 (20 messages sent)
Messages received:          23
Messages deleted:           20
Runs that crashed:          3
Runs that sent an e-mail:   20
Jobs done:                  20

RESULT: OK. 20 jobs, 20 runs. Every customer got exactly one e-mail.
```

23 messages received for 20 jobs: the 3 crashed ones were received twice. Each second attempt
started about 2 seconds after the first: the visibility timeout. Nobody wrote retry code. The
queue is the retry.

```bash
./check 2
```

4 of 4 pass.

### What changed

You moved from **at-most-once** to **at-least-once**: a crash means the job runs again. The price:
from now on a job can run twice. Tasks 4 and 6 are about that.

---

## Task 3: Inspect the Retry

### Step 1: who decided when to retry?

In the history above, INV-0006 crashed at +74 ms and ran again at +2077 ms. The worker did not
decide that. SQS did: the message was hidden for the 2 second visibility timeout, counted from the
receive, and then handed to whichever worker asked next. It happened to be a different worker. It
does not matter which one: any instance can do any job.

### Step 2: watch it wait

Two terminals, both in `start/`.

Terminal 1:

```bash
./demo --pause
```

`--pause` gives the queue a 15 second visibility timeout. Terminal 2, within 10 seconds:

```bash
./inspect
```

```
QUEUE "invoice-emails-20261211-002427", the latest ./demo run (GetQueueAttributes)
  ApproximateNumberOfMessages               0   visible: waiting to be received
  ApproximateNumberOfMessagesNotVisible     3   in flight: received, not deleted yet
  ApproximateNumberOfMessagesDelayed        0   delayed: sent with a delay that has not passed
  VisibilityTimeout                        15   seconds a received message stays hidden
  ReceiveMessageWaitTimeSeconds             0   seconds a receive waits by default (long polling)

BEING WORKED ON RIGHT NOW (job_run rows with no outcome yet)
  none

CRASHED, WAITING FOR THE VISIBILITY TIMEOUT TO BRING THEM BACK
  job       crashed_on  receive_count  crashed_ms_ago
  --------  ----------  -------------  --------------
  INV-0006  worker-3    1              9135
  INV-0012  worker-1    1              9007
  INV-0018  worker-3    1              8879
```

Read it from the top:

- **0 visible, 3 not visible.** Every other job is done and deleted. The 3 crashed messages are
  still in the queue, but in flight: received by a worker that no longer exists. No worker can see
  them, so no worker can take them.
- They crashed 9 seconds ago with receive count 1. In about 6 more seconds they come back.
- `ApproximateNumberOfMessagesDelayed` is for messages sent with a delay (`DelaySeconds`). Not used
  here; it is the third place a message can be.

Back in terminal 1, about 15 seconds after the crashes:

```
  00:24:42.308  worker-2 received INV-0006 again (receive count 2)
  00:24:42.434  worker-2 received INV-0012 again (receive count 2)
  00:24:42.560  worker-2 received INV-0018 again (receive count 2)
```

### Step 3: what the idle workers were doing

The summary of that run said `ReceiveMessage 42243 (42220 empty)`: 42,220 empty receives in 16
seconds. The workers asked "anything for me?" thousands of times a
second while the 3 messages were hidden. Task 7 fixes that.

### Step 4: the job that always crashes

`DeleteAfterSuccessIT.aPoisonMessageKeepsComingBack` runs a job that crashes every time. With
delete-after-success it is never deleted, so it comes back every 2 seconds: 43,200 times a day,
each one a crash and a receive. This is a **poison message**.

The SQS answer is a **dead-letter queue**: a second queue, and a redrive policy on the first one with
`maxReceiveCount`, say 5. After the fifth receive SQS moves the message to the dead-letter queue
instead of handing it out again. Someone looks at it there. (Not built here: one topic at a time.)

### What to take away

A receive hides; only a delete removes. Not deleting is how you ask for a retry: SQS retries after
the visibility timeout, which is now your retry delay, and the receive count goes up by one. A
message that always fails needs a limit: `maxReceiveCount` and a dead-letter queue.

---

## Task 4: Keep a Slow Job Hidden With a Heartbeat

### See the new problem first

```bash
./demo --scenario slow
```

```
Will take 3500 ms on their first attempt: INV-0010, INV-0020
Sent 20 messages to the queue "invoice-emails-20261211-002459". Starting the workers.

  00:25:01.747  worker-3 received INV-0010 again (receive count 2)
  00:25:02.019  worker-3 received INV-0020 again (receive count 2)
  00:25:03.280  worker-1 could not delete INV-0010: ReceiptHandleIsInvalid
  00:25:03.526  worker-2 could not delete INV-0020: ReceiptHandleIsInvalid

Jobs that did not simply run once (from the job_run table):
  job       worker    receive count  outcome            started    took
  INV-0010  worker-1              1  SENT               +   210 ms   3507 ms
  INV-0010  worker-3              2  SENT               +  2212 ms     61 ms
  INV-0020  worker-2              1  SENT               +   475 ms   3506 ms
  INV-0020  worker-3              2  SENT               +  2482 ms     62 ms

Messages deleted:           20 (2 more refused: receipt handle no longer valid)
Runs that sent an e-mail:   22

RESULT: DUPLICATE. 20 jobs, 22 runs. 2 customers got the same invoice more than once.
```

INV-0010, second by second:

| Time | worker-1 | worker-3 | The message |
|---|---|---|---|
| +0.2 s | receives it (receive count 1), starts rendering | | in flight, hidden until +2.2 s |
| +2.2 s | still rendering | receives it (receive count 2) | the timeout ran out, so it was visible again |
| +2.3 s | still rendering | sends the e-mail, deletes the message | deleted |
| +3.7 s | sends the e-mail **again**, tries to delete | | already gone |

The visibility timeout is a **lease**, not a lock. Nothing told SQS that worker-1 was still busy, so
when the 2 seconds were up SQS assumed it had died, exactly as it did for the crashes in Task 2.

Before you fix it, try the obvious fix:

```bash
./demo --scenario slow --visibility-timeout 10
```

```
RESULT: OK. 20 jobs, 20 runs. Every customer got exactly one e-mail.
```

A timeout longer than the slowest job works. The cost: in Task 2's crash scenario a crashed job now
waits 10 seconds before its retry. And "the slowest job" is a guess. One very large invoice, one slow
day for the PDF library, and you are back to duplicates.

### The idea

Keep the short timeout, and while a worker is busy with a message, keep pushing that message's
timeout forward. `ChangeMessageVisibility(receiptHandle, 2)` means "hide this message for 2 more
seconds, counted from now". Call it every two thirds of a second and the message never becomes
visible while you work. If the worker dies, the calls stop, and the message comes back within 2
seconds, as before. This is a **heartbeat**.

### Step 1: the heartbeat

Create `worker/VisibilityHeartbeat.java` in the package `com.amigoscode.sqsvisibility.worker`. It
needs `java.util.List`, `Map`, `java.util.concurrent.ConcurrentHashMap`, `Executors`,
`ScheduledExecutorService`, `TimeUnit`, SLF4J's `Logger` and `LoggerFactory`, and `SqsClient`,
`Message` and `SqsException` from the AWS SDK.

```java
/** Extends the visibility timeout of the messages a worker is busy with, until it is closed. */
public final class VisibilityHeartbeat implements AutoCloseable {

    private static final Logger log = LoggerFactory.getLogger(VisibilityHeartbeat.class);

    private final SqsClient sqs;
    private final String queueUrl;
    private final int visibilityTimeoutSeconds;
    private final Map<String, Message> beingWorkedOn = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer =
            Executors.newSingleThreadScheduledExecutor(Thread.ofVirtual().name("heartbeat").factory());

    private VisibilityHeartbeat(SqsClient sqs, String queueUrl, int visibilityTimeoutSeconds, List<Message> messages) {
        this.sqs = sqs;
        this.queueUrl = queueUrl;
        this.visibilityTimeoutSeconds = visibilityTimeoutSeconds;
        messages.forEach(message -> beingWorkedOn.put(message.messageId(), message));
    }

    public static VisibilityHeartbeat start(SqsClient sqs, String queueUrl, int visibilityTimeoutSeconds,
                                            List<Message> messages) {
        VisibilityHeartbeat heartbeat = new VisibilityHeartbeat(sqs, queueUrl, visibilityTimeoutSeconds, messages);
        long everyMillis = Math.max(200, visibilityTimeoutSeconds * 1000L / 3);
        heartbeat.timer.scheduleWithFixedDelay(heartbeat::beat, everyMillis, everyMillis, TimeUnit.MILLISECONDS);
        return heartbeat;
    }

    /** Stop extending this message: its job crashed, so let it come back after the visibility timeout. */
    public void stop(Message message) {
        beingWorkedOn.remove(message.messageId());
    }

    private void beat() {
        for (Message message : beingWorkedOn.values()) {
            try {
                sqs.changeMessageVisibility(b -> b
                        .queueUrl(queueUrl)
                        .receiptHandle(message.receiptHandle())
                        .visibilityTimeout(visibilityTimeoutSeconds));
            } catch (SqsException e) {
                // Too late: the timeout had already run out and someone else received it.
                log.info("could not extend {}: {}", message.body(), e.awsErrorDetails().errorCode());
                beingWorkedOn.remove(message.messageId());
            } catch (RuntimeException e) {
                log.info("could not extend {}: {}", message.body(), e.getMessage());
            }
        }
    }

    @Override
    public void close() {
        timer.shutdown(); // no more beats; one that is running finishes first
        try {
            timer.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
```

Three decisions in there:

- **Every third of the timeout** (666 ms for 2 seconds), so one slow call still leaves two more
  chances. **To the full timeout**, counted from the call, so a message is never hidden for more
  than 2 seconds after the worker's last sign of life.
- **A list of messages.** A receive can return up to 10 (Task 7). Messages waiting in your hand for
  their turn are in flight too, and their clock is running.
- **`stop(message)`.** When a job crashes, its message must stop being extended, or it stays hidden
  for as long as the rest of the batch takes.

### Step 2: use it in the worker

In `InvoiceWorker.pollOnce`, keep the receive and replace the rest of the method, from
`stats.received(...)` on. Then delete `handle`:

```java
    stats.received(messages.size());
    if (messages.isEmpty()) {
        return 0;
    }

    List<Message> succeeded = new ArrayList<>();
    try (VisibilityHeartbeat heartbeat =
                 VisibilityHeartbeat.start(sqs, queue.url(), queue.visibilityTimeoutSeconds(), messages)) {
        for (Message message : messages) {
            if (process(message)) {
                succeeded.add(message);
            } else {
                heartbeat.stop(message);
            }
        }
    }
    for (Message message : succeeded) {
        delete(message);
    }
    return messages.size();
}
```

Import `java.util.ArrayList`.

The heartbeat starts as soon as the messages arrive and is closed when the last job is done, just
before the deletes. Task 2's rule still holds: only messages whose job succeeded are deleted.

### After

```bash
./demo --scenario slow
```

```
Every job ran once and sent its e-mail.
...
SQS calls:                  ChangeMessageVisibility 9, DeleteMessage 20, ReceiveMessage 673 (653 empty), SendMessage 20

RESULT: OK. 20 jobs, 20 runs. Every customer got exactly one e-mail.
```

Same 2 second timeout, same 3.5 second jobs, no duplicate. 9 `ChangeMessageVisibility` calls kept
the two slow jobs hidden.

```bash
./check 4
./check 2
```

4 of 4 pass for each: the crashes still come back.

---

## Task 5: Inspect the Duplicate and the Stale Receipt Handle

### Step 1: why the delete was refused

Back to the run before the heartbeat. worker-1 received INV-0010 with receipt handle A. At +2.2 s
worker-3 received it again and got receipt handle B. A receipt handle identifies **one receive**,
not the message, and only the newest one is valid. worker-3 deleted with B. When worker-1 finished
and tried to delete with A, ElasticMQ answered `ReceiptHandleIsInvalid`.

`SqsRulesIT.anOldReceiptHandleCannotDelete` pins this down: the old handle is refused, and the
message stays in flight.

### Step 2: what real SQS does

The `DeleteMessage` page of the SQS API reference says:

> When you want to delete a message using the `DeleteMessage` action, you must use the
> `ReceiptHandle` from the most recent time you received the message. If you use an old
> `ReceiptHandle`, the request will succeed, but the message might not be deleted.

So on real SQS worker-1 would not even get an error: the delete may "succeed" and leave the
message in the queue. That is the difference that matters most between ElasticMQ and SQS. Either
way the e-mail has already gone out twice: a delete cannot tell you whether you still own a
message, and a refused delete cannot take an e-mail back.

There is a worse case hiding here. If a job **always** takes longer than the visibility timeout,
every delete uses a stale handle, and the message is never deleted. It runs again and again, every
2 seconds, for ever. The demo's slow jobs are only slow on their first attempt, so it ends.

### Step 3: watch the heartbeat hold

Terminal 1:

```bash
./demo --scenario slow --pause
```

`--pause` sets a 15 second visibility timeout and makes the slow jobs take 20 seconds. Terminal 2:

```bash
./inspect --watch
```

```
QUEUE "invoice-emails-20261211-005351", the latest ./demo run (GetQueueAttributes)
  ApproximateNumberOfMessagesNotVisible     2   in flight: received, not deleted yet
  VisibilityTimeout                        15   seconds a received message stays hidden

BEING WORKED ON RIGHT NOW (job_run rows with no outcome yet)
  job       worker    receive_count  running_ms
  --------  --------  -------------  ----------
  INV-0010  worker-1  1              13837
  INV-0020  worker-2  1              13554
```

Keep watching. `running_ms` goes past 15000, the receive count stays at 1, and the messages stay in
flight. Without the heartbeat they would have come back at 15 seconds.

### Step 4: the three fixes, compared

| | Bigger timeout | Heartbeat | Idempotent job only |
|---|---|---|---|
| Slow job runs twice | No, if you guessed the timeout right | No | Yes, but the second run sends nothing |
| A crash is retried after | The long timeout | The short timeout | The short timeout |
| Extra SQS calls | None | One per message every third of the timeout | None |
| Extra code | None | A scheduled task | A unique key and a transaction |
| Fails when | A job is slower than your guess | The worker is alive but stuck (it keeps extending a job that will never finish) | Never, but every duplicate costs a worker's time |

The answer in production is usually a timeout sized to the normal job, a heartbeat for the long
tail, and an idempotent job for everything else. The next task is the last part.

---

## Task 6: Make the Job Idempotent

**The idea:** you cannot stop SQS from delivering a job twice. A producer retries a send after a
timeout. A worker sends the e-mail and crashes before the delete. And a standard queue may deliver
a copy twice even when everybody does everything right: SQS documents its standard queues as
**at-least-once delivery**. So make running a job twice harmless: **idempotent**.

### Before

```bash
./demo --scenario duplicates
```

```
Jobs that did not simply run once (from the job_run table):
  job       worker    receive count  outcome            started    took
  INV-0005  worker-3              1  SENT               +    77 ms     60 ms
  INV-0005  worker-2              1  SENT               +    78 ms     62 ms
  INV-0010  worker-3              1  SENT               +   239 ms     64 ms
  INV-0010  worker-1              1  SENT               +   247 ms     58 ms
  ...
RESULT: DUPLICATE. 20 jobs, 24 runs. 4 customers got the same invoice more than once.
```

Every job ran once per message: receive count 1 every time. The heartbeat cannot help: these are two
different messages with the same job in them, and two workers ran them at the same millisecond.

### Step 1: record what has been done

`schema.sql` already has the table `processed_job`, with `job_id` as its primary key. Create `job/ProcessedJobs.java`:

```java
package com.amigoscode.sqsvisibility.job;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/** The processed_job table: one row per job that has been done. The idempotency check. */
@Component
public class ProcessedJobs {

    private final JdbcTemplate jdbc;

    public ProcessedJobs(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** Claims the job for this worker. Returns false if it was already done. */
    public boolean claim(String jobId, String worker) {
        return jdbc.update("insert into processed_job (job_id, worker) values (?, ?) on conflict (job_id) do nothing",
                jobId, worker) == 1;
    }
}
```

One statement checks and claims. 1 row inserted: the job is yours. 0 rows: it was already done.

### Step 2: claim before you send, in one transaction

In `InvoiceEmailJob`, add a `ProcessedJobs processedJobs` field and constructor parameter, then
replace `run`:

```java
@Transactional
public Outcome run(JobDelivery delivery) {
    long runId = runs.started(delivery);
    try {
        if (!processedJobs.claim(delivery.jobId(), delivery.worker())) {
            runs.finished(runId, Outcome.SKIPPED_DUPLICATE);
            return Outcome.SKIPPED_DUPLICATE;
        }
        renderer.render(delivery);
        runs.finished(runId, Outcome.SENT);
        return Outcome.SENT;
    } catch (RuntimeException e) {
        runs.finished(runId, Outcome.CRASHED);
        throw e;
    }
}
```

Import `org.springframework.transaction.annotation.Transactional`.

Why each piece is there:

- **`on conflict do nothing`, not "select, then insert".** Two workers holding the two copies can
  both run a select, both see nothing, and both send. With one insert the database decides. If the
  other worker has inserted the same `job_id` and not committed yet, this insert **waits** for it.
  When that transaction commits, this insert does nothing and returns 0.
- **`@Transactional`.** The claim is committed together with the job. If rendering crashes, the
  transaction rolls back and the claim is gone, so the retry can claim the job again. Without the
  transaction, a crash after the claim would turn into a job that is "done" and never sent: Task 1's
  bug, back again.
- **A skip is a success.** `run` returns normally, so the worker deletes the duplicate message. If it
  threw, the duplicate would come back for ever.
- `JobRuns` writes in its own transaction (`REQUIRES_NEW`), so the run log survives a rollback.
  That is why `./inspect` can still show crashed runs.

### After

```bash
./demo --scenario duplicates
```

```
Jobs that did not simply run once (from the job_run table):
  job       worker    receive count  outcome            started    took
  INV-0005  worker-1              1  SKIPPED_DUPLICATE  +   100 ms     65 ms
  INV-0005  worker-2              1  SENT               +   101 ms     57 ms
  INV-0010  worker-2              1  SENT               +   295 ms     66 ms
  INV-0010  worker-1              1  SKIPPED_DUPLICATE  +   304 ms     70 ms
  ...
Messages deleted:           24
Runs skipped (already done): 4

RESULT: OK. 20 jobs, 20 runs. Every customer got exactly one e-mail.
```

Look at INV-0005: worker-1 started at +100 ms, worker-2 one millisecond later. worker-1's run "took"
65 ms to skip: it was waiting for worker-2's transaction, inside the insert.

```bash
./check 6
```

4 of 4 pass.

### The gap that is left

The e-mail goes out inside the transaction, before the commit. If the worker dies after sending and
before committing, the claim rolls back and the retry sends again. No database can close that gap,
because the mail server is not in the transaction. Real mail and payment APIs accept an
idempotency key for exactly this reason: you would pass the job id. "Exactly once" between two
systems is at-least-once plus a key both sides check. The junior/mid project
[Idempotency](../../junior-mid/09-idempotency/) does the same for HTTP requests, and
[Constraints and races](../../junior-mid/11-constraints-and-races/) shows why the unique key, not
a select, has to make the decision.

---

## Task 7: Long Polling and Batches

### Before

```bash
./demo --scenario polling
```

```
ReceiveMessage calls:       1751
  that returned a job:      5
  that came back empty:     1746
Receive calls per second:   340.7

RESULT: WASTEFUL. 5 jobs, 1751 receive calls, 1746 of them empty. On real SQS every one is a billed request.
```

`WorkerSettings.defaults()` says `waitTimeSeconds = 0`. That is **short polling**: if the queue is
empty, SQS answers "nothing" at once, and the worker loop asks again. One idle worker made 340
receive calls a second.

```bash
./demo --scenario batch
```

```
SQS calls:                  DeleteMessage 20, ReceiveMessage 430 (407 empty), SendMessage 20
```

One `DeleteMessage` per job, and `maxMessages = 1`, so one receive per job too.

### Step 1: long polling and bigger batches

In `WorkerSettings`:

```java
public static WorkerSettings defaults() {
    return new WorkerSettings(10, 20);
}
```

- `WaitTimeSeconds = 20` is **long polling**: on an empty queue the receive waits until a message
  arrives or 20 seconds pass. 20 is the maximum. An idle worker now makes 3 calls a minute.
- `MaxNumberOfMessages = 10`: one receive takes up to 10 messages. 10 is the maximum.

(The queue attribute `ReceiveMessageWaitTimeSeconds` is a default wait; the request's value wins.)

### Step 2: delete in one call, only what succeeded

In `InvoiceWorker`, replace the delete loop at the end of `pollOnce`:

```java
    deleteAll(succeeded);
    return messages.size();
}
```

and replace the `delete` method with:

```java
/** Deletes the messages whose jobs succeeded, up to 10 in one DeleteMessageBatch call. */
private void deleteAll(List<Message> messages) {
    if (messages.isEmpty()) {
        return;
    }
    List<DeleteMessageBatchRequestEntry> entries = new ArrayList<>();
    for (int i = 0; i < messages.size(); i++) {
        entries.add(DeleteMessageBatchRequestEntry.builder()
                .id(String.valueOf(i))
                .receiptHandle(messages.get(i).receiptHandle())
                .build());
    }
    DeleteMessageBatchResponse response = sqs.deleteMessageBatch(b -> b.queueUrl(queue.url()).entries(entries));
    // A batch call can half succeed: HTTP 200, with the entries that failed listed in failed().
    stats.deleted.addAndGet(response.successful().size());
    log.debug("{} deleted {} message(s) in one DeleteMessageBatch call", name, response.successful().size());
    for (BatchResultErrorEntry failure : response.failed()) {
        stats.deleteFailures.incrementAndGet();
        Message message = messages.get(Integer.parseInt(failure.id()));
        log.info("{} could not delete {}: {}", name, message.body(), failure.code());
    }
}
```

Imports: `software.amazon.awssdk.services.sqs.model.BatchResultErrorEntry`,
`DeleteMessageBatchRequestEntry` and `DeleteMessageBatchResponse` from the same package. Remove the
now unused `ReceiptHandleIsInvalidException` import.

Three things to notice:

- **Only `succeeded` goes in the batch.** A crashed job in a batch of 10 must not take the other 9
  down with it (delete none, and 9 jobs run again), and must not be deleted with them (delete all,
  and it is lost: Task 1 again).
- **`failed()`.** A batch call returns HTTP 200 even when some entries failed, for example with
  `ReceiptHandleIsInvalid`. Nothing throws. If you do not read `failed()`, you never find out.
- **The `id` is yours.** It only matches each result to its entry. The index into the list is enough.

This is also where Task 4's heartbeat pays off a second time. With 10 messages in one hand, the
tenth waits for the other nine. Its visibility timeout runs the whole time. The heartbeat extends
every message that has not finished, and the succeeded ones until the batch delete.

### After

```bash
./demo --scenario polling
```

```
ReceiveMessage calls:       5
  that returned a job:      5
  that came back empty:     0
Receive calls per second:   1.0

RESULT: OK. 5 jobs, 5 receive calls, 0 empty.
```

Each receive waited until the next job arrived, and returned it at once. Long polling is not
slower: a message is returned as soon as it lands.

```bash
./demo --scenario batch
```

```
Messages received:          23
Messages deleted:           20
Runs that crashed:          3
SQS calls:                  DeleteMessageBatch 4, ReceiveMessage 4 (0 empty), SendMessage 20

RESULT: OK. 20 jobs, 20 runs. Every customer got exactly one e-mail.
```

From 430 receives and 20 deletes to 4 receives and 4 batch deletes. The 3 crashed jobs still came
back, and nothing else did.

```bash
./check 7
./check
```

`./check` should now print 23 passes and no failures.

### Three more things

**Real SQS.** ElasticMQ is one server, so a short poll sees every message. Real SQS spreads a queue
over many servers, and a short poll asks only a sample of them: it can come back empty, or with
fewer than 10 messages, while messages are waiting. Long polling asks all of them, so on real SQS it
is cheaper **and** finds messages sooner.

**Stopping a worker.** A worker stopped in the middle of a long poll leaves that receive waiting on
the server for up to 20 seconds. A message that arrives then is handed to the dead request and stays
in flight for a whole visibility timeout. Let the last poll finish. (That is why `./demo` makes a
new queue on every run.)

**`@SqsListener`.** In production you would probably use Spring Cloud AWS (4.2.2 supports Spring
Boot 4.0) and write `@SqsListener("invoice-emails") void on(String jobId) { ... }`. It runs the
receive loop with long polling and batches, deletes the message when the method returns normally,
and leaves it when the method throws: Tasks 2 and 7. It cannot choose the visibility timeout, make
your job idempotent or set up the dead-letter queue for you. Those were Tasks 3 to 6, and they are
what interviewers ask about.

### Compare everything

Numbers from one run on a laptop. Yours will differ, the shape will not.

| Code | `crash` | `slow` | `duplicates` | `polling` receives (empty) |
|---|---|---|---|---|
| Task 1: delete first | LOST, 17 of 20 done | OK, 20 runs | DUPLICATE, 24 runs | 1,751 (1,746) |
| Task 2: delete after success | OK, 23 messages received | DUPLICATE, 22 runs | DUPLICATE, 24 runs | about the same |
| Task 4: + heartbeat | OK | OK, 9 extensions | DUPLICATE, 24 runs | about the same |
| Task 6: + idempotent job | OK | OK | OK, 4 skipped | about the same |
| Task 7: + long polling, batches | OK, 4 receives | OK | OK | 5 (0) |

Look at the `slow` column of the first row: the broken worker never runs a slow job twice. Delete
first trades duplicates for losses. Every correct design on SQS accepts duplicates and makes them
harmless.

### How to say it in an interview

> "A receive in SQS does not remove a message, it hides it for the visibility timeout. I delete
> only after the work has succeeded, so a crash means the message comes back and is retried: that
> is at-least-once processing. Because of that, and because standard queues can deliver twice
> anyway, the handler is idempotent: I record the message's business key with a unique constraint
> in the same transaction as the work. If processing can take longer than the timeout, I extend it
> with ChangeMessageVisibility while I work. I receive with long polling, 20 seconds, up to 10
> messages, delete the successful ones with DeleteMessageBatch and check its failed entries. And a
> redrive policy sends messages that keep failing to a dead-letter queue."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
