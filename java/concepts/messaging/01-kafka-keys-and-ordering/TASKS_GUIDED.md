# Guided Tasks — Kafka Keys and Ordering

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

The counts of out-of-order orders, the offsets and the timings will differ on your machine. Which
partition a key lands on, the idle consumers and the `RESULT` line of a fixed scenario should match.

**Before you start**

```bash
cd start
docker compose up -d --wait
```

---

## Task 1: See It Break

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

### What you should see

```
Scenario: no-key | orders: 100 | events: 280 | topic: orders (3 partitions) | shipping consumers: 5
Published with OrderEventPublisher.publishWithoutKey(...) while the consumers are stopped, as after a deploy or a crash.
Then the consumers start and work through the backlog.

WHERE THE EVENTS WENT (no key)
  partition  events  offsets
  ---------  ------  -------
  0          94      0 to 93
  1          93      0 to 92
  2          93      0 to 92

  Orders with all their events on one partition:  0 of 100
  Orders with events on two or more partitions:   100 of 100
  For example order-0001:  CREATED -> partition 0 offset 0  PAID -> partition 1 offset 0  SHIPPED -> partition 2 offset 0

SHIPPING CONSUMERS (consumer group "shipping")
  consumer    thread          partitions   events handled
  ----------  --------------  -----------  --------------
  shipping-0  shipping-0-C-1  [0]          94
  shipping-1  shipping-1-C-1  [1]          93
  shipping-2  shipping-2-C-1  [2]          93
  shipping-3  shipping-3-C-1  none (idle)  0
  shipping-4  shipping-4-C-1  none (idle)  0

WHAT THE SHIPPING SERVICE SAW
  Orders whose events arrived in order:     39 of 100
  Orders whose events arrived out of order: 61 of 100
    CANCELLED before CREATED:  7
    PAID before CREATED:       23
    SHIPPED before PAID:       31
  For example order-0001 was published [CREATED, PAID, SHIPPED], shipping received [PAID, SHIPPED, CREATED]
  Orders left in the wrong status:          45 (for example order-0001 ends as CREATED, but its last event was SHIPPED)

RESULT: OUT OF ORDER. 61 of 100 orders saw their events out of order, 31 of them SHIPPED before PAID.
```

The order service published every order in the right order: CREATED, then PAID, then SHIPPED. The
shipping service received 61 of them in a different order. Nothing crashed and nothing was logged.

### The words you need

Every line of that output uses one of these:

- **Broker**: a Kafka server. It stores the records and serves them. Here there is one, in Docker,
  on port 9201. Production clusters have three or more.
- **Topic**: a named stream of records, here `orders`. Producers write to it, consumers read from it.
  Reading does not delete anything: records stay for the retention time (7 days by default).
- **Partition**: a topic is split into partitions, here 3. Each partition is an append-only log on
  disk. A record goes into exactly one partition.
- **Offset**: the position of a record in its partition: 0, 1, 2, ... Each partition counts on its
  own. That is why `order-0001` has offset 0 three times: it is the first record of three different
  partitions.
- **Producer**: the code that writes records. Here, `OrderEventPublisher` through Spring's
  `KafkaTemplate`.
- **Consumer**: the code that reads records. Here, `ShippingListener`, a `@KafkaListener`.
- **Consumer group**: consumers that share the work of reading a topic. All five shipping
  consumers are in the group `shipping`. Kafka gives each partition to exactly one consumer of the
  group.
- **Key**: an optional part of every record, next to the value. Right now it is `null`. Task 2 is
  about it.

### What just happened

Without a key, the three events of one order went to three different partitions. Each partition is
read by a different consumer, on its own thread, at its own speed:

| Time | Consumer of partition 0 | Consumer of partition 1 | Consumer of partition 2 | order-0001 in shipping |
|---|---|---|---|---|
| 1 | | reads PAID | | PAID before CREATED |
| 2 | | | reads SHIPPED | SHIPPED |
| 3 | reads CREATED | | | CREATED |

Kafka promises one thing about order: **within a partition**, consumers read records in the order
they were written. Across partitions, nothing. Three consumers read three partitions in parallel, and
whichever happens to be ahead wins.

The status column shows the second problem. `OrderTracker` does what a lot of real code does: it
sets the status to the event that arrived last. `order-0001` arrived as PAID, SHIPPED, CREATED, so it
ends as CREATED. The warehouse now thinks a shipped order has not been paid yet.

### Find it in the code

```java
// OrderEventPublisher
public CompletableFuture<SendResult<String, String>> publish(OrderEvent event) {
    return kafka.send(OrderTopic.NAME, event.toValue());     // topic and value. No key.
}
```

Look at `KeylessSpreadPartitioner` too. For a record without a key it picks the next partition, round
robin. Kafka's own default partitioner does not do that, and that matters for this demo (see "Why the
demo has its own partitioner" below).

### "It is the five threads. One consumer would keep the order"

```bash
./demo --concurrency 1
```

```
SHIPPING CONSUMERS (consumer group "shipping")
  consumer    thread          partitions  events handled
  ----------  --------------  ----------  --------------
  shipping-0  shipping-0-C-1  [0, 1, 2]   280

RESULT: OUT OF ORDER. 59 of 100 orders saw their events out of order, 24 of them SHIPPED before PAID.
```

One consumer, one thread, all three partitions, and still out of order. A consumer fetches records
partition by partition: a batch from partition 1, then a batch from partition 0, and so on. The order
across partitions was never there, so no number of consumers can bring it back.

### Two idle consumers

The shipping service runs 5 consumers and only 3 did any work. Remember them: Task 4 is about them.

### Why the demo has its own partitioner

Kafka's default partitioner (the one you get when you set nothing) is **sticky** for records without
a key: it fills a batch of about 16 KB (`batch.size`) for one partition, then moves to the next. The
280 small events of this demo would all fit in one batch, land on one partition, and arrive in order.
The bug would hide.

In production it does not hide. A real order is created at 10:00, paid at 10:02 and shipped the next
day. Between those events the producer has sent thousands of others, the sticky partition has moved
on many times, and the three events land on different partitions anyway. `KeylessSpreadPartitioner`
moves on after every keyless record, so 100 orders show in one second what a day shows in
production. For records with a key it does exactly what Kafka's default partitioner does.

### Check

```bash
./check 1
```

```
Task 1: See it break
  [PASS] Kafka's own default partitioner is sticky: 30 small keyless records sent together all land on one partition
  [PASS] No key: when the consumer of PAID's partition is slow, shipping applies SHIPPED before PAID
  [PASS] No key: the 3 events of one order land on 3 different partitions
  3 of 3 pass
```

These pass on purpose. They pin the bug down without relying on luck: the second one holds back the
consumer of PAID's partition on purpose, and SHIPPED goes through. The first one uses a plain
producer with Kafka's defaults and shows the sticky behaviour described above.

---

## Task 2: Fix It With a Key

**The idea:** if every event of one order goes to the same partition, one consumer reads all of
them, in the order they were written. The key decides the partition.

### Before

```bash
./check 2
```

0 of 4 pass.

### The fix

In `OrderEventPublisher.publish`, pass the order id as the key:

```java
public CompletableFuture<SendResult<String, String>> publish(OrderEvent event) {
    return kafka.send(OrderTopic.NAME, event.orderId(), event.toValue());
}
```

That is the whole fix. `KafkaTemplate.send(topic, key, value)`.

### After

```bash
./demo --scenario key
```

```
WHERE THE EVENTS WENT (key = order id)
  partition  events  offsets
  ---------  ------  ----------
  0          95      188 to 282
  1          78      186 to 263
  2          107     186 to 292

  Orders with all their events on one partition:  100 of 100
  Orders with events on two or more partitions:   0 of 100
  For example order-0001:  CREATED -> partition 2 offset 186  PAID -> partition 2 offset 187  SHIPPED -> partition 2 offset 188

WHAT THE SHIPPING SERVICE SAW
  Orders whose events arrived in order:     100 of 100
  Orders whose events arrived out of order: 0 of 100
  Orders left in the wrong status:          0

RESULT: OK. 100 of 100 orders arrived in order.
```

Three things to notice:

- `order-0001` is on partition 2 three times, with offsets 186, 187, 188: one after the other, in
  the order they were published.
- The partitions are no longer equal: 95, 78 and 107 events. Keys are spread by a hash, not by
  counting. With many keys it evens out; with a few very busy keys (one huge customer) one
  partition gets most of the traffic. That is called a **hot partition**.
- The offsets start at 186 and 188, not 0. The topic still holds the events of your earlier runs.
  Offsets only go up.

### How Kafka picks the partition

```
partition = murmur2(key bytes) % number of partitions
```

`murmur2` is a fast hash. The same key always gives the same number, so the same key always goes to
the same partition, as long as the number of partitions does not change. (Remember that last part.)

```bash
./check 2
```

```
Task 2: Fix it with a key
  [PASS] Key: the 3 events of one order are sent with the order id as key and land on the same partition
  [PASS] Key: 30 orders, one partition held back while the others finish: shipping sees every order in order
  [PASS] Key: the partition is murmur2(order id) % number of partitions, the same rule as Kafka's default partitioner
  [PASS] Key: in that partition, the offsets of one order's events go up in the order they were sent
  4 of 4 pass
```

The second check is the interesting one: it holds back the consumer of partition 0 until the other
two partitions are done, then lets it go. Without a key, that made most orders arrive out of order.
With a key, a slow partition only makes its orders late, never out of order.

---

## Task 3: Inspect Partitions, Offsets and Keys

### Step 1: what the broker has

```bash
./inspect --order order-0001
```

```
TOPICS AND PARTITIONS (end offset = where the next record will be written)
  topic   partition  leader    replicas  first offset  end offset  records
  ------  ---------  --------  --------  ------------  ----------  -------
  orders  0          broker 1  1         0             283         283
  orders  1          broker 1  1         0             264         264
  orders  2          broker 1  1         0             293         293

CONSUMER GROUPS
  group          state  members  assignor
  -------------  -----  -------  --------
  notifications  Empty  0        -
  shipping       Empty  0        -

LAG (end offset - committed offset = records the group has not processed yet)
  group          partition     committed offset  end offset  lag
  -------------  ------------  ----------------  ----------  ---
  notifications  orders-0      283               283         0
  ...
  shipping       orders-2      293               293         0
  shipping       orders total                                0
```

- **leader**: every partition has one broker that handles its reads and writes, the leader. With
  replication factor 3 two more brokers keep copies (replicas) and one takes over if the leader dies.
  Here: one broker, one copy.
- **end offset**: the offset the next record will get. Partition 0 holds offsets 0 to 282, so the end
  offset is 283.
- **committed offset**: how far a consumer group has got. The group has processed everything up to,
  not including, this offset. Spring Kafka commits it after each batch of records the listener has
  handled (`AckMode.BATCH`, the default; Spring sets `enable.auto.commit=false` so the Kafka client
  does not commit on a timer).
- The groups are `Empty`: the demo has finished, nobody is connected. The broker still remembers
  their committed offsets.

### Step 2: one order, across runs

The end of the same output:

```
EVENTS OF order-0001 IN orders (every ./demo run publishes it again; time tells the runs apart)
  time          partition  offset  key         value
  ------------  ---------  ------  ----------  ------------------
  00:02:18.308  0          0       null        order-0001:CREATED
  00:02:18.317  1          0       null        order-0001:PAID
  00:02:18.317  2          0       null        order-0001:SHIPPED
  00:02:48.198  0          94      null        order-0001:CREATED
  00:02:48.205  1          93      null        order-0001:PAID
  00:02:48.205  2          93      null        order-0001:SHIPPED
  00:02:58.453  2          186     order-0001  order-0001:CREATED
  00:02:58.459  2          187     order-0001  order-0001:PAID
  00:02:58.459  2          188     order-0001  order-0001:SHIPPED

  A record with key "order-0001" goes to partition 2: murmur2(key) % 3 partitions.
```

The runs without a key spread the order over partitions 0, 1 and 2. The run with a key put all three
events on partition 2, which is where the last line says the key goes. `./inspect --order` reads the
topic without joining a consumer group, so it does not move anybody's committed offset.

### Step 3: predict a partition

`./inspect --order order-0042` prints the partition of the key on its last line, whether or not the
order exists. That number is all a producer needs too: it computes the partition itself, before it
sends anything.

### Step 4: what identifies a record

"Offset 187" means nothing on its own: each of the 3 partitions has an offset 187. A record is
identified by **topic + partition + offset**.

### Step 5: watch the groups

Terminal 1:

```bash
./demo --scenario key --pause
```

Terminal 2, while the demo says "The consumers start in 20 seconds":

```bash
./inspect
```

```
CONSUMER GROUPS
  group          state  members  assignor
  -------------  -----  -------  --------
  notifications  Empty  0        -
  shipping       Empty  0        -

LAG (end offset - committed offset = records the group has not processed yet)
  group          partition     committed offset  end offset  lag
  -------------  ------------  ----------------  ----------  ---
  shipping       orders-0      283               378         95
  shipping       orders-1      264               342         78
  shipping       orders-2      293               400         107
  shipping       orders total                                280
```

The 280 new events are on the broker, and no group has read them yet. That is **lag** (Task 6).

Run `./inspect` again once the consumers have started:

```
CONSUMER GROUPS
  group          state   members  assignor
  -------------  ------  -------  --------
  notifications  Stable  1        range
  shipping       Stable  5        range

MEMBERS AND THEIR PARTITIONS (each partition belongs to one member of a group)
  group          member (client id)        host           partitions
  -------------  ------------------------  -------------  ----------------------------
  notifications  consumer-notifications-6  /192.168.65.1  orders-0, orders-1, orders-2
  shipping       consumer-shipping-1       /192.168.65.1  orders-0
  shipping       consumer-shipping-2       /192.168.65.1  orders-1
  shipping       consumer-shipping-3       /192.168.65.1  orders-2
  shipping       consumer-shipping-4       /192.168.65.1  none (idle)
  shipping       consumer-shipping-5       /192.168.65.1  none (idle)
```

- The group `notifications` has one member, and it owns all three partitions.
- The group `shipping` has five members and three partitions. Two members own nothing.
- `range` is the assignor: the rule the group used to hand out partitions. In the Kafka 4.1 client
  the default is `RangeAssignor`, with `CooperativeStickyAssignor` as the fallback.
- Both groups read the same topic, and each got all 280 events. Groups do not share records, they
  share nothing at all. That is why both have the same committed offsets after a run.

### How to say it in an interview

> "A topic is split into partitions, and each partition is an ordered log where every record gets
> the next offset. The producer picks the partition: with a key it is `murmur2(key) % partitions`, so
> the same key always lands on the same partition. Consumers in a group share the partitions, each
> partition belongs to one consumer, and the group commits the offset it has reached. Kafka keeps
> order within a partition, so if I need the events of an order in order, I use the order id as the
> key."

---

## Task 4: Partitions Are the Unit of Parallelism

**The idea:** a partition is read by exactly one consumer of a group, so a group can never use more
consumers than the topic has partitions. The extra ones wait.

### Before

You have seen it twice already: two shipping consumers with `none (idle)`.

```bash
./check 4
```

```
Task 4: Partitions are the unit of parallelism
  [FAIL] Parallelism: the broker sees one member in group shipping for every partition of orders
           [members of group shipping, with their partitions]
           Expected size: 3 but was: 5 in:
  [FAIL] Parallelism: every shipping consumer owns at least one partition, so no consumer sits idle
           [2 of 5 shipping consumers own no partition of orders (it has 3)]
  [PASS] Parallelism: each partition of orders belongs to exactly one shipping consumer
  [PASS] Groups: shipping and notifications are two consumer groups, and each one gets all 30 events
  2 of 4 pass
```

### The fix

In `application.properties`:

```properties
shipping.concurrency=3
```

`concurrency` is how many consumers Spring Kafka's `ConcurrentMessageListenerContainer` starts for
the listener, each on its own thread, all in the same group.

```bash
./check 4
./demo --scenario key
```

```
SHIPPING CONSUMERS (consumer group "shipping")
  consumer    thread          partitions  events handled
  ----------  --------------  ----------  --------------
  shipping-0  shipping-0-C-1  [0]         95
  shipping-1  shipping-1-C-1  [1]         78
  shipping-2  shipping-2-C-1  [2]         107
```

4 of 4 pass, and every consumer works.

### Why not the other way round?

You could also make the numbers match by giving `orders` 5 partitions (`orders.partitions=5`; Spring's
`KafkaAdmin` would add them to the existing topic at startup). That buys real parallelism, but on a
topic that already has keyed data it moves keys to other partitions. Task 5 shows what that does.
Choose the partition count when you create a topic, with room to grow.

Idle consumers are not useless: they are spares. If a consumer dies, the group **rebalances**: the
broker takes its partitions away and hands them to the remaining members, idle ones included. During
a rebalance the affected partitions are not consumed.

### Two groups, each gets everything

The last check publishes 30 events and counts them in both services: 30 in `shipping`, 30 in
`notifications`. A consumer group is how Kafka does "publish and subscribe": every group gets every
record, and inside a group the partitions are shared. One topic can feed shipping, notifications,
analytics and an audit log, each with its own committed offsets and its own speed.

If two different services used the **same** group id by mistake, they would split the partitions
between them, and each would see only part of the events.

> **Kafka 4 has a second group protocol.** The consumer group protocol of KIP-848 is production-ready
> since Kafka 4.0 (`group.protocol=consumer` on the client). The broker then computes the assignment
> and rebalances do not stop the whole group. The client default in 4.1 is still `classic`, which is
> what this project uses. The rule is the same in both: one partition, at most one consumer per group.

### How to say it in an interview

> "Partitions are the unit of parallelism. Within a consumer group each partition is assigned to one
> consumer, so with 3 partitions and 10 consumers, 7 sit idle as standbys. If I need more throughput
> I need more partitions, and I choose that number up front because adding partitions later moves
> keys. Different consumer groups are independent: each one gets every record and keeps its own
> offsets."

---

## Task 5: Ordering Traps a Key Does Not Fix

The key puts every event of an order on one partition. Three things can still break the order: the
consumer, the producer, and the topic.

### Trap 1: a thread pool in the consumer

```bash
./demo --scenario emails
```

```
WHAT THE CUSTOMERS GOT (consumer group "notifications")
  Customers who got their emails in order:     37 of 100
  Customers who got their emails out of order: 63 of 100
  For example order-0001 should get [CREATED, PAID, SHIPPED], got [PAID, SHIPPED, CREATED]

RESULT: OUT OF ORDER. 63 of 100 customers got their emails in the wrong order, 38 of them SHIPPED before PAID.
```

Every event has a key now, and the shipping service saw every order in order. The notification
service did not. Follow the path: `NotificationListener.on` calls `CustomerNotifier.emailCustomer`:

```java
// Sending an email is slow. @Async hands it to a thread pool, so the Kafka consumer does not wait.
@Async
public void emailCustomer(OrderEvent event) {
```

The listener reads CREATED, PAID, SHIPPED in order, and hands each one to a different thread of
Spring's task executor (`task-1`, `task-2`, ...). From there they race. An email that takes 1 ms
overtakes one that takes 5 ms.

It also commits offsets too early. The listener returns as soon as the email is handed over, Spring
Kafka commits the offset, and the email has not been sent. If the service crashes now, those emails
are lost: the group will never read those records again.

**The fix:** remove `@Async` (and its import) from `CustomerNotifier`, and `@EnableAsync` (and its
import) from `KafkaOrderingApplication`: nothing else uses it.

```bash
./demo --scenario emails
```

```
WHAT THE CUSTOMERS GOT (consumer group "notifications")
  Customers who got their emails in order:     100 of 100
  Customers who got their emails out of order: 0 of 100

RESULT: OK. 100 of 100 customers got their emails in order.
```

If the emails are too slow, the fix is more partitions and more consumers (Task 6, step 4), not more
threads behind one consumer.

### Trap 2: the producer retries out of order

```bash
./check 5
```

```
  [FAIL] Idempotence: the order service's producer runs with enable.idempotence=true, acks=all and at most 5 requests in flight
           [enable.idempotence]
           Expecting value to be true but was false
  [FAIL] Idempotence: the broker tracks the order service's producer by producer id, which only an idempotent producer has
           [producers the broker tracks on idempotence-t5d-700a47-001-0]
           Expected size: 1 but was: 0 in:
```

Nobody wrote `enable.idempotence=false`. Look in `application.properties`:

```properties
# Faster: only the leader of the partition has to confirm a write.
spring.kafka.producer.acks=1
```

The Kafka client switches idempotence off when `acks` is not `all`, and says so only at INFO level,
which most applications (and this demo) do not show:

```
INFO  o.a.k.c.p.ProducerConfig - Idempotence will be disabled because acks is set to 1, not set to 'all'.
```

Why that breaks ordering: the producer sends up to 5 batches to a partition without waiting for the
answers (`max.in.flight.requests.per.connection=5`) and retries failures (`retries` is
2,147,483,647). If batch 1 fails with a timeout and batch 2 succeeds, the retry of batch 1 is written
after batch 2. Within one partition, with one key, PAID lands after SHIPPED. With idempotence on, the
broker gives the producer an id, checks a sequence number on every batch, and rejects a batch that
arrives out of sequence, so the order holds and a retry cannot write a duplicate.

The defaults of the Kafka 4.1 client, checked with `new ProducerConfig(...)` on the client this
project uses:

| Setting | Default | What it means |
|---|---|---|
| `acks` | `all` | the leader waits until every in-sync replica has the record |
| `enable.idempotence` | `true` | producer id + sequence numbers: no duplicates, no reordering on retry |
| `max.in.flight.requests.per.connection` | `5` | the most an idempotent producer may have |
| `retries` | `2147483647` | retry until `delivery.timeout.ms` (120,000 ms) runs out |
| `linger.ms` | `5` | wait up to 5 ms to fill a batch (it was 0 before Kafka 4.0) |

**The fix:** delete both lines (the comment and `spring.kafka.producer.acks=1`). The defaults are
already right. Then:

```bash
./demo --scenario key
./inspect
```

```
IDEMPOTENT PRODUCERS WRITING TO orders (the broker tracks each one by producer id)
  partition  producer id  epoch  last sequence
  ---------  -----------  -----  -------------
  orders-0   0            0      94
  orders-1   0            0      77
  orders-2   0            0      106
```

Producer id 0 wrote 95, 78 and 107 events (sequences start at 0). Before the fix this section said
"none".

### Trap 3: adding partitions moves keys

```bash
./demo --scenario resize
```

```
1. CREATED and PAID sent for 100 orders.
2. Partitions added: orders-resize now has 6.
3. SHIPPED sent by a producer that knows about the new partitions.

WHERE SHIPPED WENT, COMPARED WITH PAID
  PAID on -> SHIPPED on  orders
  ---------------------  ------
  partition 0 -> 0       16
  partition 0 -> 3       18
  partition 1 -> 1       17
  partition 1 -> 4       11
  partition 2 -> 2       22
  partition 2 -> 5       16

  For example order-0002: CREATED and PAID are on partition 2, SHIPPED is on partition 5.
  Two partitions means two consumers, and nothing orders one against the other.

RESULT: SPLIT. 45 of 100 orders have events on two partitions after going from 3 to 6 partitions.
```

`murmur2(key) % 3` and `murmur2(key) % 6` are different numbers for about half of the keys. A key
on partition 2 either stays on 2 or moves to 5 (2 + 3): the table shows exactly that pattern. Kafka
never moves the old records, so an order in flight has its first events on one partition and the
rest on another, read by different consumers. Task 1's bug is back, for every order that was in
flight at that moment.

It does not even happen at a clean moment. A running producer keeps using the old partition count
until it refreshes its metadata (`metadata.max.age.ms`, 300,000 ms = 5 minutes by default).

There is no code fix. Choose the partition count up front with headroom, or create a new topic with
more partitions and move producers and consumers over to it. Some consumers also check the state of
the order and park events that arrive too early.

### Check

```bash
./check 5
```

```
Task 5: Ordering traps a key does not fix
  [PASS] Adding partitions: an order in flight while partitions are added ends up with events on two partitions
  [PASS] Adding partitions: going from 3 to 6 partitions sends about half of 100 order ids to a different partition
  [PASS] Async: each email is sent on the Kafka consumer thread that received the event, not handed to another thread
  [PASS] Async: a slow PAID email does not let the SHIPPED email overtake it
  [PASS] Idempotence: the order service's producer runs with enable.idempotence=true, acks=all and at most 5 requests in flight
  [PASS] Idempotence: the broker tracks the order service's producer by producer id, which only an idempotent producer has
  6 of 6 pass
```

### How to say it in an interview

> "A key gives me order per key, but only if nothing else reorders. On the producer I keep
> idempotence on, which is the default since Kafka 3.0, and I check that nobody set `acks=1`,
> because that switches it off silently. On the consumer I process each record on the consumer
> thread before the offset is committed: no `@Async` or thread pool. For more throughput I add
> partitions and consumers. And I choose the partition count up front, because adding partitions
> changes `hash % partitions` and moves about half of the keys."

---

## Task 6: Consumer Lag

**The idea:** lag is how far a consumer group is behind the producers. Per partition: end offset
minus committed offset. Both numbers live on the broker.

### Step 1 and 2: watch it

Terminal 1:

```bash
./demo --scenario key --orders 10000 --pause
```

Terminal 2, as soon as the demo says "The consumers start in 20 seconds":

```bash
./inspect --watch
```

Before the consumers start:

```
LAG (end offset - committed offset = records the group has not processed yet)
  group          partition     committed offset  end offset  lag
  -------------  ------------  ----------------  ----------  -----
  notifications  orders-0      10220             19588       9368
  notifications  orders-1      10257             19764       9507
  notifications  orders-2      10046             19171       9125
  notifications  orders total                                28000
  shipping       orders-0      10220             19588       9368
  shipping       orders-1      10257             19764       9507
  shipping       orders-2      10046             19171       9125
  shipping       orders total                                28000
```

28,000 events written, none processed: lag 28,000 for both groups. Then the consumers start. Here
are a few of the snapshots, shortened to the time and the two `orders total` lines:

```
==== 00:10:51
  notifications  orders total                                28000
  shipping       orders total                                28000
==== 00:10:56
  notifications  orders total                                27000
  shipping       orders total                                25000
==== 00:11:00
  notifications  orders total                                25500
  shipping       orders total                                16000
==== 00:11:04
  notifications  orders total                                24000
  shipping       orders total                                5500
==== 00:11:09
  notifications  orders total                                23000
  shipping       orders total                                0
==== 00:11:15
  notifications  orders total                                21000
  shipping       orders total                                0
```

- **Shipping is done in about 15 seconds.** Three consumers, one per partition, 1 ms per event.
- **Notifications is still 21,000 behind.** One consumer for all three partitions, and every email
  takes up to 5 ms. It needs about two minutes. Same topic, same events, two very different lags:
  lag belongs to a **group**, not to a topic.
- **The lag goes down in steps of 500.** A consumer fetches up to `max.poll.records` records per poll
  (500 by default), the listener handles them one by one, and Spring Kafka commits once the whole
  batch is done. Between commits the broker does not know about the progress. If the service
  crashed half way through a batch, the next consumer would start at the last commit and handle
  those records again. That is why Kafka consumers are "at least once" and should be idempotent.
- Right after the start you may catch a group in state `PreparingRebalance`: the consumers are
  joining and nobody consumes yet. A new group waits 3 seconds for more members before it hands out
  partitions (`group.initial.rebalance.delay.ms`, 3,000 ms by default on the broker).

### Step 3: how `./inspect` gets the numbers

`ConsumerLag.of(admin, group, topic)` asks the broker two questions through the AdminClient:

```java
Map<TopicPartition, ListOffsetsResultInfo> ends = admin.listOffsets(latest).all().get();           // end offsets
Map<TopicPartition, OffsetAndMetadata> committed =
        admin.listConsumerGroupOffsets(group).partitionsToOffsetAndMetadata().get();             // the group's offsets
```

and subtracts. It never talks to a consumer. That is why monitoring tools can show lag for a group
whose consumers are all down: that is exactly when lag matters most.

### Step 4: more consumers, safely

In `application.properties`, set `notifications.concurrency=3` and run step 1 again:

```
==== 00:13:24
  notifications  orders total                                28000
  shipping       orders total                                26500
==== 00:13:29
  notifications  orders total                                23500
  shipping       orders total                                17500
==== 00:13:35
  notifications  orders total                                18000
  shipping       orders total                                4000
==== 00:13:40
  notifications  orders total                                14500
  shipping       orders total                                0
==== 00:13:47
  notifications  orders total                                8500
  shipping       orders total                                0
```

About three times faster, and every email is still in order: each of the three notification
consumers owns one partition, and all the events of an order are on one partition. That is the
difference with `@Async`: the work is split by partition, so by key, instead of record by record.

With `notifications.concurrency=6` you would get three more idle consumers, as in Task 4. Put it back
to 1 when you are done.

### Check

```bash
./check 6
```

```
Task 6: Consumer lag
  [PASS] Lag: while the shipping consumer of a partition is held, its lag equals the 5 events waiting for it
  [PASS] Lag: once the consumer catches up, the committed offset reaches the end offset and the lag is 0
  [PASS] Lag: lag belongs to a group, so notifications processes the same 5 events and its lag drops to 0
  3 of 3 pass
```

These passed from the start. Each test holds back the shipping consumer of partition 0, writes 5
events there and reads the lag with `ConsumerLag`, the same code `./inspect` uses: exactly 5 while
held, 0 for the notifications group at the same moment, and 0 for shipping once it is released.

### How to say it in an interview

> "Lag is the end offset of a partition minus the committed offset of a consumer group, summed over
> partitions if you want one number. I read both from the broker with the AdminClient, or let a tool
> like Burrow or the Kafka exporter for Prometheus do it, and I alert when lag keeps growing, not on
> a fixed number. To bring it down I make processing cheaper or add consumers, up to the number of
> partitions. Beyond that I need more partitions."

---

## Task 7: Compare and Explain

### The results

| Scenario | What it shows | Result |
|---|---|---|
| `./demo` | no key: events of one order on 3 partitions | OUT OF ORDER |
| `./demo --concurrency 1` | one consumer cannot restore an order that was never there | OUT OF ORDER |
| `./demo --scenario key` | key = order id: one partition per order | OK |
| `./demo --scenario emails` | before Task 5: `@Async` behind the listener | OUT OF ORDER |
| `./demo --scenario emails` | after Task 5: processed on the consumer thread | OK |
| `./demo --scenario resize` | 3 to 6 partitions: about half of the keys move | SPLIT |

### What breaks the order, and the fix

| Cause | Where | Fix |
|---|---|---|
| No key | producer | the entity id as key |
| A thread pool or `@Async` behind the listener | consumer | process on the consumer thread; scale with partitions |
| Idempotence off (`acks=1`, `retries=0`) | producer config | keep the Kafka 3.0+ defaults |
| Partitions added to a live topic | topic | plan the count up front, or migrate to a new topic |

### How to say it in an interview

> "Kafka guarantees order within a partition, not across a topic. To keep the events of one entity
> in order I give them the entity id as key, so they all go to one partition and one consumer reads
> them in order. Then I make sure nothing undoes that: the producer stays idempotent so retries
> cannot reorder, the consumer handles each record on its own thread before committing, and I never
> add partitions to a keyed topic that is in use. If I need more throughput, I scale with partitions
> and consumers, because a partition is the unit of parallelism."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```

This removes the Kafka container and everything in it: topics, offsets, consumer groups.
