# Interview Tasks — Kafka Keys and Ordering

> **In `start/`, `./check` FAILS on purpose: 15 of 25 checks pass.** Tasks 2, 4 and 5 turn the other
> 10 green. Tasks 1 and 6 have checks that pass from the start: they document how Kafka behaves.
> Tasks 3 and 7 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order. Every fix is followed by an inspection: a green test tells you the fix works,
the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not fix
`OrderEventPublisher.publishWithoutKey`: it stays broken so you can compare against it.

---

## Task 1: See It Break (15 min)

**Story:** *The shipping service was down for a deploy. When it came back it worked through the
backlog, and the warehouse says some orders were marked as shipped before they were paid, and some
shipped orders now show as "paid" again. Before you change anything, reproduce it and find out where
the order got lost.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many orders arrived out of order? Which kinds?
2. Read "WHERE THE EVENTS WENT". How many partitions does the topic have? Where did the three events
   of `order-0001` go? What is an offset, judging by the numbers?
3. Read "SHIPPING CONSUMERS". How many consumers does the shipping service run? How many of them
   did any work?
4. `./inspect --order order-0001`. What is the key of each event?
5. `./demo --concurrency 1`. One consumer reads all three partitions. Are the orders in order now?
6. Open `OrderEventPublisher` and `KeylessSpreadPartitioner`. What decides the partition of a
   record without a key? What does Kafka's own default partitioner do with it?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the bug)
- [ ] You can say what Kafka guarantees about order, and what it does not
- [ ] You can explain why one consumer reading three partitions does not fix it
- [ ] You can explain why "SHIPPED before PAID" also leaves orders in the wrong status
- [ ] You can explain why the demo needs `KeylessSpreadPartitioner` to show the bug quickly
- [ ] `KeylessOrderingIT` passes (3 checks)

**Hints:**
- The order you publish in is kept per partition, not per topic
- Look at the offsets: they count per partition, from 0

---

## Task 2: Fix It With a Key (10 min)

**Story:** *Every event of one order has to reach the shipping service in the order the order service
published it. Fix `OrderEventPublisher.publish`. Do not touch the consumer.*

**Acceptance Criteria** (`./check 2`)
- [ ] The 3 events of one order are sent with the order id as key and land on the same partition
- [ ] The partition is `murmur2(order id) % number of partitions`, the rule of Kafka's default
      partitioner
- [ ] In that partition the offsets of one order's events go up in the order they were sent
- [ ] 30 orders, one partition held back while the others finish: every order arrives in order
- [ ] `./demo --scenario key` prints `RESULT: OK`

**Hints:**
- `KafkaTemplate.send` has an overload with three arguments
- The fix is one argument. If you are writing more than one line, stop and think again

---

## Task 3: Inspect Partitions, Offsets and Keys (15 min)

**Story:** *Your fix passes the tests. Now prove you can read what Kafka did with it.*

**Steps:**
1. `./inspect`. How many records are in each partition of `orders`? What does "end offset" mean?
2. `./inspect --order order-0001`. Compare the events from your `./demo` run with the ones from
   `./demo --scenario key`. Which partition is the key on, and does the last line agree?
3. Which partition does `order-0042` go to? Find out without running the demo again.
4. Is "offset 187" enough to find one record in Kafka? What else do you need?
5. Terminal 1: `./demo --scenario key --pause`. Terminal 2, while it waits: `./inspect`. Who is in
   each consumer group? Run `./inspect` again once the consumers have started. What changed?
6. Why do the `shipping` and `notifications` groups have the same committed offsets after a run?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can define topic, partition, offset, key, broker, producer, consumer and consumer group in
      one sentence each
- [ ] You can predict the partition of a key
- [ ] You can explain what a committed offset is and who commits it

---

## Task 4: Partitions Are the Unit of Parallelism (15 min)

**Story:** *Someone set the shipping service to 5 consumers "for more speed". The topic has 3
partitions. Find out what the extra consumers do, and fix the configuration so that none of them sits
idle.*

**Acceptance Criteria** (`./check 4`)
- [ ] Every shipping consumer owns at least one partition, so no consumer sits idle
- [ ] The broker sees one member in group `shipping` for every partition of `orders`
- [ ] Each partition belongs to exactly one shipping consumer (already passing: keep it that way)
- [ ] `shipping` and `notifications` each get all 30 events (already passing: keep it that way)
- [ ] `./demo --scenario key` shows no idle consumer

**Hints:**
- `./inspect` during `./demo --pause` lists every member and its partitions
- There are two ways to make the numbers match. Which one is free, and which one has a cost you will
  meet in Task 5?

---

## Task 5: Ordering Traps a Key Does Not Fix (25 min)

**Story:** *Shipping is fine now. But customers complain that they get "your order has shipped"
before "your order has been paid", although every event has a key. And the platform team asks why
the broker cannot see an idempotent producer for the order service. Find both problems and fix
them. Then find out what happens if somebody adds partitions to `orders` next month.*

**Acceptance Criteria** (`./check 5`)
- [ ] Each email is sent on the Kafka consumer thread that received the event
- [ ] A slow `PAID` email does not let the `SHIPPED` email overtake it
- [ ] The order service's producer runs with `enable.idempotence=true`, `acks=all` and at most 5
      requests in flight
- [ ] The broker tracks the order service's producer by producer id
- [ ] Adding partitions moves keys (already passing: it documents a trap you cannot fix in code)
- [ ] `./demo --scenario emails` prints `RESULT: OK`
- [ ] You can say what `./demo --scenario resize` shows and how you would avoid it

**Hints:**
- `./demo --scenario emails`, then look at the class between `NotificationListener` and the email
  gateway
- Read `application.properties` line by line. One "optimisation" there switches something off, and
  the Kafka client only says so in an INFO log line
- The Kafka 4 client already has the safe defaults. You do not need to add anything

---

## Task 6: Consumer Lag (15 min)

**Story:** *On-call asks: "how far behind is the notification service?" Answer it with numbers from
the broker, then make the notification service catch up faster without breaking the order of
emails.*

**Steps:**
1. Terminal 1: `./demo --scenario key --orders 10000 --pause`. Terminal 2: `./inspect --watch`.
   What is the lag of each group before the consumers start?
2. Watch the lag after they start. Which group catches up first, and why? Why does the lag go down
   in steps of 500?
3. Read `ConsumerLag`. Which two numbers does it ask the broker for? Does it talk to the consumers?
4. Set `notifications.concurrency=3` and repeat step 1. What changes? Why is this safe for the order
   of emails, when `@Async` was not?
5. What would `notifications.concurrency=6` do?

**Acceptance Criteria** (`./check 6`, already passing: these tests document how lag works)
- [ ] You can define lag and say where both numbers come from
- [ ] You can explain why lag belongs to a consumer group, not to a topic
- [ ] You can name two ways to bring lag down, and the limit of each

---

## Task 7: Compare and Explain (10 min)

**Story:** *"Does Kafka guarantee ordering?" is the interview question. Collect the evidence, then
answer it.*

**Steps:**
1. Run `./demo`, `./demo --scenario key`, `./demo --scenario emails` and `./demo --scenario resize`
   and note the `RESULT` lines.
2. Fill in: Kafka guarantees order ___. To keep the events of one order in order you need ___ on the
   producer side and ___ on the consumer side.
3. List everything you saw that breaks the order even with a key.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can answer "does Kafka guarantee ordering?" in three sentences
- [ ] You can list three ways the order breaks even with a key, and the fix for each

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- Does Kafka guarantee the order of messages? (Only within one partition. Records in a partition get
  increasing offsets and every consumer reads them in that order. Across the partitions of a topic
  there is no order at all.)
- What does the message key do? (It picks the partition: the default partitioner computes
  `murmur2(key) % number of partitions`. Same key, same partition, so all events of one entity stay
  in order. A key is also what log compaction keeps the latest value for.)
- What happens to records without a key? (Since Kafka 2.4 the default partitioner is "sticky", and
  since 3.3 it is built into the producer: it fills a batch of about `batch.size` (16 KB) for one
  partition, then moves on. Over time the records spread over every partition, with no relation
  between them. Before 2.4 it was round robin per record.)
- What is an offset? (The position of a record in its partition, starting at 0. It only means
  something together with topic and partition. A consumer group's committed offset is the next record
  it will read.)
- What is a consumer group? (A set of consumers that share the work of reading a topic. Each partition
  is assigned to exactly one consumer of the group. Different groups are independent: each gets every
  record and has its own offsets.)
- 3 partitions, 10 consumers in one group: what happens? (3 consumers get one partition each, 7 sit
  idle. They are spares: if one of the 3 dies, a spare takes over its partition after a rebalance.
  The partition count is the upper limit of parallelism in a group.)
- How do you get more throughput, then? (More partitions, and as many consumers as partitions. Or
  make each record cheaper to process. Not a thread pool inside the listener: that breaks ordering
  and commits offsets for work that has not happened yet.)
- Why not just add partitions later? (Because `murmur2(key) % partitions` changes: about half of the
  keys move when you go from 3 to 6. An entity in flight ends up with events on two partitions, and
  for a while nothing orders them. Plan the count up front with headroom, or move to a new topic.)
- Can events with the same key still arrive out of order? (Yes. A thread pool or `@Async` inside
  the consumer. A producer with idempotence off, retries and more than one request in flight, where a
  retried batch lands after the next one. Adding partitions. A retry topic or a dead letter topic
  that is processed later. And a producer that sends the events from different instances without
  any order between them in the first place.)
- What does the idempotent producer do? (The broker gives the producer an id and checks a sequence
  number per partition on every batch. A duplicate from a retry is dropped, and a batch that arrives
  out of sequence is rejected and retried, so retries cannot create duplicates or reorder within a
  partition. It is on by default since Kafka 3.0, with `acks=all`, retries and up to 5 requests in
  flight.)
- How can it be switched off without anybody noticing? (Set `acks=1`, or `retries=0`, without
  setting `enable.idempotence`. The client turns idempotence off and only logs it at INFO. With
  `enable.idempotence=true` set explicitly, `acks=1` fails at startup instead, which is why some
  teams set it explicitly.)
- What is consumer lag? (End offset minus the group's committed offset, per partition. It is the
  number of records written that the group has not processed yet. Both numbers come from the broker,
  so you can measure lag without asking the consumer.)
- What do you do with an event that arrives too early? (Depends on the domain. Make the consumer
  check the state and park or retry the event. Carry a version or sequence number per entity and
  ignore anything older than what you have. Or design events that carry the full state, so the
  latest one wins.)

## Tips for Interviewers

- "Kafka guarantees ordering" is the most common confident wrong answer. Ask "across which
  partitions?"
- Ask the candidate to predict `./demo --concurrency 1` before running it. Many expect one consumer
  to fix the order. It does not, because the order across partitions was never there.
- In Task 4, a candidate who raises the partition count instead of lowering concurrency is not wrong,
  but ask what happens to the keys of a live topic. That is Task 5's third trap.
- In Task 5, watch whether they look for the `@Async` in the listener path or blame Kafka. "The key is
  there, so Kafka is wrong" is the trap.
- For senior candidates: ask why offsets were committed for emails that had not been sent yet in the
  `@Async` version, and what a crash at that moment would cost.
