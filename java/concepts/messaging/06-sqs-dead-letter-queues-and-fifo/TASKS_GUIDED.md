# Guided Tasks — SQS Dead-Letter Queues and FIFO

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Times, queue names and which worker gets which message will differ on your machine. The counts and
the `RESULT` lines should match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See the Poison Message

No code in this task. You are collecting evidence, and learning the words.

### Run it

```bash
./demo
```

```
Scenario: poison | queue: standard | events: 20 | workers: 3 | visibility timeout: 1 s
Two of the 20 events always fail: EVT-0002 was cut off half way (not valid JSON), EVT-0009 is a deposit paid in at a branch (no reference).
Redrive policy on "account-events-20261211-014436": none. A message that keeps failing stays in the queue for ever.
Each worker asks for up to 10 message(s) per receive (WorkerSettings).
A producer sends one event every 200 ms, 5 accounts, 100 each. Every second:

    time   sent   applied   EVT-0002 receives   EVT-0009 receives   in the queue   in the DLQ
     1 s      4         3                   1                   0              1            0
     2 s      9         7                   2                   1              2            0
     3 s     14        12                   3                   2              2            0
     4 s     19        17                   4                   3              2            0
     5 s     20        18                   5                   4              2            0
     6 s     20        18                   6                   5              2            0
    ...
    10 s     20        18                  10                   8              2            0

Events sent:              20
Applied:                  18
Failed attempts:          19 (EVT-0002 received 10x, EVT-0009 received 9x). Each one a receive, a transaction and a log line, for nothing.
Source queue now:         0 waiting, 2 in flight
Dead-letter queue now:    0
Balances:                 ACC-01 400  ACC-02 300  ACC-03 400  ACC-04 300  ACC-05 400

RESULT: POISON. 2 messages received 10 and 9 times, still in the queue. 18 of 20 events applied.
```

Read the table line by line. The good events keep arriving and keep being applied: 3, 7, 12, 17, 18.
The two broken ones are received again every second, and their receive count only goes up. The
demo stops after 10 seconds. The queue would not: these two messages come back every second until
the queue's retention period runs out (4 days by default on real SQS). That is about 345,000
receives each, every one a failed transaction and a log line.

On a standard queue a poison message does not stop the others. It costs you something else: worker
time, SQS requests, log noise that hides real errors, and two customers whose deposits never arrive.

### The words you need

You know receive, delete, visibility timeout and receive count from
[SQS Visibility Timeout](../05-sqs-visibility-timeout/). The new words:

- **Poison message**: a message that fails every time it is processed. Here, EVT-0002 is cut off
  half way, so it is not valid JSON, and EVT-0009 hits a bug in our code.
- **Dead-letter queue (DLQ)**: an ordinary SQS queue that you set aside for messages that keep
  failing. Nothing special about the queue itself.
- **Redrive policy**: an attribute of the **source** queue (`RedrivePolicy`) that names its
  dead-letter queue and a `maxReceiveCount`. Without it, the dead-letter queue is just an empty
  queue that nobody uses.
- **`maxReceiveCount`**: how many times SQS hands a message out before it gives up on it. When the
  message's receive count exceeds it, SQS moves the message to the dead-letter queue.
- **Redrive**: moving messages from the dead-letter queue back to a queue where they are processed,
  once the cause is fixed.

### Find it in the code

```bash
./inspect
```

```
SOURCE QUEUE "account-events-20261211-014436", the latest ./demo run (GetQueueAttributes)
  ApproximateNumberOfMessages                2   visible: waiting to be received
  ApproximateNumberOfMessagesNotVisible      0   in flight: received, not deleted yet
  ...
  RedrivePolicy                              -   where a message goes after maxReceiveCount receives; - means it stays for ever

DEAD-LETTER QUEUE "account-events-20261211-014436-dlq"
  ApproximateNumberOfMessages                0   visible: waiting to be received
  ...
  Empty, because nothing can reach it: the source queue has no redrive policy.
```

There is a dead-letter queue. Open `Queues.create`: it creates `name-dlq`, then the source queue,
with the same attributes. Nothing links the two. Somebody created the dead-letter queue and forgot
the redrive policy, which is a mistake that happens in real accounts more than you would think.

`./demo --verbose` prints every failure: `MalformedEventException` for EVT-0002,
`NullPointerException` for EVT-0009. Keep the difference in mind for Task 3. EVT-0002 will never succeed, whatever you deploy. EVT-0009
will succeed once the bug is fixed.

### Check

```bash
./check 1
```

2 of 2 pass. `PoisonMessageIT` uses a queue with no redrive policy and shows the receive count
climbing 1, 2, 3, and a malformed message failing 5 times and counting while 19 good events go
through. They stay green: they document the problem, not your code.

---

## Task 2: Add a Dead-Letter Queue

**The idea:** tell the source queue about its dead-letter queue. After three failed receives SQS
moves the message there, where it waits for a person instead of burning worker time.

### Before

```bash
./check 2
```

0 of 5 pass.

### The fix

In `Queues.create`, add these lines just before `String url = createQueue(name, attributes);`:

```java
        // The redrive policy: after MAX_RECEIVE_COUNT receives, the next receive moves the message
        // to the dead-letter queue instead of handing it out again.
        attributes.put(QueueAttributeName.REDRIVE_POLICY,
                "{\"deadLetterTargetArn\":\"" + deadLetterArn + "\",\"maxReceiveCount\":\"" + MAX_RECEIVE_COUNT + "\"}");
```

The dead-letter queue is created **first**, because the policy names it by its ARN
(`arn:aws:sqs:<region>:<account>:<name>`), not its URL. The policy is set on the **source** queue;
the dead-letter queue does not know it is one. `SetQueueAttributes` can add it to an existing queue
later. ElasticMQ accepts both.

### After

```bash
./demo
```

```
Redrive policy on "account-events-20261211-014721": {"deadLetterTargetArn":"arn:aws:sqs:elasticmq:000000000000:account-events-20261211-014721-dlq","maxReceiveCount":3}.
...
    time   sent   applied   EVT-0002 receives   EVT-0009 receives   in the queue   in the DLQ
    ...
     4 s     19        16                   3                   3              2            1
     5 s     20        18                   3                   3              0            2

Failed attempts:          6 (EVT-0002 received 3x, EVT-0009 received 3x). Each one a receive, a transaction and a log line, for nothing.
Source queue now:         0 waiting, 0 in flight
Dead-letter queue now:    2

RESULT: OK. 18 processed, 2 in the DLQ after 3 receives.
```

Three receives each, then they are gone from the source queue. The run ends by itself, because the
queue empties.

```bash
./check 2
```

5 of 5 pass.

### What changed

Before, a failing message had no way out. Now it has one: after `maxReceiveCount` receives it leaves
the source queue. Note that `RESULT: OK` is about the queue. Two customers still have no deposit.
Somebody has to look at the dead-letter queue and do something. That is the next two tasks.

---

## Task 3: Inspect the Dead-Letter Queue

### Step 1: what is in it

```bash
./inspect
```

```
DEAD-LETTER QUEUE "account-events-20261211-014721-dlq"
  ApproximateNumberOfMessages                2   visible: waiting to be received
  ...
  Someone should be paged: 2 event(s) a customer is waiting for.

MESSAGES IN THE DEAD-LETTER QUEUE (ReceiveMessage with VisibilityTimeout 0)
  A peek is a receive: each message's receive count is one higher every time you look.
  sent_at and age_s come from SentTimestamp: when the producer sent it, not when it moved here.
  receive_count  sent_at       age_s  group   body
              4  01:47:21.347      9  -       {"eventId":"EVT-0002","accountId":"ACC-02","type":"DEPOSIT","amou
              4  01:47:22.811      8  -       {"eventId":"EVT-0009","accountId":"ACC-04","type":"DEPOSIT","amount":100}

FAILED ATTEMPTS (event_attempt)
  event     account  failed_attempts  last_receive_count  error
  EVT-0002  ?        3                3                   MalformedEventException: not valid JSON: Unexpected end-of-input in property name
  EVT-0009  ACC-04   3                3                   NullPointerException: Cannot invoke "String.strip()" because the return value of "com.amigoscode.sqsdlq.account.AccountEvent.reference()" is null
```

- **Receive count 4.** The messages arrived with 3, and `./inspect` just received them once more to
  show them to you. There is no "look without receiving" call in SQS: a peek is a receive with a
  visibility timeout of 0. The SQS console's "Poll for messages" does the same. Run `./inspect`
  again and you see 5. (Real SQS does not document what the receive count is after a move. Do not
  build anything on it.)
- **The bodies are the originals**, byte for byte, including the broken one.
- **The error column comes from our own table.** SQS does not record why a message failed. If your
  consumer does not log it with the message id, the dead-letter queue tells you what, never why.

### Step 2: when exactly does it move?

Read `DeadLetterRulesIT.theMoveHappensOnTheNextReceive`. With `maxReceiveCount` 3:

| Receive | What the consumer gets | Where the message is afterwards |
|---|---|---|
| 1, 2, 3 | the message, receive count 1, 2, 3 | source queue, in flight, then visible again |
| 4 | nothing | dead-letter queue |

SQS does not know what a failure is. It only counts receives. The documentation says: "When the
`ReceiveCount` for a message exceeds the `maxReceiveCount` for a queue, Amazon SQS moves the message
to the dead-letter-queue." The move happens inside the fourth `ReceiveMessage` call, which returns
something else, or nothing. Between the third failure and that call the message sits in the source
queue, visible, and the dead-letter queue is still empty. On a queue nobody polls, it would sit
there for ever.

Two side notes from "Using dead-letter queues in Amazon SQS" in the SQS Developer Guide. AWS advises
against a low `maxReceiveCount` such as 1: one bad moment (a deploy, a timeout) would send a good
message to the dead-letter queue. And on a standard queue with `maxReceiveCount` above 3, a message
received 3 or more times without being deleted is moved to the back of the queue.

### Step 3: what survives the move

`DeadLetterRulesIT.theDeadLetterKeepsItsIdentity` checks it: the message id, the body and the
`SentTimestamp` stay the same, and the copy gets a `DeadLetterQueueSourceArn` attribute naming the
queue it came from. That last one is how a redrive knows where to send it back.

### Step 4: the retention gotcha

`SentTimestamp` staying the same matters on real SQS. From "Understanding message retention periods
for dead-letter queues" in the SQS Developer Guide:

> For standard queues, the expiration of a message is always based on its original enqueue
> timestamp. When a message is moved to a dead-letter queue, the enqueue timestamp is unchanged.
> [...] For example, assume that a message spends 1 day in the original queue before it's moved to a
> dead-letter queue. If the dead-letter queue's retention period is 4 days, the message is deleted
> from the dead-letter queue after 3 days [...]. Thus, it is a best practice to always set the
> retention period of a dead-letter queue to be longer than the retention period of the original
> queue.

and

> For FIFO queues, the enqueue timestamp resets when the message is moved to a dead-letter queue.

So with both standard queues at the default 4 days, a message that took 3 days to fail has one day
in the dead-letter queue before it is deleted for good, over a weekend perhaps. Give dead-letter
queues the maximum retention, 14 days. (ElasticMQ does not report a `MessageRetentionPeriod` at all,
so this is one thing you cannot watch here.)

### Step 5: two kinds of dead letter

EVT-0002 is broken data. No deploy will ever make it valid JSON. Redriving it only sends it round
three more times. EVT-0009 is valid data that hit a bug in our code. Once the bug is fixed, it should
be processed. A dead-letter queue usually holds both kinds, so look before you redrive.

```bash
./check 3
```

2 of 2 pass, from the start: they make their own queue pair straight through the SDK.

### What to take away

SQS moves a message on the receive after its count reaches `maxReceiveCount`. The dead letter is the
original plus a `DeadLetterQueueSourceArn`. Its retention clock keeps running on a standard queue, and
nobody knows it is there unless something tells them.

---

## Task 4: Fix the Bug, Redrive, Alarm

### Before

```bash
./demo --scenario redrive
```

```
Last night, before the fix, two deposits paid in at a branch (no reference) failed and went
to the dead-letter queue. The demo puts them there directly:
  EVT-0101  ACC-11  250
  EVT-0102  ACC-12  75
This morning a colleague copied EVT-0101 back into the main queue by hand, from the console.

Dead-letter queue: 2 messages. Alarm: OK
...
  01:47:36.232  worker-1 FAILED EVT-0102 (receive count 3): NullPointerException

After the redrive:
  event     account  amount  applied  balance
  EVT-0101  ACC-11      250  0 times        0
  EVT-0102  ACC-12       75  0 times        0
Dead-letter queue now:    5 visible, 0 in flight. Alarm: OK

RESULT: STILL FAILING. 0 of 2 redriven events applied. Fix the bug before you redrive.
RESULT: DLQ NOT EMPTY. 5 messages still in the dead-letter queue after the redrive.
RESULT: MISSED ALARM. 2 messages sat in the dead-letter queue and the alarm said OK.
```

Three problems, and a fourth hiding behind the first. Fix them one at a time and run this scenario
after each step.

### Step 1: fix the bug first

In `AccountEventHandler.statementLine`, replace the line that calls `strip()`:

```java
        // Deposits paid in at a branch carry no reference.
        String reference = event.reference() == null ? "paid in at a branch" : event.reference().strip();
```

```
After the redrive:
  EVT-0101  ACC-11      250  2 times      500
  EVT-0102  ACC-12       75   1 time       75
Dead-letter queue now:    2 visible, 0 in flight. Alarm: OK

RESULT: DUPLICATE. EVT-0101 applied 2 times: ACC-11 has 500, expected 250.
RESULT: DLQ NOT EMPTY. 2 messages still in the dead-letter queue after the redrive.
RESULT: MISSED ALARM. 2 messages sat in the dead-letter queue and the alarm said OK.
```

The events go through now, and ACC-11 got 250 twice. Before the fix, the redrive only sent the
messages round again: 5 messages in the dead-letter queue, because every copy failed 3 times and went
back. That is the rule: **deploy the fix, then redrive.**

### Step 2: move, do not copy

Look at `DeadLetters.redrive` in `start/`: it receives from the dead-letter queue and sends each body
to the source queue. It never deletes. Each original was only hidden for a visibility timeout, and
then it was back in the dead-letter queue. Run it twice and you have sent everything twice.

Adding the delete is not enough either. A crash between the send and the delete leaves a copy in
both queues, and you have written your own message mover with all its edge cases. SQS has one:
`StartMessageMoveTask`. Replace `redrive` in `DeadLetters`:

```java
    /**
     * Moves every message in the dead-letter queue back to the source queue, so the workers try them
     * again. Returns how many messages were waiting in the dead-letter queue when it started.
     *
     * <p>StartMessageMoveTask: SQS moves the messages itself, in the background, and deletes each one
     * from the dead-letter queue as it moves it. Nothing is copied: a message is either still in the
     * dead-letter queue or back in the source queue. Wait for the dead-letter queue to empty before you
     * call it done.
     */
    public int redrive(EventQueue queue) {
        String waiting = sqs.getQueueAttributes(b -> b
                .queueUrl(queue.deadLetterUrl())
                .attributeNames(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES))
                .attributes().get(QueueAttributeName.APPROXIMATE_NUMBER_OF_MESSAGES);
        sqs.startMessageMoveTask(b -> b
                .sourceArn(queue.deadLetterArn())
                .destinationArn(queue.arn()));
        return Integer.parseInt(waiting);
    }
```

Import `software.amazon.awssdk.services.sqs.model.QueueAttributeName`.

`SourceArn` is the dead-letter queue. `DestinationArn` is optional: without it, each message goes
back to the queue named in its `DeadLetterQueueSourceArn`. It is given here because the demo put two
messages straight into the dead-letter queue, so they have no source attribute. The call returns at
once with a task handle; the moving happens afterwards, in the background.

```
After the redrive:
  EVT-0101  ACC-11      250  2 times      500
  EVT-0102  ACC-12       75   1 time       75
Dead-letter queue now:    0 visible, 0 in flight. Alarm: OK

RESULT: DUPLICATE. EVT-0101 applied 2 times: ACC-11 has 500, expected 250.
RESULT: MISSED ALARM. 2 messages sat in the dead-letter queue and the alarm said OK.
```

The dead-letter queue is empty. ACC-11 still has 500: the colleague's hand copy and the redriven
original are two messages carrying the same event, and the handler applied both.

### Step 3: make the handler idempotent

`schema.sql` already has `processed_event`, with `event_id` as its primary key. In `Ledger`, add:

```java
    /** Claims the event. Returns false if it was handled already. */
    public boolean claim(String eventId) {
        return jdbc.update("insert into processed_event (event_id) values (?) on conflict (event_id) do nothing", eventId) == 1;
    }
```

In `AccountEventHandler.handle`, right after `event = EventJson.parse(delivery.body());`:

```java
            if (!ledger.claim(event.eventId())) {
                attempts.finished(attemptId, event, Outcome.SKIPPED_DUPLICATE, null);
                return Outcome.SKIPPED_DUPLICATE;
            }
```

```
After the redrive:
  EVT-0101  ACC-11      250   1 time      250
  EVT-0102  ACC-12       75   1 time       75
Skipped as duplicates:    1

RESULT: MISSED ALARM. 2 messages sat in the dead-letter queue and the alarm said OK.
```

Why each piece is there (the same pattern as Task 6 of [SQS Visibility Timeout](../05-sqs-visibility-timeout/)):

- **One statement.** "Select, then insert" lets two workers holding two copies both see nothing and
  both apply. With `on conflict do nothing` the database decides. If another transaction has
  inserted the same `event_id` and not committed yet, this insert waits for it.
- **Inside `handle`'s transaction.** `handle` is `@Transactional`, so the claim commits together with
  the balance change. If the fraud check throws, the claim rolls back and the retry can claim it
  again. A claim that survived a failure would turn the retry into a silent skip.
- **A skip returns normally**, so the worker deletes the duplicate message. If it threw, the
  duplicate would end up in the dead-letter queue.

### Step 4: alarm on the first message

In `DeadLetterAlarm.check`, replace the last two lines:

```java
        // Every message in a dead-letter queue is an event a customer is waiting for. One is enough.
        return new State(messages > 0 ? Level.ALARM : Level.OK, messages);
```

"A few failures are normal" is true of the source queue: transient failures are retried and
succeed. A message in the dead-letter queue is different. It has failed `maxReceiveCount` times and
nobody will retry it. A dead-letter queue should be empty, so the first message is the signal.

```
Dead-letter queue: 2 messages. Alarm: ALARM
...
Dead-letter queue now:    0 visible, 0 in flight. Alarm: OK

RESULT: OK. 2 events redriven and applied once each (1 duplicate skipped). DLQ empty, alarm back to OK.
```

On real SQS this is a CloudWatch alarm. The SQS Developer Guide is specific about the metric:

> **Automatic Redrive** – Messages automatically moved to a DLQ due to processing failures are
> **not** captured by this metric [`NumberOfMessagesSent`]. [...] To monitor the state of a DLQ, use
> the `ApproximateNumberOfMessagesVisible` metric.

An alarm on `NumberOfMessagesSent` of a dead-letter queue never fires for the messages you care
about. (The CloudWatch metric is called `ApproximateNumberOfMessagesVisible`; the queue attribute
`./inspect` shows is `ApproximateNumberOfMessages`. Same number.)

### After

```bash
./check 4
./check 2
./demo
```

4 of 4 and 5 of 5 pass. `./demo` now says `RESULT: OK. 19 processed, 1 in the DLQ after 3 receives.`:
the branch deposit goes through, and only the broken JSON is dead-lettered.

### What real SQS adds

From the `StartMessageMoveTask` API reference and the SQS Developer Guide: the source must be a
dead-letter queue, "Only one active message movement task is supported per queue at any given time",
and the destination must be the same type (FIFO to FIFO). "Amazon SQS doesn't support filtering and
modifying messages while redriving them": it moves everything, so delete what can never succeed
first. "All redriven messages are considered new messages with a new `messageID` and `enqueueTime`"
(ElasticMQ keeps the id). `MaxNumberOfMessagesPerSecond`, up to 500, stops a big redrive flattening
the consumers. `ListMessageMoveTasks` shows progress, but **do not call it against ElasticMQ 1.7.1**:
it shuts the whole server down. This project waits for the dead-letter queue to empty instead.

---

## Task 5: See a Standard Queue Reorder Events

No code in this task.

### Run it

```bash
./demo --scenario ordering
```

```
Every account gets a deposit of 100, then a withdrawal of 60, sent in that order. Every balance should end at 40.
The fraud check times out on the first attempt of 7 deposits (ACC-01, ACC-04, ACC-07, ACC-10, ACC-13, ACC-16, ACC-19). They are retried after the visibility timeout.

  01:45:14.368  worker-3 FAILED EVT-0001 (receive count 1): FraudCheckUnavailableException
  01:45:14.384  worker-2 FAILED EVT-0013 (receive count 1): FraudCheckUnavailableException
  ...

Accounts that saw the withdrawal before the deposit (ledger_entry, in the order handled):
  account  handled in this order                       balance
  ACC-01   WITHDRAW 60 DECLINED, DEPOSIT 100 APPLIED       100
  ACC-04   WITHDRAW 60 DECLINED, DEPOSIT 100 APPLIED       100
  ...
  ACC-19   WITHDRAW 60 DECLINED, DEPOSIT 100 APPLIED       100

Accounts:                 20
Deposits retried:         7
Withdrawals declined:     7
Balances at 40:           13 of 20

RESULT: OUT OF ORDER. 7 of 20 accounts saw withdraw before deposit. 7 withdrawals declined; those balances are 100, not 40.
```

Every component did its job. The producer sent the deposit first. The worker that got it failed it,
correctly, and left it in the queue for a retry. A second later SQS handed it out again. In that
second, the withdrawal behind it was received, found a balance of 0, and was declined. Nothing
crashed and nothing was lost, and seven customers had a card payment refused.

### Why it happens

Two separate reasons, one test each in `StandardOrderingIT`:

1. **A retry goes to the back.** A failed message is hidden for the visibility timeout. Everything
   behind it carries on. Run `./demo --scenario ordering --workers 1`: one worker, same result.
2. **Two workers race.** Even with no failure at all, worker-1 can receive the deposit and worker-2
   the withdrawal a millisecond later, and worker-2 can finish first. The second test holds the
   deposit in worker-1 to make that certain.

And SQS itself does not promise order on a standard queue. The SQS features page says:
"**Best-Effort Ordering**: Occasionally, messages might be delivered in an order different from
which they were sent." ElasticMQ hands out standard messages in send order, so here only the two
reasons above break it; real SQS adds a third.

```bash
./check 5
```

2 of 2 pass, and they stay green after Task 6: the standard queue still behaves like this.

### What to take away

On a standard queue, order is not yours to fix in the consumer. Either the consumer does not need it
(make every event independent of order, for example "set balance to X with version N" instead of
"add 100"), or the queue has to provide it. That is a FIFO queue.

---

## Task 6: Move the Account Events to a FIFO Queue

**The idea:** a FIFO queue keeps the order within a **message group**. Make each account its own
group: an account's events are handled one after the other, and different accounts are still
handled in parallel.

### Before

```bash
./check 6
```

0 of 5 pass: `FIFO queues are not set up yet: that is Task 6.`

### Step 1: create FIFO queues

Replace the whole `create` method in `Queues`:

```java
    /**
     * Creates the queue {@code name} and its dead-letter queue {@code name-dlq}. Messages that have
     * been received MAX_RECEIVE_COUNT times without being deleted are moved to the dead-letter queue.
     * A FIFO queue's name must end in .fifo, and its dead-letter queue must be a FIFO queue too.
     */
    public EventQueue create(String name, QueueType type, int visibilityTimeoutSeconds) {
        boolean fifo = type == QueueType.FIFO;
        String suffix = fifo ? FIFO_SUFFIX : "";

        // The dead-letter queue first: the source queue's redrive policy names it by its ARN.
        Map<QueueAttributeName, String> deadLetterAttributes = new HashMap<>();
        deadLetterAttributes.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(visibilityTimeoutSeconds));
        if (fifo) {
            deadLetterAttributes.put(QueueAttributeName.FIFO_QUEUE, "true");
        }
        String deadLetterName = name + "-dlq" + suffix;
        String deadLetterUrl = createQueue(deadLetterName, deadLetterAttributes);
        String deadLetterArn = arn(deadLetterUrl);

        Map<QueueAttributeName, String> attributes = new HashMap<>();
        attributes.put(QueueAttributeName.VISIBILITY_TIMEOUT, String.valueOf(visibilityTimeoutSeconds));
        // The redrive policy: after MAX_RECEIVE_COUNT receives, the next receive moves the message
        // to the dead-letter queue instead of handing it out again.
        attributes.put(QueueAttributeName.REDRIVE_POLICY,
                "{\"deadLetterTargetArn\":\"" + deadLetterArn + "\",\"maxReceiveCount\":\"" + MAX_RECEIVE_COUNT + "\"}");
        if (fifo) {
            attributes.put(QueueAttributeName.FIFO_QUEUE, "true");
        }
        String url = createQueue(name + suffix, attributes);
        return new EventQueue(name + suffix, url, arn(url), deadLetterName, deadLetterUrl, deadLetterArn,
                type, visibilityTimeoutSeconds);
    }
```

and add the constant next to `RUN_STAMP`:

```java
    private static final String FIFO_SUFFIX = ".fifo";
```

A FIFO queue is chosen when it is created, never later: the name must end in `.fifo` and
`FifoQueue=true` must be set in `CreateQueue`. Its dead-letter queue must be a FIFO queue too: "The
dead-letter queue of a FIFO queue must also be a FIFO queue." ElasticMQ accepts a standard one, so
this is one rule the emulator will not teach you.

### Step 2: give every message a group and a deduplication id

In `EventPublisher.send`, after the `request` builder line:

```java
        if (queue.fifo()) {
            // The group: messages with the same group id are handed out one after the other, in the
            // order they were sent. Different groups are independent. One group per account.
            request.messageGroupId(accountId);
            // The deduplication id: a second send with the same id within 5 minutes is accepted and
            // dropped. The event id, so a producer that retries a send does not create a second message.
            request.messageDeduplicationId(eventId);
        }
```

Both choices matter:

- **Group id = account id.** One constant group for everything would also be in order, but in single
  file: nothing in the whole queue runs in parallel. A random group id would be as unordered as a
  standard queue. The group is the smallest thing whose order matters.
- **Deduplication id = event id.** A producer that times out and sends the same event again sends
  the same id, and SQS drops the second one. A random UUID per send would never match. The other
  option is `ContentBasedDeduplication=true` on the queue: SQS then uses a SHA-256 hash of the body,
  so the same event with a different timestamp in it would not count as a duplicate.

### Look before you go on

```bash
./check 6
```

```
  [FAIL] FIFO and a poison message: ... ACC-01 never waits
           [attempts at ACC-02's other events while the poison had failed 2 times]
           expected: 0
           but was: 2
  [PASS] FIFO queue: its name ends in .fifo, FifoQueue is true, and its dead-letter queue is a FIFO queue too
  [FAIL] FIFO, in order per account: 20 accounts, deposit then withdrawal, 7 deposits fail once, 3 workers: ...
           [withdrawals declined]
           expected: 0
           but was: 7
  ...
  3 of 5 pass
```

```bash
./demo --scenario ordering --queue fifo
```

```
RESULT: OUT OF ORDER. 7 of 20 accounts saw withdraw before deposit. 7 withdrawals declined; those balances are 100, not 40.
```

A FIFO queue, and still out of order. The worker asks for up to 10 messages per receive. A FIFO
queue returns as many messages of the same group as it can, so one receive brings the deposit and
the withdrawal of ACC-01 together. The deposit fails; the worker goes on to the next message in its
hand, the withdrawal, and declines it. SQS kept the order. The worker threw it away.

"Then skip the rest of the group after a failure" sounds like the fix. Read
`FifoRulesIT.aBatchFollowsThePoison`: the skipped message was received all the same, so its receive
count climbs with the failing one, and when the failing one is dead-lettered, the skipped one goes
with it. A good deposit in the dead-letter queue because it stood behind a bad one.

### Step 3: one message at a time on a FIFO queue

In `WorkerSettings.forQueue`, replace the return:

```java
        return queue.fifo() ? new WorkerSettings(1, 20) : new WorkerSettings(10, 20);
```

With one message per receive, the next message of a group is not received while the first is in
flight. It stays in the queue, unreceived, receive count 0, until the first is deleted or
dead-lettered. The price: one receive per message, so more workers for the same throughput. Each
worker can be on a different group at the same moment.

### After

```bash
./demo --scenario ordering --queue fifo
```

```
Every account saw its deposit before its withdrawal.

Accounts:                 20
Deposits retried:         7
Withdrawals declined:     0
Balances at 40:           20 of 20

RESULT: OK. 20 accounts, every withdraw after its deposit, every balance 40. 7 deposits were retried, and their withdrawals waited for them.
```

```bash
./check 6
./check
```

5 of 5, and 25 passes in total.

### The rules you just used

From "Using the message deduplication ID in Amazon SQS" in the SQS Developer Guide:

> It ensures that within a 5-minute deduplication window, only one instance of a message with the
> same deduplication ID is processed and delivered. If Amazon SQS has already accepted a message with
> a specific deduplication ID, any subsequent messages with the same ID will be acknowledged but not
> delivered to consumers.
>
> **Note:** Amazon SQS continues tracking the deduplication ID even after the message has been
> received and deleted.

`FifoRulesIT.aDuplicateIsDropped` shows both on ElasticMQ: the second send gets the first one's
`MessageId` back, and a third send after the delete is dropped too. (The tests do not wait 5 minutes
to see the window close.) Deduplication is on the send side only. A consumer that crashes after
applying an event and before deleting it still sees it again. Keep the idempotent handler.

Throughput is the other price. From "Troubleshoot FIFO throttling issues in Amazon SQS": "By default,
FIFO queues support 300 transactions per second, per API action for `SendMessage`, `ReceiveMessage`,
and `DeleteMessage`", and batch calls raise that to "up to 3,000 messages per second per API action".
The SQS FAQ: "If you require higher throughput, you can enable high throughput mode for FIFO on the
Amazon SQS console, which will support up to 70,000 messages per second without batching and even
higher with batching." The exact number depends on the Region. High throughput mode sets
`DeduplicationScope=messageGroup` and `FifoThroughputLimit=perMessageGroupId`, and SQS spreads the
groups over partitions by a hash of the group id, so it only helps with many distinct group ids.
Standard queues have no such quota.

---

## Task 7: FIFO and Poison Messages, Then Compare

### Step 1: watch a group get stuck

Two terminals. Terminal 1:

```bash
./demo --queue fifo --pause
```

`--pause` makes the visibility timeout 5 seconds. Terminal 2, after about 10 seconds:

```bash
./inspect
```

```
SOURCE QUEUE "account-events-20261211-015248.fifo", the latest ./demo run (GetQueueAttributes)
  ApproximateNumberOfMessages                3   visible: waiting to be received
  ApproximateNumberOfMessagesNotVisible      1   in flight: received, not deleted yet
  ...
BALANCES (account and ledger_entry)
  account  balance  ledger entries, in the order handled
  ACC-01   400      DEPOSIT 100 APPLIED, DEPOSIT 100 APPLIED, DEPOSIT 100 APPLIED, DEPOSIT 100 APPLIED
  ACC-03   400      ...
  ACC-04   400      ...
  ACC-05   400      ...
```

Three messages visible, three workers polling, and nobody gets them. They are ACC-02's other
deposits. The head of ACC-02's group, the broken EVT-0002, is in flight, and while it is, SQS hands
out nothing else from that group. ACC-02 does not even appear in the balances. Note what SQS cannot
tell you: which group is stuck. `ApproximateNumberOfMessages` says 3; only your own logs say whose.

Terminal 1 tells the rest:

```
    time   sent   applied   EVT-0002 receives   EVT-0009 receives   in the queue   in the DLQ
     5 s     20        16                   1                   1              4            0
     6 s     20        16                   2                   1              4            0
    ...
    15 s     20        16                   3                   1              4            0
    16 s     20        19                   3                   1              0            1

FIFO:                     ACC-02's next event, EVT-0007, was sent at +1508 ms and first tried at +15213 ms, after EVT-0002 had left the group.

RESULT: OK. 19 processed, 1 in the DLQ after 3 receives.
```

ACC-02 waited about 14 seconds: three receives, a visibility timeout apart, plus the receive that
moved it. With the SQS default timeout of 30 seconds and `maxReceiveCount` 10, the same account
would wait about five minutes for every broken event.

### Step 2: the trade-off

On a FIFO queue, `maxReceiveCount` is no longer only "how many retries". It is how long one bad
event can stop one account.

- **High**: a transient failure (the fraud service is down for a minute) gets enough retries and the
  account stays in order. A real poison message blocks the account for a long time.
- **Low**: the account is unblocked quickly, and a short outage sends good events to the dead-letter
  queue. Then the account carries on **without** them.

That last part is the catch. When EVT-0002 left, ACC-02's later events were applied in order, but
EVT-0002 itself is missing from the middle. If it were a deposit that a later withdrawal relied on,
the withdrawal would be declined, exactly as in Task 5. AWS says so at the top of "Using dead-letter
queues in Amazon SQS":

> Don't use a dead-letter queue with a FIFO queue if you don't want to break the exact order of
> messages or operations.

So decide per use case. If a gap is worse than a stall, have no redrive policy, alarm on the age of
the oldest message, and let a person fix the head of the group. If a stall is worse than a gap, use a
dead-letter queue and a plan for what happens to the account afterwards (for example, park the rest
of its events until the dead letter is handled).

### Step 3: the FIFO rules on one page

```bash
./check 7
```

3 of 3 pass, from the start:

- `aMessageInFlightHoldsBackItsGroup`: A1 in flight, a receive returns only B1. A1 deleted, the next
  receive returns A2.
- `aDuplicateIsDropped`: same deduplication id, same `MessageId` back, one message stored, even after
  the first was deleted.
- `aBatchFollowsThePoison`: A1 and A2 come back together in every batch, both receive counts climb,
  and both end in the dead-letter queue. That is why the worker takes one message at a time.

### Compare everything

| | Standard queue | FIFO queue |
|---|---|---|
| Order | Best effort: none promised. Retries and parallel workers reorder | Per message group. Groups run in parallel |
| Duplicates | At-least-once: occasionally a second copy | Deduplicated on send for 5 minutes. A consumer can still see one after a crash |
| Throughput | Nearly unlimited | 300 calls per second per API action (3,000 messages with batches); up to 70,000 messages per second in high throughput mode, by Region |
| A poison message | Wastes receives until it is dead-lettered. Nobody waits | Blocks its whole group until it is dead-lettered. Then the group goes on without it |
| Dead-letter queue | Standard. Retention clock keeps running from the original send | FIFO. Retention clock restarts on the move |
| Consumer must be | Idempotent and order-independent | Idempotent. Receive carefully: a batch can hold several messages of one group |

And the runs from this project:

| Code | `poison` | `poison --queue fifo` | `redrive` | `ordering` | `ordering --queue fifo` |
|---|---|---|---|---|---|
| Start | POISON, 10 receives and counting | not built yet | STILL FAILING, DLQ NOT EMPTY, MISSED ALARM | OUT OF ORDER, 7 of 20 | not built yet |
| Task 2: redrive policy | OK, 18 processed, 2 in the DLQ | not built yet | STILL FAILING, DLQ NOT EMPTY, MISSED ALARM | OUT OF ORDER, 7 of 20 | not built yet |
| Task 4: fix, move, idempotent, alarm | OK, 19 processed, 1 in the DLQ | not built yet | OK | OUT OF ORDER, 7 of 20 | not built yet |
| Task 6: FIFO, one message per receive | OK, 19 processed, 1 in the DLQ | OK, ACC-02 waits for the poison | OK | OUT OF ORDER, 7 of 20 | OK, 20 of 20 at 40 |

The `ordering` column never changes. No fix to the consumer makes a standard queue keep order.

### How to say it in an interview

> "Every queue gets a dead-letter queue and a redrive policy. SQS moves a message there when its
> receive count exceeds maxReceiveCount, so a poison message stops costing worker time, and I alarm on
> the dead-letter queue's ApproximateNumberOfMessagesVisible from the first message. On standard
> queues the retention clock keeps running from the original send, so the dead-letter queue gets a
> longer retention. When something lands there I look at it first: broken data gets deleted, messages
> that hit a bug wait until the fix is deployed, and then I redrive with StartMessageMoveTask. The
> consumer is idempotent on the event id, because redrives, producer retries and at-least-once
> delivery all bring duplicates. A standard queue gives no order, so if order matters within a key, I
> use a FIFO queue with that key as the MessageGroupId and the event id as the deduplication id. That
> costs throughput, and a poison message then blocks its group until it is dead-lettered, so
> maxReceiveCount becomes a decision about how long one customer can be stuck, and a dead letter
> leaves a gap in that customer's order."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
