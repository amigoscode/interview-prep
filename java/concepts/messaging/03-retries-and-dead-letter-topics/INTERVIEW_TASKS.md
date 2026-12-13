# Interview Tasks — Retries and Dead Letter Topics

> **In `start/`, `./check` FAILS on purpose: 10 of 26 checks pass.** Tasks 2 to 6 turn the other 16
> green. Task 1's checks pass from the start: they document what Spring Kafka does by default.
> Task 7 is an inspection task: you run things, look, and answer questions.

Do the tasks in order. Every fix is followed by an inspection: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change `OrderEventDeserializer`
so that it accepts JSON: the poison event stays poison, the consumer has to survive it.

---

## Task 1: See It Break (20 min)

**Story:** *A partner's integration started sending one order as JSON instead of our text format.
Since then the fulfilment service has reserved nothing for a third of the orders, the logs are
filling the disk, and nobody has touched the code. Reproduce it before you change anything.*

**Steps:**
1. `docker compose up -d --wait`, then `./demo`. Which partition stopped? How many good events wait
   behind the poison event? How many times did the consumer try to read it in 10 seconds?
2. Why did the other two partitions finish?
3. Terminal 1: `./demo --pause`. Terminal 2, once the result is printed: `./inspect`. What is the
   committed offset of group `fulfilment` on the stuck partition, and what record sits at that offset?
4. `./demo --scenario invalid`. This event can be read but fails validation every time. How many
   attempts? Where is the event now?
5. `./demo --scenario timeout`. Did the order go through? On which attempt?
6. Open `ErrorHandling`. Which error handler are the listeners using?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the defaults)
- [ ] You can explain why a record the deserializer cannot read is never skipped, and why there is
      no pause between the tries
- [ ] You can say how many times Spring Kafka 4 tries a failing listener by default, and what it does
      after the last try
- [ ] You can explain why lag on one partition grows while the others are at 0
- [ ] `SpringKafkaDefaultsIT` passes (4 checks)

**Hints:**
- Where does the exception happen: in your listener, or before Spring has a record to give it?
- `DefaultErrorHandler` is what you get when you configure nothing. Look at its default `BackOff`

---

## Task 2: ErrorHandlingDeserializer (10 min)

**Story:** *Whatever arrives on the topic, the fulfilment service must keep going. Make a record that
cannot be deserialised an ordinary error the listener container can deal with. Do not touch the
deserializer.*

**Acceptance Criteria** (`./check 2`)
- [ ] The application reads values through `ErrorHandlingDeserializer`, which delegates to
      `OrderEventDeserializer`
- [ ] A malformed record no longer stops its partition: the 5 good events behind it are fulfilled
- [ ] The malformed record is read once, not in a loop
- [ ] `./demo` no longer prints `STUCK`

**Inspect:** what does `./demo` print now for `order-0001`? Is that good enough?

**Hints:**
- It is configuration, two lines in `application.properties`
- `ErrorHandlingDeserializer` needs to know which deserializer to call. Its property names start
  with `spring.deserializer.value`

---

## Task 3: Bounded Retries and a Dead Letter Topic (20 min)

**Story:** *Skipping the bad event is not acceptable either: somebody has to see it and fix it.
Every event that keeps failing must be tried 3 times, then parked in a dead letter topic, with
enough information to understand what went wrong, and the partition must move on.*

**Acceptance Criteria** (`./check 3`)
- [ ] `orders-dlt` exists, with as many partitions as `orders`
- [ ] An event that keeps failing is tried 3 times (`fulfilment.retry.attempts`), with
      `fulfilment.retry.backoff-ms` between tries, then published to `orders-dlt`, and the event
      behind it is fulfilled
- [ ] The dead letter has the original key, value and partition
- [ ] Its headers name the exception, the original topic, partition and offset, and the consumer group
- [ ] A malformed record lands in the dead letter topic with its original bytes
- [ ] `./demo`, `./demo --scenario invalid` and `./demo --scenario timeout --timeouts 5` each print
      `RESULT: OK ... 1 in orders-dlt`

**Inspect:** `./inspect --headers`. For each dead letter: why did it fail, and where did it come from?
What is odd about the partition and offset headers? Where is the real reason for the JSON event?

**Hints:**
- Spring Boot gives a `CommonErrorHandler` bean to every listener container it builds
- `FixedBackOff(interval, maxAttempts)`: read the Javadoc of the second argument carefully
- The broker does not create topics by itself. Which partition does the recoverer write to?

---

## Task 4: Not Every Error Deserves a Retry (10 min)

**Story:** *An order with quantity 0 will have quantity 0 on the third try too. Retrying it only
holds up the partition. A warehouse timeout, on the other hand, usually goes away. Make the error
handler tell them apart.*

**Acceptance Criteria** (`./check 4`)
- [ ] An invalid order goes to `orders-dlt` after 1 attempt, and the event behind it is fulfilled
- [ ] Its dead letter names `InvalidOrderException` as the cause
- [ ] A warehouse timeout that clears after 2 failures is fulfilled on attempt 3, with nothing in the
      dead letter topic (already passing: keep it that way)

**Inspect:** why did the JSON event already go to the dead letter topic after 1 attempt in Task 3,
without any code from you?

**Hints:**
- `DefaultErrorHandler` has a list of exceptions it never retries, and you can add to it
- The listener's exception arrives wrapped in a `ListenerExecutionFailedException`. Does that matter?

---

## Task 5: Blocking and Non-blocking Retries (25 min)

**Story:** *The email service sends one email per order event. When the mail provider has a bad
minute, the blocking retries from Task 3 hold every email on the partition behind the failing one.
Emails can be a little late or a little out of order, but they must not queue up behind one
customer's problem. Move email retries off the partition. Leave fulfilment as it is, and be ready
to say why.*

**Steps first:** `./demo --scenario emails`. How many emails waited behind `order-0001`'s PLACED email?
In which order did that customer get their emails?

**Acceptance Criteria** (`./check 5`)
- [ ] Fulfilment retries in place, and CANCELLED of an order waits until its PLACED succeeds
      (already passing: keep it that way)
- [ ] A failed email moves to `orders-emails-retry` and the group `emails` moves on: its lag on
      `orders` is 0 while the email waits
- [ ] The next email of the same order overtakes it: CANCELLED is sent before PLACED
- [ ] An email that keeps failing ends in `orders-emails-dlt` after `emails.attempts` (3) attempts
- [ ] `EmailListener` handles each dead email once, in a `@DltHandler` of its own, and
      `orders-emails-dlt` holds it once
- [ ] `./demo --scenario emails` prints `RESULT: REORDERED`

**Inspect:** `./demo --scenario emails --timeouts 5`, then `./inspect`. Which new topics and
consumer groups are there? Before you add the `@DltHandler`, run the same thing and look at the
size of `orders-emails-dlt`. What is happening?

**Hints:**
- `@RetryableTopic` in Spring Kafka 4 takes `@BackOff` from `org.springframework.kafka.annotation`
- Retry topics are named after the main topic. Fulfilment already owns `orders-dlt`
- `@RetryableTopic` creates its own topics. Look at its default number of partitions

---

## Task 6: Replay the Dead Letters, Once (15 min)

**Story:** *The warehouse outage is over. Operations wants the parked orders processed, and they
will press the replay button more than once. Make replaying safe to repeat.*

**Steps first:** `./demo --scenario timeout --timeouts 5`, then `./demo --scenario replay` twice.
What did the second run send?

**Acceptance Criteria** (`./check 6`)
- [ ] Every dead letter goes back to `orders` with its key and value, and fulfilment processes it
      (already passing: keep it that way)
- [ ] A second replay sends nothing: the replayer remembers how far it got, in group `dlt-replay`
- [ ] Afterwards no dead letter is waiting: the lag of `dlt-replay` on the dead letter topic is 0
- [ ] `./demo --scenario replay` run twice: the second run prints `NOTHING TO REPLAY`, or only replays
      what failed again during the first

**Inspect:** in `./inspect`, which number would you put an alert on, and why not on the size of the
topic? What happens to the JSON event and the quantity-0 event when you replay them?

**Hints:**
- A consumer group's committed offset is exactly "how far did I get"
- Commit after the send is acknowledged, not before. What does that cost if the replayer crashes?

---

## Task 7: Compare and Explain (10 min)

**Story:** *"What happens when your consumer gets a message it cannot process?" is the interview
question. Collect the evidence, then answer it.*

**Steps:**
1. Run every scenario of `./demo` in `start/` and in `solution/` and note the `RESULT` lines.
2. Fill in: by default, an exception in the listener is tried ___ times and then ___. A record that
   cannot be deserialised is ___.
3. For each failure you saw, say: retry or not, blocking or not, and where it ends up.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain the path of a failed record from the listener to the dead letter topic
- [ ] You can say when you would choose retry topics and when blocking retries

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is a poison pill? (A record the consumer can never process, however often it tries: bytes it
  cannot deserialise, or data that breaks a rule. Kafka keeps the order within a partition, so a
  consumer that insists on processing it never gets to the records behind it.)
- What does Spring Kafka 4 do when a listener throws? (The container's `DefaultErrorHandler` seeks
  back to the failed record and tries again: 10 attempts in total, `FixedBackOff(0, 9)`. After the
  last one the default recoverer logs an ERROR and the offset is committed: the record is skipped
  and lost.)
- And when the record cannot be deserialised? (Without `ErrorHandlingDeserializer` the exception
  comes out of `poll()`, before there is a record to hand to anybody. The error handler cannot skip
  it, the consumer stays at that offset, and the next `poll()` fails the same way: a tight loop
  with no back-off, and an ERROR log line with a stack trace each time.)
- What does `ErrorHandlingDeserializer` do? (It wraps the real deserializer. When that throws, it
  returns null and puts the exception in a header, so the container gets a record and passes a
  `DeserializationException` to the error handler. That exception is on the not-retryable list, so
  it goes to the recoverer at once.)
- What is a dead letter topic? (A topic where records that could not be processed are parked, so
  the partition can move on and nothing is lost. `DeadLetterPublishingRecoverer` writes to
  `<topic>-dlt` in Spring Kafka 4 (older versions and many blog posts say `.DLT`), on the same
  partition number, with the original key, value and headers plus `kafka_dlt-*` headers: exception
  class, cause, message, stack trace, original topic, partition, offset, timestamp and group.)
- Which errors do you retry? (Transient ones: timeouts, a database that is briefly down, a 503.
  Not the permanent ones: bad format, failed validation, a bug. Retrying those only holds up the
  partition. In Spring Kafka you classify with `addNotRetryableExceptions` or
  `addRetryableExceptions`.)
- Blocking or non-blocking retries? (Blocking: the record is retried where it is, so order is kept
  but the whole partition waits during the back-off. Non-blocking (`@RetryableTopic`): the record
  moves to a retry topic and the partition carries on, so nothing waits, but later events of the
  same key overtake it. Use blocking when order per key matters, like stock reservations; use
  retry topics when it does not, or when the consumer can cope with it, like emails or
  notifications.)
- Why not just retry for ever? (One bad record would stop its partition for good, and lag grows
  without bound. Bound the retries, park the record, alert.)
- How do you get the dead letters processed again? (Fix the cause first. Then replay: read the
  dead letter topic and re-publish to the original topic, remembering how far you got, here as the
  committed offset of a replay consumer group. Commit after the send: a crash in between replays
  one record twice, so the consumer must be idempotent anyway.)
- What do you monitor? (Dead letters waiting to be handled, for example the lag of the replay
  group on the dead letter topic, or simply its growth. Alert on any increase: every dead letter is
  an event the business has not handled. And consumer lag on the main topic, which shows a stuck
  partition within minutes.)

## Tips for Interviewers

- Many candidates say "Kafka retries automatically". Ask: who retries, how many times, and what
  happens after the last time? Kafka does not retry consumers at all; Spring Kafka does.
- Ask what happens to the events *behind* the bad one. A candidate who only talks about the bad
  record has not understood partitions.
- In Task 3, watch whether they create the dead letter topic, and with how many partitions. "It is
  created automatically" is only true on brokers that allow it, and this one does not.
- In Task 5, ask the candidate to predict the order of the two emails before running the demo. Then
  ask whether they would use retry topics for fulfilment. The right answer is a trade-off, not a yes.
- For senior candidates: what happens to a replayed record that fails again, how do you stop a
  replay loop, and who owns the dead letter topic in an organisation?
