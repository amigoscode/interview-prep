# Interview Tasks — SQS Dead-Letter Queues and FIFO

> **In `start/`, `./check` FAILS on purpose: 11 of 25 checks pass.** Tasks 2, 4 and 6 turn the
> other 14 green. Tasks 1, 3, 5 and 7 are inspection tasks: their tests pass from the start and
> document how SQS behaves; you run things, look, and answer questions.

Do the tasks in order. Every fix is followed by an inspection: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Leave `demo/` alone.

---

## Task 1: See the Poison Message (10 min)

**Story:** *The ledger service's logs fill up with the same two errors, a few thousand times an hour.
The queue is never empty, the workers are never idle, and two customers say a deposit never
arrived. Before you change anything, find out what SQS is doing with those two messages.*

**Steps:**
1. `docker compose up -d`, then `./demo`. Which two events fail? How often has each been received
   after 10 seconds? What happened to the other 18 in the meantime?
2. `./inspect`. Is there a dead-letter queue? What is in it? What is the source queue's
   `RedrivePolicy`?
3. Run `./demo --verbose` and read one failure of each event. Which one could ever succeed if the
   code changed, and which one never will?
4. How many times would each message be received in a day with a 1 second visibility timeout? With
   the SQS default of 30 seconds?
5. Read the two tests in `PoisonMessageIT`.

**Acceptance Criteria** (`./check 1`, already passing: these tests document the problem)
- [ ] You can explain what a poison message is, and why SQS keeps handing it out
- [ ] You can say what the receive count of a poison message does over time
- [ ] You can name the two costs of a poison message on a standard queue (it does not block the others)
- [ ] `PoisonMessageIT` passes, 2 of 2

**Hints:**
- A failed message is not deleted, so it comes back after the visibility timeout. That is the retry.
  Nothing in this project limits how many times it happens
- `Queues.create` does create a dead-letter queue. Look at what it does not do

---

## Task 2: Add a Dead-Letter Queue (10 min)

**Story:** *A message that has failed three times will fail the fourth time too. Stop handing it
out, and put it somewhere a person can look at it. Fix `Queues.create`.*

**Acceptance Criteria** (`./check 2`)
- [ ] The source queue's `RedrivePolicy` names the dead-letter queue's ARN, with `maxReceiveCount` 3
      — `DeadLetterQueueIT.theSourceQueueHasARedrivePolicy`
- [ ] A malformed message is received exactly 3 times, then moved; the source queue ends empty
      — `DeadLetterQueueIT.aPoisonMessageMovesAfterThreeReceives`
- [ ] The dead letter is the original message: same message id, same body,
      `DeadLetterQueueSourceArn` = the source queue — `DeadLetterQueueIT.theDeadLetterIsTheOriginalMessage`
- [ ] 3 workers, 20 events, one malformed: 19 applied with the right balances, 1 in the dead-letter
      queue — `DeadLetterQueueIT.onePoisonMessageStopsNobody`
- [ ] An event that fails twice is applied on its 3rd receive; one that fails 3 times is dead-lettered
      — `DeadLetterQueueIT.threeReceivesAreAllowed`
- [ ] `./demo` prints `RESULT: OK. 18 processed, 2 in the DLQ after 3 receives.`

**Hints:**
- A redrive policy is a queue attribute (`QueueAttributeName.REDRIVE_POLICY`), and its value is a
  small JSON document with two fields
- The redrive policy names the dead-letter queue by its ARN, not its URL. `Queues` already has the ARN
- `Queues.MAX_RECEIVE_COUNT` is 3

---

## Task 3: Inspect the Dead-Letter Queue (15 min)

**Story:** *Your dead-letter queue works. Before anyone redrives anything, show that you know exactly
what is in it, how it got there, and how long it will stay.*

**Steps:**
1. `./demo`, then `./inspect`. For each message in the dead-letter queue: what is its receive count,
   when was it sent, and why did it fail? Run `./inspect` again. What changed, and why?
2. Read `DeadLetterRulesIT.theMoveHappensOnTheNextReceive`. With `maxReceiveCount` 3, how many times
   is the message handed to a consumer? Which call moves it? What would you see in the dead-letter
   queue between the third failure and that call?
3. Read `DeadLetterRulesIT.theDeadLetterKeepsItsIdentity`. Which attributes survive the move?
4. Find "Understanding message retention periods for dead-letter queues" in the SQS Developer Guide.
   A message spent 3 days in a standard queue with 4 days' retention before it was dead-lettered.
   The dead-letter queue also keeps messages for 4 days. When is it deleted? What if both were FIFO?
5. Of the two dead letters, which one should be redriven after a fix, and which one never?

**Acceptance Criteria** (`./check 3`, already passing: these tests document how SQS behaves)
- [ ] You can say precisely when SQS moves a message, in terms of `ApproximateReceiveCount` and
      `maxReceiveCount`
- [ ] You can explain why looking at a dead-letter queue changes the receive counts in it
- [ ] You can give the retention rule for standard and FIFO dead-letter queues, and the setting it
      leads to
- [ ] You can name what a dead-letter queue costs you if nobody is told when something lands in it

---

## Task 4: Fix the Bug, Redrive, Alarm (25 min)

**Story:** *Overnight two deposits paid in at a branch went to the dead-letter queue. Nobody was
paged. In the morning a colleague copied one of them back into the main queue by hand, then went to
a meeting. You are asked to fix it so that each customer gets each deposit exactly once, the
dead-letter queue ends empty, and next time someone is told.*

**Before you code:** `./demo --scenario redrive`. Write down every `RESULT` line.

**Acceptance Criteria** (`./check 4`)
- [ ] A deposit with no reference is applied — `RedriveIT.aBranchDepositIsApplied`
- [ ] After a redrive, once the events are applied, the dead-letter queue is empty: nothing visible,
      nothing in flight — `RedriveIT.redriveMovesTheMessages`
- [ ] The same event delivered twice changes the balance once; the second is skipped and deleted
      — `RedriveIT.theSameEventTwiceChangesTheBalanceOnce`
- [ ] The alarm is OK while the dead-letter queue is empty and ALARM with one message in it
      — `RedriveIT.theAlarmFiresOnTheFirstDeadLetter`
- [ ] `./demo --scenario redrive` prints `RESULT: OK`
- [ ] `./demo` prints `RESULT: OK. 19 processed, 1 in the DLQ after 3 receives.`
- [ ] `./check 2` still passes

**Hints:**
- Do the four things in this order: the bug, the redrive, idempotency, the alarm. Run the redrive
  scenario after each one and watch the `RESULT` lines go
- The redrive in `start/` receives from the dead-letter queue and sends to the source queue. What
  does it never do? SQS has an API call made for this job: `StartMessageMoveTask`. It names queues by
  ARN, and it runs in the background
- The `processed_event` table already exists (see `schema.sql`). "Select, then insert" is two
  statements; `insert ... on conflict do nothing` is one
- A skipped duplicate is a success: its message must be deleted

---

## Task 5: See a Standard Queue Reorder Events (10 min)

**Story:** *Seven customers complain: they paid in 100, then spent 60, and the card payment was
declined. Their balance now shows 100. The producer sends every deposit before its withdrawal.
Find out how the withdrawal got there first.*

**Steps:**
1. `./demo --scenario ordering`. Which accounts went wrong? What do their ledger entries say?
2. In the worker log at the top, which events failed, and when were they retried?
3. Run it with `--workers 1`. Does one worker fix it? Why not?
4. Read `StandardOrderingIT`. Name the two ways the order breaks. Which one would a smaller
   visibility timeout fix?
5. Find "Best-Effort Ordering" on the SQS features page. What does SQS promise about the order of a
   standard queue?

**Acceptance Criteria** (`./check 5`, already passing: these tests document the problem)
- [ ] You can explain why a retry reorders messages on a standard queue
- [ ] You can explain why a second worker reorders them even without a failure
- [ ] You can say why no change to the consumer, on a standard queue, makes the order safe

---

## Task 6: Move the Account Events to a FIFO Queue (25 min)

**Story:** *The team agrees: an account's events must be handled in the order they were sent, and a
producer that retries a send must not create a second deposit. Accounts are independent of each
other, so they must still be handled in parallel. Make the account events queue a FIFO queue.*

**Acceptance Criteria** (`./check 6`)
- [ ] The queue's name ends in `.fifo`, `FifoQueue` is true, and its dead-letter queue is a FIFO
      queue too — `FifoQueueIT.itIsAFifoQueue`
- [ ] 20 accounts, deposit then withdrawal, 7 deposits fail once, 3 workers: no withdrawal declined,
      every balance 40 — `FifoQueueIT.inOrderPerAccount`
- [ ] While ACC-01's deposit is held in a worker, ACC-02's two events are applied and ACC-01's
      withdrawal waits — `FifoQueueIT.aMessageInFlightBlocksOnlyItsOwnGroup`
- [ ] The same event sent twice is stored once (same `MessageId` back) and applied once
      — `FifoQueueIT.aDuplicateSendIsDropped`
- [ ] A malformed message at the head of ACC-02 holds back ACC-02's later events until it is
      dead-lettered after 3 receives; then they are applied, and ACC-01 never waits
      — `FifoQueueIT.aPoisonMessageBlocksItsGroupUntilItIsDeadLettered`
- [ ] `./demo --scenario ordering --queue fifo` prints `RESULT: OK`
- [ ] `./check` prints 25 passes and no failures

**Hints:**
- A FIFO queue's name must end in `.fifo`, and it needs the attribute `FifoQueue=true` when it is
  created. Its dead-letter queue must be a FIFO queue too
- Every send to a FIFO queue needs a `MessageGroupId`, and a `MessageDeduplicationId` unless
  content-based deduplication is on. Which value would give order per account? Which one would give
  a retried send the same id?
- When the queue works and `./demo --scenario ordering --queue fifo` still says `OUT OF ORDER`, look at
  how many messages a worker receives at once, and what it does with the second one when the first
  fails. `FifoRulesIT.aBatchFollowsThePoison` shows why "skip it" is not the answer either

---

## Task 7: FIFO and Poison Messages, Then Compare (15 min)

**Story:** *FIFO fixed the declined card payments. Now an architect asks: "What happens to an account
if one of its events can never be processed?" Show them, and then help the team decide which events
belong on which kind of queue.*

**Steps:**
1. Two terminals. In the first, `./demo --queue fifo --pause` (visibility timeout 5 s). After about
   10 seconds run `./inspect` in the second. How many messages are visible? Why are the workers idle?
   Which account is missing from the balances?
2. In terminal 1, read the `FIFO:` line. How long did ACC-02's next event wait? What decides that
   time?
3. When the poison message reaches the dead-letter queue, ACC-02's later events are applied. Is the
   account's history still in order? Find the note about FIFO queues at the top of "Using
   dead-letter queues in Amazon SQS" in the SQS Developer Guide.
4. Read the three tests in `FifoRulesIT`. In your own words: what holds a group back, what does
   deduplication drop and for how long, and what happens to a message received in the same batch as
   a poison message?
5. Look up the FIFO throughput quotas (search "SQS FIFO throttling" and "high throughput for FIFO
   queues"). What would you tell a team that wants one FIFO queue with a single message group for
   all events?
6. Fill in the comparison table at the end of the guide: standard vs FIFO for order, duplicates,
   throughput, a poison message, and the dead-letter queue.

**Acceptance Criteria** (`./check 7`, already passing: these tests document how SQS behaves)
- [ ] You can explain why a poison message blocks its whole group on a FIFO queue
- [ ] You can explain what `maxReceiveCount` means for a FIFO group, and the trade-off in choosing it
- [ ] You can explain why this project's FIFO worker receives one message at a time
- [ ] You can choose between standard and FIFO for a given workload and defend the choice

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is a poison message? (A message that fails every time it is processed: broken JSON, a field
  the code cannot handle, a bug. On SQS it is not deleted, so it comes back after every visibility
  timeout, for as long as the queue keeps it.)
- What is a dead-letter queue? (A second, ordinary queue. The source queue's redrive policy names it,
  with a `maxReceiveCount`. When a message's receive count exceeds `maxReceiveCount`, SQS moves it
  there instead of handing it out again. It must be the same type as the source queue, in the same
  account and Region.)
- With `maxReceiveCount` 3, how many times is the message processed? (Three. It is the next receive,
  the fourth, that moves it. In between, the message sits in the source queue, visible.)
- What is in the dead-letter queue? (The original message: same id, same body, and a
  `DeadLetterQueueSourceArn` attribute naming the queue it came from.)
- How long does a message stay in a dead-letter queue? (On a standard queue, its expiry is based on
  its original enqueue timestamp, so time spent in the source queue counts. Set the dead-letter
  queue's retention longer than the source queue's. On a FIFO queue the timestamp resets on the move.)
- You fixed the bug. How do you get the messages back? (A dead-letter queue redrive:
  `StartMessageMoveTask`, from the console or the API, back to the source queue or another queue of
  the same type. SQS moves them in the background. Fix and deploy first, or they come straight back.
  Look first: a message that can never succeed should be deleted, not redriven.)
- Why not receive from the dead-letter queue and send to the source queue yourself? (You must also
  delete each one, and a crash between the send and the delete leaves a copy in both. Done without
  the delete, every run copies everything again. `StartMessageMoveTask` moves.)
- Why does the consumer need to be idempotent if the redrive moves? (Because something else can bring
  the event twice: a copy re-sent by hand, a producer retry, a crash after the work and before the
  delete, or standard queue at-least-once delivery. A unique key on the event id, in the same
  transaction as the work.)
- How do you know something is in the dead-letter queue? (A CloudWatch alarm on its
  `ApproximateNumberOfMessagesVisible`, threshold 1. Not `NumberOfMessagesSent`: messages that SQS
  moves there after failures are not counted by it.)
- Does a standard queue keep order? (No. Best-effort ordering. A retry comes back after the messages
  behind it, and two workers race even without a failure.)
- What does a FIFO queue guarantee? (Messages with the same `MessageGroupId` are delivered in the
  order they were sent, and while any of them is in flight no more of that group is handed out.
  Different groups are independent, so
  they can be handled in parallel. A send with a `MessageDeduplicationId` seen in the last 5 minutes
  is accepted and dropped.)
- What would you use as the group id for account events? (The account id. One group for everything
  is a single queue in single file. A random group id is no order at all.)
- What happens when the head of a FIFO group keeps failing? (The group stops. Nothing behind it is
  delivered until it is deleted or dead-lettered. Then the group goes on without it, so its place in
  the order is lost anyway. AWS warns against a dead-letter queue on a FIFO queue when the exact
  order matters.)
- Why does this project's FIFO worker take one message per receive? (A receive can return several
  messages of the same group. If the first fails, handling the second breaks the order. Skipping it
  is no better: it was received, so its receive count rises with the failing one, and it follows it
  into the dead-letter queue.)
- Standard or FIFO? (Standard by default: nearly unlimited throughput, but no order and occasional
  duplicates, so the consumer must be idempotent and order-independent. FIFO when the order within a
  key matters and the throughput fits: 300 calls per second per API action by default, much more
  with high throughput mode, spread over many group ids. Either way, idempotent consumers.)

## Tips for Interviewers

- The most common wrong answer is "SQS retries three times and then gives up". Ask: "Who decides
  three? What happens without a redrive policy?" Without one, SQS never gives up.
- Ask "With `maxReceiveCount` 3, when exactly does the message move?" Strong candidates say "on the
  receive after the third". Weak ones say "after three failures", as if SQS knew what a failure was.
  SQS only counts receives.
- In Task 4, watch the order. A candidate who redrives before deploying the fix has not run a
  dead-letter queue in production.
- Ask what is wrong with a dead-letter queue nobody watches. It turns a loud failure into a silent
  one.
- Ask a candidate to choose a `MessageGroupId` for orders, payments and chat messages. Listen for
  "the smallest thing whose order matters".
- For senior candidates: "Your FIFO queue has one poison message per day per thousand accounts.
  What is your `maxReceiveCount`, and what do you tell the business about those accounts?" There is
  no right number. Listen for the trade-off: retries for transient failures against minutes of a
  blocked account, and a plan for the events behind the dead letter.
