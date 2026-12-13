# Guided Tasks — Retries and Dead Letter Topics

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Offsets, the partition `order-0001` lands on after many runs, and the number of tries per second
will differ on your machine. The attempt counts, which events reach the dead letter topic, and the
`RESULT` lines should match.

**Before you start**

```bash
cd start
docker compose up -d --wait
```

---

## Task 1: See It Break

No code in this task. You are collecting evidence.

### The poison pill

```bash
./demo
```

```
Scenario: poison | events: 500 | topic: orders | consumer group: fulfilment
The bad event: order-0001 arrives as JSON from a producer that changed its format. OrderEventDeserializer cannot read it.
Everything is published while the consumers are stopped, as after a deploy. Then they start.

  order-0001 went to partition 2 at offset 0. 170 more events are behind it on that partition.

PARTITIONS OF orders (consumer group "fulfilment", this run only)
  partition  events published  committed offset  end offset  lag
  ---------  ----------------  ----------------  ----------  ---
  0          166               166               166         0
  1          163               163               163         0
  2          171               -                 171         171

WHAT THE FULFILMENT SERVICE DID
  Good events fulfilled:                           329 of 499
  Good events behind order-0001 fulfilled:         0 of 170 (partition 2)
  order-0001, tries to read it:                    71,892 (in poll(), before any listener is called)
  order-0001 in orders-dlt:                        no

RESULT: STUCK. 1 poison event, 170 good events waiting behind it on partition 2 (lag 171), 71,892 tries to read it in 10 s.
```

One bad event, and 170 good orders get no stock. Nothing crashed. The service looks healthy from
the outside: it is running, it is connected, and partitions 0 and 1 are fully processed.

Run it again: you will see a different number of tries, 70,000 or 400,000. It is as fast as your
CPU can go.

### What just happened

`OrderEventDeserializer` expects `order-0001;PLACED;SKU-7;2`. It got
`{"orderId":"order-0001","sku":"SKU-7","qty":2}` and threw `MalformedOrderException`.

Where it threw is the whole problem. The Kafka consumer turns bytes into objects inside `poll()`,
before Spring has a record to give to your listener:

1. `poll()` reaches offset 0 of partition 2, calls the deserializer, and throws
   `RecordDeserializationException: Error deserializing VALUE for partition orders-2 at offset 0. If
   needed, please seek past the record to continue consumption.`
2. Spring Kafka passes it to the error handler. The default `DefaultErrorHandler` answers: *This error
   handler cannot process 'SerializationException's directly; please consider configuring an
   'ErrorHandlingDeserializer' in the value and/or key deserializer.* It has no record, so it cannot
   retry it, skip it or park it.
3. The consumer's position is still offset 0. The next `poll()` deserializes the same bytes again,
   and fails again. No back-off: nothing in this loop waits.

Every one of those 71,892 tries also writes an ERROR line with a stack trace to the log (the demo
hides them). That is the disk filling up.

The committed offset of partition 2 is `-`: the group never got past its first record there, so it
never committed anything. Lag is 171: the poison event plus the 170 behind it.

### Only that partition

Partitions 0 and 1 finished. `fulfilment.concurrency=3` runs three consumers, one per partition,
and only the consumer of partition 2 is stuck. A poison pill stops a **partition**, not a topic.

That is not a promise. A consumer that owns several partitions fetches them together, and when
`poll()` throws it returns nothing at all. In a test where one consumer owned two partitions, the
records of the healthy partition were never delivered either.

### Watch it with `./inspect`

Terminal 1: `./demo --pause`. Terminal 2, once terminal 1 prints its `RESULT` line and "The
consumers keep running for 30 seconds":

```bash
./inspect
```

```
CONSUMER GROUPS AND LAG (lag = end offset - committed offset = records the group has not finished)
  group       state   members  partition  committed offset  end offset  lag
  ----------  ------  -------  ---------  ----------------  ----------  ---
  fulfilment  Stable  3        orders-0   1327              1327        0
  fulfilment  Stable  3        orders-1   1304              1304        0
  fulfilment  Stable  3        orders-2   1198              1369        171
```

The group is `Stable` with 3 members: by every health check it is fine. Only lag tells you
something is wrong, and only on one partition. The committed offset, 1198, is the offset of the
poison event: "the next record this group will process".

### A record that can be read, but always fails

```bash
./demo --scenario invalid
```

```
WHAT THE FULFILMENT SERVICE DID
  Good events fulfilled:                           499 of 499
  Good events behind order-0001 fulfilled:         170 of 170 (partition 2)
  order-0001, attempts:                            10
  order-0001 in orders-dlt:                        no

RESULT: LOST. 499 processed, 1 event skipped after 10 attempts: it is not in orders-dlt, only in the log.
```

This time the deserializer is happy and `OrderValidator` throws `InvalidOrderException` (quantity 0).
The exception happens in the listener, so the error handler has a record to work with. Spring
Kafka 4's default, read from `SeekUtils` and checked by Task 1's tests:

```java
public static final int DEFAULT_MAX_FAILURES = 10;
public static final FixedBackOff DEFAULT_BACK_OFF = new FixedBackOff(0, DEFAULT_MAX_FAILURES - 1);
```

- 1 attempt plus 9 retries, no wait between them.
- After the 10th failure, the default recoverer logs `Backoff ... exhausted for orders-2@171` at
  ERROR, and the offset is committed. The event is gone. Nobody reserved stock for `order-0001`,
  and the only trace is one log line.

So the default is neither "retry for ever" nor "safe". A listener exception: 10 tries, then lost. A
deserialisation error: tried for ever, and the partition is dead.

"No wait" does not mean instant. Each retry is a seek back to the failed offset and a new fetch,
and the consumer first waits for the fetch it already had in flight at the end of the partition
(the broker holds it for up to `fetch.max.wait.ms`, 500 ms). On this machine the 10 attempts took
about 5 seconds.

### A failure that heals

```bash
./demo --scenario timeout
```

```
WHAT THE FULFILMENT SERVICE DID
  Good events fulfilled:                           499 of 499
  Good events behind order-0001 fulfilled:         170 of 170 (partition 2)
  order-0001, attempts:                            3
  order-0001 went through on attempt:              3
  Events behind it fulfilled before that:          0 (a blocking retry holds the partition)

RESULT: OK. 500 processed, order-0001 went through on attempt 3.
```

The warehouse timed out twice, then answered. The retries worked. Note the last line: while
`order-0001` was being retried, none of the 170 events behind it moved. Remember that for Task 5.

### Find it in the code

`ErrorHandling` is empty, so every listener container uses `new DefaultErrorHandler()`, and
`application.properties` gives the consumer `OrderEventDeserializer` directly.

### Check

```bash
./check 1
```

```
Task 1: See it break
  [PASS] Defaults: an event that fails in the listener is tried 10 times: DefaultErrorHandler with FixedBackOff(0, 9)
  [PASS] Defaults: a record the deserializer cannot read fails in poll() again and again: 1,000 failures and its offset is still not committed
  [PASS] Defaults: after the 10th attempt the event is skipped and its offset committed: it is gone, only an ERROR log line is left
  [PASS] Defaults: the 5 good events behind it on the same partition are never processed: lag stays at 6
  4 of 4 pass
```

These pass on purpose, before and after your fixes. They do not use the application's settings:
each builds a plain listener container with nothing configured, on a topic of its own, so they
pin down what Spring Kafka 4 does by default.

---

## Task 2: ErrorHandlingDeserializer

**The idea:** the deserializer must never throw out of `poll()`. Wrap it in one that catches the
exception and hands the container a record with the exception attached.

### Before

```bash
./check 2
```

```
Task 2: ErrorHandlingDeserializer
  [FAIL] ErrorHandlingDeserializer: the malformed record is read once, not in a loop: OrderEventDeserializer fails exactly 1 time
           [times OrderEventDeserializer failed]
           expected: 1L
           but was: 1478L
  [FAIL] ErrorHandlingDeserializer: a malformed record no longer stops its partition: the 5 good events behind it are fulfilled
           Condition with alias 'the 5 good events behind the malformed record fulfilled' didn't complete within 15 seconds ...
  [FAIL] ErrorHandlingDeserializer: the application reads values through it, and it delegates to OrderEventDeserializer
           [value.deserializer]
           Expecting actual:
           "class com.amigoscode.kafkaretries.order.OrderEventDeserializer"
  0 of 3 pass
```

### The fix

In `application.properties`, replace the line

```properties
spring.kafka.consumer.value-deserializer=com.amigoscode.kafkaretries.order.OrderEventDeserializer
```

with these two:

```properties
spring.kafka.consumer.value-deserializer=org.springframework.kafka.support.serializer.ErrorHandlingDeserializer
spring.kafka.consumer.properties.spring.deserializer.value.delegate.class=com.amigoscode.kafkaretries.order.OrderEventDeserializer
```

`ErrorHandlingDeserializer` calls `OrderEventDeserializer`. When that throws, it returns `null` as
the value and puts the exception in a record header. `poll()` succeeds. Before calling your
listener, the container sees the header and gives the error handler a `DeserializationException`
**with the record**. Now the error handler can do its job.

### After

```bash
./check 2
./demo
```

3 of 3 pass, and:

```
WHAT THE FULFILMENT SERVICE DID
  Good events fulfilled:                           499 of 499
  Good events behind order-0001 fulfilled:         170 of 170 (partition 2)
  order-0001, tries to read it:                    1 (in poll(), before any listener is called)
  order-0001 in orders-dlt:                        no

RESULT: LOST. 499 processed, 1 event skipped after 1 attempt: it is not in orders-dlt, only in the log.
```

The partition moves on. But look at the result: `LOST`, after **1** attempt, not 10.
`DefaultErrorHandler` never retries some exceptions, because trying again cannot help. Its default
list, from `ExceptionClassifier.defaultFatalExceptionsList()` in Spring Kafka 4.0:

| Not retried | Why |
|---|---|
| `DeserializationException` | the bytes will not change |
| `MessageConversionException`, `ConversionException` | the payload cannot be converted to the listener's parameter |
| `MethodArgumentResolutionException` | for example a failed `@Valid` |
| `NoSuchMethodException` | no listener method for this payload type |
| `ClassCastException` | the payload is not the type the listener expects |

They go straight to the recoverer. The default recoverer only logs. The event is safe from looping,
and still lost. Task 3 gives it somewhere to go.

### How to say it in an interview

> "If the deserializer throws, the Kafka consumer throws from `poll()`. There is no record to skip,
> so the consumer reads the same offset again for ever and the partition stops. I wrap the real
> deserializer in Spring Kafka's `ErrorHandlingDeserializer`. It turns the failure into a record
> with the exception in a header, the container passes a `DeserializationException` to the error
> handler, and that one is never retried: it goes to the recoverer, which in production is a dead
> letter topic."

---

## Task 3: Bounded Retries and a Dead Letter Topic

**The idea:** after N attempts, do not drop the record: publish it to a dead letter topic (DLT),
then commit its offset. The partition moves on, and the record is kept with the reason it failed.

### The fix, part 1: the error handler

Replace `ErrorHandling.java` with:

```java
package com.amigoscode.kafkaretries.fulfilment;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class ErrorHandling {

    @Bean
    DefaultErrorHandler errorHandler(KafkaTemplate<String, Object> kafka,
                                     @Value("${fulfilment.retry.attempts}") int attempts,
                                     @Value("${fulfilment.retry.backoff-ms}") long backoffMs) {
        DeadLetterPublishingRecoverer deadLetters = new DeadLetterPublishingRecoverer(kafka);
        return new DefaultErrorHandler(deadLetters, new FixedBackOff(backoffMs, attempts - 1));
    }
}
```

- Spring Boot gives any `CommonErrorHandler` bean to the listener container factory it builds, so
  both listeners use it. No other wiring.
- `FixedBackOff(interval, maxAttempts)`: despite the name, the second argument counts **retries**,
  after the first attempt. 3 attempts = `FixedBackOff(500, 2)`. Getting this wrong by one is
  the most common mistake with it. `ExponentialBackOff` works too; give it a maximum number of
  attempts or a maximum elapsed time, or it keeps retrying for a very long time.
- `DeadLetterPublishingRecoverer` sends the record with the application's `KafkaTemplate`. Our
  serializer writes an `OrderEvent` as text and a `byte[]` unchanged, which matters for the JSON
  event: the recoverer publishes the **original bytes** of a record nobody could read.

### The fix, part 2: the topic

In `OrderTopics`, next to `ordersTopic`:

```java
@Bean
NewTopic deadLetterTopic(@Value("${orders.partitions}") int partitions) {
    return TopicBuilder.name(DEAD_LETTERS).partitions(partitions).replicas(1).build();
}
```

Two facts decide this, both from `DeadLetterPublishingRecoverer` in Spring Kafka 4.0:

```java
DEFAULT_DESTINATION_RESOLVER = (cr, e) -> new TopicPartition(cr.topic() + "-dlt", cr.partition());
```

- The name is the original topic + **`-dlt`**: `orders-dlt`. Older Spring Kafka versions used
  `.DLT`, and many blog posts still say so.
- The partition is the **same partition number** as the original. A record from `orders-2` goes to
  `orders-dlt-2`, so the DLT needs at least as many partitions as `orders`. This broker does not
  create topics on first use (`KAFKA_AUTO_CREATE_TOPICS_ENABLE: "false"`, as in most production
  clusters), so without the bean there is nowhere to publish.

### After

```bash
./check 3
```

```
Task 3: Bounded retries and a dead letter topic
  [PASS] DLT: the dead letter has the original key, value and partition
  [PASS] DLT: orders-dlt exists, with as many partitions as orders
  [PASS] DLT: a malformed record lands in the dead letter topic with its original bytes
  [PASS] DLT: its headers name the exception, the original topic, partition and offset, and the consumer group
  [PASS] DLT: an event that keeps failing is tried 3 times, then published to orders-dlt, and the event behind it is fulfilled
  5 of 5 pass
```

Now the three scenarios:

```bash
./demo
./demo --scenario invalid
./demo --scenario timeout --timeouts 5
```

```
RESULT: OK. 499 processed, 1 in orders-dlt after 1 attempt.
RESULT: OK. 499 processed, 1 in orders-dlt after 3 attempts.
RESULT: OK. 499 processed, 1 in orders-dlt after 3 attempts.
```

The JSON event: 1 attempt (it is a `DeserializationException`). The invalid order and the long
warehouse outage: 3 attempts each. Every good event behind them was fulfilled.

### Inspect the dead letters

```bash
./inspect --headers
```

```
DEAD LETTER TOPICS (alert when "waiting" grows: every one is an event nobody handled)
  topic       dead letters  replayed  waiting (lag of dlt-replay)
  ----------  ------------  --------  ---------------------------
  orders-dlt  3             0         3

NEWEST DEAD LETTERS IN orders-dlt (3 of 3)
  orders-dlt-2@0  key order-0001  came from orders-2@1540  group fulfilment  failed at 01:22:30
      value:     {"orderId":"order-0001","sku":"SKU-7","qty":2}
      exception: DeserializationException caused by DeserializationException
      message:   failed to deserialize
      root cause (from the stack trace header): MalformedOrderException: Not an order event: {"orderId":"order-0001","sku":"SKU-7","qty":2} (expe...
  orders-dlt-2@1  key order-0001  came from orders-2@1711  group fulfilment  failed at 01:22:43
      value:     order-0001;PLACED;SKU-7;0
      exception: ListenerExecutionFailedException caused by InvalidOrderException
      message:   order-0001: quantity must be at least 1, was 0
  orders-dlt-2@2  key order-0001  came from orders-2@1882  group fulfilment  failed at 01:22:58
      value:     order-0001;PLACED;SKU-7;2
      exception: ListenerExecutionFailedException caused by WarehouseTimeoutException
      message:   warehouse did not answer within 2000 ms for order-0001

  EVERY HEADER OF orders-dlt-2@2, AS STORED
  header                             bytes  value
  ---------------------------------  -----  ------------------------------------------------------------------------------------------
  kafka_dlt-exception-fqcn           67     org.springframework.kafka.listener.ListenerExecutionFailedException
  kafka_dlt-exception-cause-fqcn     64     com.amigoscode.kafkaretries.fulfilment.WarehouseTimeoutException
  kafka_dlt-exception-message        276    Listener method 'public void com.amigoscode.kafkaretries.fulfilment.FulfilmentListener....
  kafka_dlt-exception-stacktrace     4332   a stack trace, 4332 bytes
  kafka_dlt-original-topic           6      orders
  kafka_dlt-original-partition       4      2  (4-byte int)
  kafka_dlt-original-offset          8      1882  (8-byte long)
  kafka_dlt-original-timestamp       8      1796952170493  (8-byte long, epoch ms)
  kafka_dlt-original-timestamp-type  10     CreateTime
  kafka_dlt-original-consumer-group  10     fulfilment
```

What to notice:

- **The value is the original.** The JSON event is in the DLT byte for byte, so whoever fixes it
  sees exactly what the producer sent.
- **The exception class is the wrapper.** Spring wraps every listener exception in
  `ListenerExecutionFailedException`. Your exception is in `kafka_dlt-exception-cause-fqcn`.
- **For a deserialisation failure the message is useless.** "failed to deserialize", with
  `DeserializationException` as its own cause. The real reason, `MalformedOrderException`, is only
  inside the stack trace header. `./inspect` digs it out for you; your own tooling has to as well.
- **Partition and offset are binary.** A 4-byte int and an 8-byte long, not text. A tool that
  prints headers as strings shows rubbish for them.
- **The group is there.** Several consumer groups can read `orders`. The header says whose failure
  this was, which matters when you replay.

### How to say it in an interview

> "I configure a `DefaultErrorHandler` with a bounded back-off and a
> `DeadLetterPublishingRecoverer`. After the last attempt the record is published to `orders-dlt`,
> on the same partition number, with the original key and value and headers for the exception,
> the original topic, partition, offset and consumer group. Then the offset is committed and the
> partition moves on. The dead letter topic has to exist with at least as many partitions as the
> original, and somebody has to watch it."

---

## Task 4: Not Every Error Deserves a Retry

**The idea:** a broken rule is permanent, a timeout is usually transient. Retrying a permanent
error only holds up the partition for nothing.

### Before

```bash
./check 4
```

```
Task 4: Not every error deserves a retry
  [PASS] Classify: a warehouse timeout that clears after 2 failures is retried, fulfilled on attempt 3, nothing in the DLT
  [FAIL] Classify: an invalid order (quantity 0) goes to orders-dlt after 1 attempt, and the event behind it is fulfilled
           [attempts at the invalid order]
           expected: 1
           but was: 3
  [PASS] Classify: the dead letter of an invalid order names InvalidOrderException as the cause
  2 of 3 pass
```

### The fix

In `ErrorHandling`, keep the handler in a variable and add one line:

```java
DefaultErrorHandler handler = new DefaultErrorHandler(deadLetters, new FixedBackOff(backoffMs, attempts - 1));
handler.addNotRetryableExceptions(InvalidOrderException.class);
return handler;
```

`InvalidOrderException` arrives wrapped in `ListenerExecutionFailedException`. That does not
matter: the classifier walks the chain of causes.

### After

```bash
./check 4
./demo --scenario invalid
./demo --scenario timeout
```

3 of 3 pass, and:

```
RESULT: OK. 499 processed, 1 in orders-dlt after 1 attempt.
RESULT: OK. 500 processed, order-0001 went through on attempt 3.
```

The opposite way works too: `handler.defaultFalse()` makes nothing retryable, and
`addRetryableExceptions(WarehouseTimeoutException.class)` lists what is. Which one you choose
depends on whether you would rather retry an unknown exception or not. A bug that throws
`NullPointerException` is permanent; a network blip that throws `SocketTimeoutException` is not.

### How to say it in an interview

> "I split errors into transient and permanent. Timeouts, a dependency that is briefly down, a
> deadlock: retry with back-off. Bad format, failed validation, a bug: no retry, straight to the
> dead letter topic, because the next try gives the same result and only blocks the partition.
> Spring Kafka already treats deserialisation and conversion errors as permanent; I add my own
> with `addNotRetryableExceptions`."

---

## Task 5: Blocking and Non-blocking Retries

**The idea:** a blocking retry keeps the record where it is, so the order holds and the partition
waits. A non-blocking retry moves the record to another topic, so the partition carries on and the
order breaks.

### Before

```bash
./demo --scenario emails
```

```
WHAT THE EMAIL SERVICE DID
  Emails sent:                                     500 of 500
  Tries to send order-0001's PLACED email:         3
  Emails behind it on partition 2 sent before it:  0 of 171
  Emails order-0001's customer got, in order:      [PLACED, CANCELLED]

RESULT: IN ORDER, BLOCKING. order-0001's PLACED email was retried in place, 3 attempts; the 171 emails behind it on partition 2 waited for it.
```

The mail provider timed out twice. With the Task 3 error handler, that is 2 back-offs of 500 ms
with 171 emails waiting. With a real outage and a real back-off (30 s, 2 minutes), every customer on
that partition gets their email late because of one other customer.

### The fix, part 1: retry topics

On `EmailListener.on`, above `@KafkaListener`:

```java
@RetryableTopic(attempts = "${emails.attempts}", backOff = @BackOff(delayString = "${emails.retry-delay-ms}"),
        retryTopicSuffix = "-emails-retry", dltTopicSuffix = "-emails-dlt",
        numPartitions = "${orders.partitions}", replicationFactor = "1",
        autoStartDltHandler = "${emails.auto-startup:true}")
```

with `import org.springframework.kafka.annotation.BackOff;` and
`import org.springframework.kafka.annotation.RetryableTopic;`.

What each part is, checked against Spring Kafka 4.0.2:

- `@BackOff` is Spring Kafka's own annotation. Spring Kafka 4 no longer uses Spring Retry, so the
  `@Backoff` from `org.springframework.retry.annotation` in older examples does not exist here.
- `attempts` counts every attempt, the first one included. The default is 3.
- The topics are named after the main topic: `-retry` and `-dlt` by default. That would make the
  email DLT `orders-dlt`, which fulfilment already uses. Two consumer groups with retry topics on
  one topic need suffixes of their own.
- With a fixed delay there is one retry topic (`SameIntervalTopicReuseStrategy.SINGLE_TOPIC`, the
  default since 3.2). With an exponential back-off you get one per delay, for example
  `orders-emails-retry-500` and `orders-emails-retry-1000`.
- `numPartitions` defaults to **1**. Set it, or every retried email of every partition goes
  through one partition.
- `autoStartDltHandler` lets the demo keep the DLT consumer stopped until it starts the others.

### The fix, part 2: a DLT handler of your own

Run the demo with an email that never gets through:

```bash
./demo --scenario emails --timeouts 5
```

```
  order-0001's PLACED email in:                    orders-emails-dlt, 5 copies

RESULT: DEAD LETTER LOOP. order-0001's PLACED email is in orders-emails-dlt 5 times: the DLT handler fails and every failure publishes it to the dead letter topic again.
```

One dead email, five copies, and it does not stop. With `./demo --pause` and `./inspect --watch`
the topic grew from 175 to 505 records in a few seconds, about 50 a second, for as long as the
service runs.

`@RetryableTopic` also starts a consumer for the DLT. Without a method of your own it uses a
built-in one, and in Spring Kafka 4.0.2 that one fails: it asks for an `Acknowledgment`, which the
container only supplies with manual acks (`./inspect --headers` shows the exception: "No
Acknowledgment available as an argument, the listener container must have a MANUAL AckMode").
The default `DltStrategy.ALWAYS_RETRY_ON_ERROR` then sends the failed dead letter to the DLT
again. And again.

Add a handler to `EmailListener`, next to `deadLettered()`:

```java
@DltHandler
public void onDeadLetter(ConsumerRecord<String, OrderEvent> record) {
    deadLettered.add(record.key());
}
```

with `import org.springframework.kafka.annotation.DltHandler;`. In a real service this is where you
raise an alert. Even when the built-in handler works, it only logs at INFO.

### After

```bash
./check 5
./demo --scenario emails
./demo --scenario emails --timeouts 5
```

```
Task 5: Blocking and non-blocking retries
  [PASS] Retry topics: the next email of the same order overtakes it: CANCELLED is sent before PLACED
  [PASS] Retry topics: EmailListener's @DltHandler handles the dead email once, and orders-emails-dlt holds it once
  [PASS] Blocking: fulfilment retries PLACED where it is, and CANCELLED of the same order waits until PLACED succeeds
  [PASS] Retry topics: an email that keeps failing ends in orders-emails-dlt after 3 attempts
  [PASS] Retry topics: a failed email moves to orders-emails-retry and the emails group moves on: its lag on orders is 0 while the email waits
  5 of 5 pass
```

```
WHAT THE EMAIL SERVICE DID
  Emails sent:                                     500 of 500
  Tries to send order-0001's PLACED email:         3
  Emails behind it on partition 2 sent before it:  171 of 171
  Emails order-0001's customer got, in order:      [CANCELLED, PLACED]

RESULT: REORDERED. order-0001's PLACED email went through orders-emails-retry; 171 emails behind it went out first, order-0001's CANCELLED among them.
```

```
  order-0001's PLACED email in:                    orders-emails-dlt, 1 copy

RESULT: DEAD LETTER. order-0001's PLACED email failed 3 times and is in orders-emails-dlt; the 171 emails behind it went out.
```

Nobody waited. And the customer of `order-0001` got "your order is cancelled" first, then "your
order is placed".

### What `@RetryableTopic` built

```bash
./inspect
```

```
CONSUMER GROUPS AND LAG (lag = end offset - committed offset = records the group has not finished)
  group                state  members  partition              committed offset  end offset  lag
  -------------------  -----  -------  ---------------------  ----------------  ----------  ---
  emails               Empty  0        orders-2               2911              2911        0
  emails-emails-dlt    Empty  0        orders-emails-dlt-2    8                 9           1
  emails-emails-retry  Empty  0        orders-emails-retry-2  4                 4           0
  ...
RETRY TOPICS (created by @RetryableTopic; a record waits here until its next attempt is due)
  topic                partitions  records ever written
  -------------------  ----------  --------------------
  orders-emails-retry  3           4
```

Two more topics and two more consumer groups, each with its own listener container
(`emails-emails-retry`, `emails-emails-dlt`). A failed email is published to the retry topic with
a header saying when it is due. The retry consumer pauses that partition until then, calls the same
`on` method, and on failure publishes it on: to the retry topic again, or to the DLT after the last
attempt.

Dead letters written this way carry different headers: `kafka_original-topic`,
`kafka_exception-fqcn`, `retry_topic-attempts` and so on, instead of the `kafka_dlt-*` ones from
Task 3. `./inspect` reads both.

### When is the reordering acceptable?

| | Blocking (`DefaultErrorHandler` + back-off) | Non-blocking (`@RetryableTopic`) |
|---|---|---|
| Order per key | kept | broken: later events overtake the retried one |
| The partition during back-off | waits | carries on |
| Long back-offs (minutes) | stall everything behind; the total must stay below `max.poll.interval.ms` (5 min), or the consumer is removed from the group | fine |
| Extra topics and consumers | none | a retry topic (or several) and a DLT, each with its own group |
| Good for | state changes per entity: stock, payments, balances | independent side effects: emails, notifications, search indexing |

Fulfilment stays blocking. If `PLACED` of an order went to a retry topic and `CANCELLED` overtook
it, the warehouse would cancel nothing and then reserve stock for a cancelled order. An email in the
wrong order is a confused customer; a reservation in the wrong order is a wrong stock level. If you
need both no waiting and order per key, the consumer has to handle it: for example park every later
event of a key while one of its events is in retry, or carry a version and ignore older events.

### How to say it in an interview

> "Blocking retries keep order but stall the partition, so I keep them short and bounded. Retry
> topics free the partition: the failed record goes to a retry topic and is processed later by a
> separate consumer, so events behind it, including events of the same key, overtake it. I use them
> where order per key does not matter, like notifications, and blocking retries where it does, like
> stock or payments. With `@RetryableTopic` I set the partition count and the suffixes, and I write
> my own `@DltHandler`."

---

## Task 6: Replay the Dead Letters, Once

**The idea:** a dead letter is work postponed, not work done. Once the cause is fixed, send it back,
and make sure pressing the button twice does not send it twice.

### Before

```bash
./demo --scenario timeout --timeouts 5
./demo --scenario replay
./demo --scenario replay
```

```
Scenario: replay | from: orders-dlt | to: orders | replayer group: dlt-replay
Dead letters in orders-dlt: 5, not replayed yet (lag of dlt-replay): 5

REPLAYED
  from            to             key         value                                     now
  --------------  -------------  ----------  ----------------------------------------  ------------
  orders-dlt-2@0  orders-2@3598  order-0001  {"orderId":"order-0001","sku":"SKU-7"...  failed again
  orders-dlt-2@1  orders-2@3599  order-0001  order-0001;PLACED;SKU-7;0                 failed again
  orders-dlt-2@2  orders-2@3600  order-0001  order-0001;PLACED;SKU-7;2                 fulfilled
  orders-dlt-2@3  orders-2@3601  order-0001  order-0001;PLACED;SKU-7;0                 failed again
  orders-dlt-2@4  orders-2@3602  order-0001  order-0001;PLACED;SKU-7;2                 fulfilled

  Replayed: 5, fulfilled: 2, back in orders-dlt: 3
  Dead letters waiting to be replayed now (lag of dlt-replay): 8 (the 3 that failed again count as new ones)

RESULT: NOT IDEMPOTENT. 5 replayed, and the next replay sends them all again: dlt-replay remembers nothing (8 still waiting).
```

and the second run:

```
RESULT: NOT IDEMPOTENT. 8 replayed, and the next replay sends them all again: dlt-replay remembers nothing (14 still waiting).
```

Your dead letters depend on which scenarios you ran. Three things to see:

- The warehouse is back, so the timeout events are **fulfilled**. That is what replay is for.
- The JSON event and the quantity-0 events **failed again** and went straight back to the DLT.
  Replaying does not fix anything. Fix the cause first, and replay only what the fix covers.
- The second run sent everything again, plus the copies the first run created. `DeadLetterReplayer`
  starts from the beginning of the topic every time. Fulfilment happens to be idempotent (reserving
  the same order twice changes nothing), but the next consumer of `orders` may not be.

### The fix

In `DeadLetterReplayer.replay`, start where the last replay stopped. Replace

```java
consumer.seekToBeginning(partitions);
```

with

```java
Map<TopicPartition, OffsetAndMetadata> committed = consumer.committed(new HashSet<>(partitions));
for (TopicPartition partition : partitions) {
    OffsetAndMetadata offset = committed.get(partition);
    if (offset == null) {
        consumer.seekToBeginning(List.of(partition));
    } else {
        consumer.seek(partition, offset.offset());
    }
}
```

and commit after each record has been sent:

```java
send(record, targetTopic);
consumer.commitSync(Map.of(partition, new OffsetAndMetadata(record.offset() + 1)));
replayed++;
```

with `import java.util.HashSet;` and
`import org.apache.kafka.clients.consumer.OffsetAndMetadata;`.

The replayer's consumer already belongs to the group `dlt-replay`. Committing gives that group an
offset per DLT partition: "everything before this has been replayed".

Commit **after** `send(...)` has been acknowledged by the broker. If the replayer crashes between
the two, that one record is replayed again on the next run. The other order (commit, then send)
would lose it instead. At least once is the right choice here, and it is why the consumer of
`orders` must be idempotent anyway.

### After

```bash
./check 6
./demo --scenario timeout --timeouts 5
./demo --scenario replay
./demo --scenario replay
```

```
Task 6: Replaying the dead letters
  [PASS] Replay: afterwards no dead letter is waiting: the lag of group dlt-replay on the dead letter topic is 0
  [PASS] Replay: every dead letter goes back to orders with its key and value, and fulfilment processes it
  [PASS] Replay: a second replay sends nothing: the replayer remembers how far it got (group dlt-replay)
  3 of 3 pass
```

The first replay ends in `RESULT: OK. ... replayed, ... fulfilled, ... failed again and went back to
orders-dlt.` The second one only sees the dead letters the first one created, the ones nobody has
fixed:

```
RESULT: NOTHING FIXED. 12 replayed, all 12 failed again and went back to orders-dlt. Fix the cause before you replay.
```

A replayed record carries a `replayed-from` header (for example `orders-dlt-2@1`) and keeps those of
earlier replays, so `./inspect --headers` shows its whole history. A record with three of them is
one to fix by hand, not to replay a fourth time.

### What to alert on

```
DEAD LETTER TOPICS (alert when "waiting" grows: every one is an event nobody handled)
  topic              dead letters  replayed  waiting (lag of dlt-replay)
  -----------------  ------------  --------  ---------------------------
  orders-dlt         39            27        12
```

The size of the topic only grows: replayed dead letters stay in it until retention removes them
(7 days by default). The number that means "somebody has to act" is **waiting**: the lag of the
replay group on the DLT, read from the broker like any other lag. Alert when it goes above 0, or
when it grows. Alert on consumer lag of the main topic too: a stuck partition shows up there long
before anybody looks at a dead letter topic.

### How to say it in an interview

> "A dead letter topic needs an owner, an alert and a way back. I alert as soon as dead letters are
> waiting. After the cause is fixed, a replay tool reads the dead letter topic and re-publishes the
> records to the original topic. It keeps its position as a consumer group offset and commits after
> each send, so running it twice does not send anything twice, and a crash replays at most one
> record again, which the idempotent consumer absorbs. Records that fail again go back to the dead
> letter topic, so I fix first and replay second."

---

## Task 7: Compare and Explain

### The results

| Scenario | `start/` | `solution/` |
|---|---|---|
| `./demo` (JSON event) | STUCK: tens of thousands of tries, the partition stops | OK: in `orders-dlt` after 1 attempt |
| `--scenario invalid` | LOST after 10 attempts | OK: in `orders-dlt` after 1 attempt |
| `--scenario timeout` | OK on attempt 3 | OK on attempt 3 |
| `--scenario timeout --timeouts 5` | OK on attempt 6 (10 were allowed) | OK: in `orders-dlt` after 3 attempts |
| `--scenario emails` | IN ORDER, BLOCKING | REORDERED |
| `--scenario emails --timeouts 5` | IN ORDER, BLOCKING, 6 attempts | DEAD LETTER, 1 copy |
| `--scenario replay` | NOTHING TO REPLAY (no DLT) | OK, then only what failed again |

### The path of a failed record

| Failure | Retried? | Where it ends |
|---|---|---|
| bytes the deserializer cannot read | no (`DeserializationException`) | `orders-dlt`, original bytes |
| broken business rule | no (`addNotRetryableExceptions`) | `orders-dlt` after 1 attempt |
| timeout that heals | yes, in place, 500 ms apart | fulfilled on a later attempt |
| timeout that does not heal | yes, 3 attempts | `orders-dlt` |
| failed email | yes, via `orders-emails-retry` | sent later, or `orders-emails-dlt` |

### How to say it in an interview

> "Kafka itself never retries a consumer. In Spring Kafka 4 the default error handler tries a failed
> record 10 times with no back-off and then logs and skips it, so it is lost, and a record that
> cannot be deserialised is never skipped at all: the partition stops. So I configure it. The
> deserializer is wrapped in `ErrorHandlingDeserializer`. The error handler retries transient errors
> a bounded number of times with back-off, sends permanent errors and exhausted retries to a dead
> letter topic, and commits so the partition moves on. Where order per key does not matter I use
> retry topics so one slow record does not hold up the others. And the dead letter topic has an
> alert and a replay tool."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```

This removes the Kafka container and everything in it: topics, offsets, consumer groups.
