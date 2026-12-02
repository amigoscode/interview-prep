# Guided Tasks — Virtual Threads

The same eight tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

All output below was copied from real runs on a laptop with 10 CPU cores and Java 25. Times, thread
numbers and the number of carrier threads (one per core) will differ on your machine. The counts of
requests in flight, the answers and the `RESULT` lines should match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See the Thread-per-Request Ceiling

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

### What you should see

```
Scenario: search | 200 searches at GET /api/fares?route=LHR-JFK, all at the same moment
Virtual threads: OFF | Tomcat: ThreadPoolExecutor: a pool of at most 20 platform threads, then a queue
The airline answers in 500 ms and allows 50 calls at once | DB pool: 20 connections, 2000 ms timeout

Requests in flight at once (peak):             20
Requests waiting in Tomcat's queue (peak):     181
Airline calls at once (peak):                  20
Served by:                                     20 platform threads (http-nio-auto-1-exec-1, http-nio-auto-1-exec-2 ... http-nio-auto-1-exec-20)
Carrier threads under them:                    none: a platform thread is an OS thread, it is not mounted on anything
Airline called from:                           20 platform threads (http-nio-auto-1-exec-1, http-nio-auto-1-exec-2 ... http-nio-auto-1-exec-20)
Platform threads in the JVM (peak):            62 (45 before the requests)
DB connections in use (peak):                  20 of 20
Requests waiting for a DB connection (peak):   0
Rate tables built during the run:              17 (10,757 KB)
Answers:                                       200 x 200 OK
A fast GET /api/routes sent during the load:   answered after 5,097 ms
Time taken:                                    5,201 ms

RESULT: QUEUED. 200 requests, at most 20 in flight.
```

Every search got an answer, so nothing looks broken. But only 20 were ever being worked on. The
other 180 (181 with the route list) sat in Tomcat's queue. 200 / 20 = 10 rounds of 500 ms = 5
seconds.

### What just happened

Spring MVC on Tomcat is **thread-per-request**: Tomcat takes a thread from its pool, and that thread
runs your controller, your service and your repository, from the first line to the response. Open
`application.properties`:

```properties
server.tomcat.threads.max=20
```

The default is 200. It is 20 here so the limit shows with 200 requests instead of 2,000.

Each request spends almost all of its 500 ms waiting for the airline. The thread waits with it. It is
a **platform thread**, a thin wrapper around an OS thread: the OS reserves about 1 MB of stack for
it, and the OS scheduler decides when it runs. While it waits for a socket it does nothing, and
nobody else can use it.

### The fast request

Look at the second-last line: `GET /api/routes` is one small query, a few milliseconds of work. It
took **5 seconds**, because it waited in the same queue as the searches. A slow dependency fills the
pool and every endpoint gets slow. That is the symptom in the story.

### Why not 10,000 threads?

You could set `threads.max=10000`. 10,000 OS threads means up to 10 GB of reserved stack, and an OS
scheduler switching between 10,000 threads that mostly do nothing. That is why the default is 200,
and why services built on blocking code needed many instances, or went reactive.

### Check

```bash
./check 1
```

```
Task 1: See the thread-per-request ceiling
  [PASS] Platform threads: 30 slow searches, Tomcat has 20 threads: 20 are in flight, the other 10 wait in Tomcat's queue
  [PASS] Platform threads: while all 20 threads wait for the airline, even a fast GET /api/routes waits in the same queue
  2 of 2 pass
```

These pass on purpose: they pin the ceiling down. They do not measure time. The airline in the tests
is a stub that holds every call at a gate until the test opens it, so the test can count exactly
what is in flight and what is queued.

---

## Task 2: Turn On Virtual Threads

### Before

```bash
./check 2
```

```
  [FAIL] Virtual threads: 50 slow searches are all in flight at the same moment. Tomcat's limit of 20 threads no longer applies
           Only 20 of 50 searches were in flight; 30 waited in Tomcat's queue for a free thread.
  [FAIL] Virtual threads: every request is served by a virtual thread
           5 of 5 requests were served by platform threads: [http-nio-auto-1-exec-14, http-nio-auto-1-exec-5, http-nio-auto-1-exec-6, http-nio-auto-1-exec-18, http-nio-auto-1-exec-12]
  0 of 3 pass
```

### The change

In `application.properties`:

```properties
spring.threads.virtual.enabled=true
```

That is the whole change. Leave `server.tomcat.threads.max=20` where it is.

### After

```bash
./demo
```

```
Virtual threads: ON | Tomcat: VirtualThreadExecutor: a new virtual thread for every request, no limit

Requests in flight at once (peak):             200
Requests waiting in Tomcat's queue (peak):     0
Airline calls at once (peak):                  20
Served by:                                     200 virtual threads (tomcat-handler-3, tomcat-handler-4 ... tomcat-handler-202)
Carrier threads under them:                    10 (ForkJoinPool-1-worker-1, ForkJoinPool-1-worker-2, ForkJoinPool-1-worker-3 ... ForkJoinPool-1-worker-10)
Airline called from:                           80 virtual threads, the request's own thread
Platform threads in the JVM (peak):            44 (37 before the requests)
DB connections in use (peak):                  20 of 20
Requests waiting for a DB connection (peak):   181
Rate tables built during the run:              80 (50,625 KB)
Answers:                                       80 x 200 OK, 120 x 503 DB_POOL_TIMEOUT
  for example:                                 503 HikariPool-1 - Connection is not available, request timed out after 2010ms (total=20, active=20, idle=0, waiti...
A fast GET /api/routes sent during the load:   answered after 2,019 ms
Time taken:                                    2,594 ms

RESULT: POOL EXHAUSTED. 120 of 200 searches failed: no database connection within 2000 ms (pool of 20).
```

The ceiling is gone: **200 in flight**, nothing in Tomcat's queue, 200 different virtual threads
named `tomcat-handler-N`, on 10 carrier threads. Tomcat's `threads.max` no longer applies: with
virtual threads Tomcat does not use a pool at all.

And 120 searches failed. Keep that for Task 4. First, understand what you turned on.

```bash
./check 2
```

```
  [PASS] Virtual threads: the 50 request threads run on a few carrier threads, platform threads of a ForkJoinPool, fewer than 50
  [PASS] Virtual threads: 50 slow searches are all in flight at the same moment. Tomcat's limit of 20 threads no longer applies
  [PASS] Virtual threads: every request is served by a virtual thread
  3 of 3 pass
```

---

## Task 3: Inspect Virtual Threads

### Step 1 and 2: a blocked virtual thread has no carrier

```bash
./inspect
```

```
WHILE 50 SEARCHES WAIT (a snapshot)
  Requests in flight                           50
  Requests waiting in Tomcat's queue           0
  Threads holding them                         50 virtual, 0 platform
  Virtual threads mounted on a carrier now     0 of 50
  Carriers they started on                     9 (ForkJoinPool-1-worker-1, ForkJoinPool-1-worker-2 ... ForkJoinPool-1-worker-10)
  Platform threads in the whole JVM            46

  Three of the request threads, as Thread.toString() prints them:
    VirtualThread[#273,tomcat-handler-8]/waiting
    VirtualThread[#274,tomcat-handler-9]/timed_waiting
    VirtualThread[#275,tomcat-handler-10]/timed_waiting
```

A running virtual thread prints its carrier after an `@`:
`VirtualThread[#52,tomcat-handler-0]/runnable@ForkJoinPool-1-worker-3`. These three print `waiting`
and no `@`: they are not on any carrier. **0 of 50 are mounted.** 50 requests are in progress and
not one carrier thread is busy with them.

### What a virtual thread is

- A virtual thread is a `java.lang.Thread`, but it is an object on the heap, scheduled by the JVM,
  not by the OS. Creating one costs about as much as creating a small object.
- To run, it is **mounted** on a **carrier thread**: a platform thread of a `ForkJoinPool` that the
  JVM keeps for this. By default there is one carrier per CPU core.
- When the code blocks (a socket read, `Thread.sleep`, a `ReentrantLock`, a `BlockingQueue`, and on
  Java 24+ `synchronized`), the JVM copies the virtual thread's stack to the heap and **unmounts** it.
  The carrier is free and runs another virtual thread.
- When the answer arrives, the virtual thread is scheduled again and mounted, maybe on another
  carrier, and carries on from the same line.

So "blocking" stops being expensive. A request waiting for the airline costs a few KB of heap, not an
OS thread. You keep the simple one-thread-per-request code, with no pool to size.

The stack of a waiting request shows it, in `./inspect`:

```
  Where the first one is waiting (top of its stack):
    java.lang.VirtualThread.park
    java.lang.System$1.parkVirtualThread
    java.util.concurrent.locks.LockSupport.park
    java.util.concurrent.CompletableFuture$Signaller.block
    com.amigoscode.virtualthreads.airline.HttpAirlineClient.quote
```

`VirtualThread.park`: unmounted, waiting for the airline's answer. The code above it is ordinary
blocking code. Nothing in `HttpAirlineClient` knows about virtual threads.

### Step 3 and 4: carriers and platform threads

The carriers are named `ForkJoinPool-1-worker-N`, and there are 10 of them: one per core. Compare
with platform threads:

```bash
./inspect --virtual off
```

```
WHILE 50 SEARCHES WAIT (a snapshot)
  Requests in flight                           20
  Requests waiting in Tomcat's queue           30
  Threads holding them                         0 virtual, 20 platform
  Platform threads in the whole JVM            63
```

20 platform threads, each holding one request. With virtual threads: 50 requests, and 46 platform
threads in the whole JVM (the carriers, Tomcat's acceptor and poller, HikariCP, JFR, Maven).

### Step 5: CPU-bound work

```bash
./demo --scenario cpu
```

```
Scenario: cpu | 200 requests at GET /api/cpu, all at the same moment | 10 CPU cores
Each request hashes a value 500,000 times: pure computation, no waiting.

                                 Platform threads       Virtual threads
  In flight at once (peak)       20                     10
  Answers                        200 x 200 OK           200 x 200 OK
  Time taken                     1,023 ms               958 ms

RESULT: NO GAIN. CPU-bound work took 1,023 ms on platform threads and 958 ms on virtual threads: both are limited by 10 CPU cores.
```

The same time (run it twice: the order flips). 10 cores do 10 things at once, whatever you call the
threads. And look at "In flight": only **10** on virtual threads. A virtual thread that never blocks
never unmounts. It keeps its carrier until it is done. Virtual threads help when threads **wait**.

### Step 6: the tests

```bash
./check 3
```

```
  [PASS] Unmount: 1,000 virtual threads are blocked at the same moment, and not one of them is holding a carrier thread
  [PASS] Carriers: those 1,000 virtual threads ran on a handful of carrier threads (about one per CPU core), not on 1,000 OS threads
  2 of 2 pass
```

### What to take away

- Virtual threads do not make a request faster. They make waiting cheap, so many more requests can
  wait at the same time.
- One carrier per core by default. A blocked virtual thread is unmounted and holds no carrier.
- CPU-bound work gains nothing.

---

## Task 4: Fix the New Bottleneck: the Connection Pool

### Step 1: what failed

From Task 2: `120 x 503 DB_POOL_TIMEOUT`, and `Requests waiting for a DB connection (peak): 181`.
Even `GET /api/routes` took 2 seconds: it waited for a connection too.

### Step 2: what the connections are doing

`./inspect` again, a few lines further down:

```
  HikariCP connections                         active 20, idle 0, requests waiting for one 30
  Postgres sessions of this app, by state      idle in transaction: 20
```

Postgres sees 20 sessions **idle in transaction**: a transaction is open and the database is waiting
for the next statement. Nothing is running in the database. The connections are held by requests
that are waiting for the **airline**.

Open `FareService.search`:

```java
@Transactional
public FareQuote search(String routeCode, String currency) {
    Route route = routes.find(routeCode)...;      // the transaction takes a connection here
    AirlineQuote quote = askAirline(route.code()); // 500 ms, connection still held
    ...
    searches.save(fare);                           // INSERT
    return fare;
}                                                  // commit: the connection goes back
```

A `@Transactional` method takes a connection when the transaction starts and gives it back at commit.
So every search held one for 500 ms. With 20 Tomcat threads and 20 connections, at most 20 requests
could ask, so nobody ever waited. The thread pool was protecting the connection pool. Virtual
threads removed that protection: 200 requests ask for 20 connections, 180 wait, and after 2 seconds
(`spring.datasource.hikari.connection-timeout=2000`) HikariCP gives up with
`SQLTransientConnectionException`.

### Step 3: the obvious fix

```bash
./demo --pool-size 200 --airline-ms 3000
```

```
Airline calls at once (peak):                  59
DB connections in use (peak):                  100 of 200
Requests waiting for a DB connection (peak):   101
Answers:                                       50 x 200 OK, 150 x 503 AIRLINE_BUSY
RESULT: AIRLINE OVERLOADED. 150 of 200 searches were refused by the airline with 429: it allows 50 calls at once, it got 59.
```

The pool asked for 200 connections and got **100**: Postgres refused the rest
(`./inspect` prints `Postgres max_connections 100`). And with more requests getting through, the next
limit appeared: the airline. A bigger pool is not the fix:

- `max_connections` is shared by every instance of your service. 4 instances x 200 = 800.
- Each Postgres connection is a process with its own memory. Hundreds of active connections make
  the database slower, not faster.
- The connections were not doing anything. The problem is holding them, not having too few.

### The fix

Delete the `@Transactional` annotation from `search`, and its import
(`org.springframework.transaction.annotation.Transactional`). Change nothing else.

Without a transaction, `routes.find` borrows a connection, runs the SELECT, and gives it straight
back. The airline call holds nothing. `searches.save` borrows one for the INSERT.

Does this search need a transaction? It has one write. If it had several writes that must succeed
or fail together, you would do the slow call **first**, then call a short `@Transactional` method on
another bean for the writes. The rule: never hold a transaction (and its connection, and its locks)
across a call to something slow.

### After

```bash
./inspect
```

```
  HikariCP connections                         active 0, idle 20, requests waiting for one 0
  Postgres sessions of this app, by state      idle: 20
```

50 searches waiting for the airline, **0 connections held**.

```bash
./demo
```

```
Requests in flight at once (peak):             124
Airline calls at once (peak):                  57
DB connections in use (peak):                  20 of 20
Requests waiting for a DB connection (peak):   30
Answers:                                       50 x 200 OK, 150 x 503 AIRLINE_BUSY
  for example:                                 503 The airline answered 429 Too Many Requests for LHR-JFK
A fast GET /api/routes sent during the load:   answered after 23 ms
Time taken:                                    562 ms

RESULT: AIRLINE OVERLOADED. 150 of 200 searches were refused by the airline with 429: it allows 50 calls at once, it got 57.
```

No more `DB_POOL_TIMEOUT`, and the route list is fast again (23 ms). Some requests still wait for a
connection for a moment (30 at the peak), but only for a few milliseconds each. The next limit is
the airline. That is Task 5.

```bash
./check 4
```

```
  [PASS] Pool: while 30 searches wait for the airline, none of them is holding a database connection
  [PASS] Pool: 30 searches at the same moment, a pool of 10 connections: every search gets a fare, none times out waiting for a connection
  [PASS] Pool: every search is still saved, with its price and the thread that served it
  3 of 3 pass
```

---

## Task 5: Limit the Airline Calls, Not the Threads

**The idea:** the airline allows 50 calls at once. Before, Tomcat's 20 threads kept you under it by
accident. Now you need a limit on purpose, on the airline call only, so everything else stays
unlimited.

### Before

`./check 5`: 2 of 4 pass.

```
  [FAIL] Airline limit: all 15 get a fare. A search over the limit waits for a free slot instead of failing
           [failed searches]
           Expecting empty but was: "10 of 15 searches failed, for example: 503 {"code":"AIRLINE_BUSY","message":"The airline answered 429 Too Many Requests: 9 calls were in progress, it allows 5"}"
  [FAIL] Airline limit: 15 searches at once, the airline allows 5: it never has more than 5 calls in progress
           The airline had 15 calls in progress at the same moment. It allows 5.
```

### The change

In `FareService`, replace the `int maxAirlineCalls` field with a `Semaphore`:

```java
private final Semaphore airlineCalls;
```

In the constructor, replace `this.maxAirlineCalls = maxAirlineCalls;` with:

```java
this.airlineCalls = new Semaphore(maxAirlineCalls);
```

And replace `askAirline`:

```java
private AirlineQuote askAirline(String route) {
    try {
        airlineCalls.acquire();
    } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new AirlineUnavailableException("Interrupted while waiting for a free airline call", e);
    }
    try {
        return airline.quote(route);
    } finally {
        airlineCalls.release();
    }
}
```

Imports: `java.util.concurrent.Semaphore` and
`com.amigoscode.virtualthreads.airline.AirlineUnavailableException`.

- `acquire()` takes one of the 50 permits, or **waits** until one is free. On a virtual thread that
  wait unmounts it: the 51st request costs nothing while it waits its turn.
- `release()` is in `finally`. If `quote` throws and the permit is not given back, the limit shrinks
  by one for ever. After 50 failures nobody can call the airline again.
- The call still runs on the request's own thread. Nothing is handed anywhere.

`tryAcquire()` (no waiting) would answer "busy" instead of waiting. `tryAcquire(5, SECONDS)` is a
good production choice: wait, but not for ever.

### After

```bash
./demo
```

```
Requests in flight at once (peak):             200
Airline calls at once (peak):                  50
Served by:                                     200 virtual threads (tomcat-handler-3, tomcat-handler-4 ... tomcat-handler-202)
Airline called from:                           200 virtual threads, the request's own thread
Platform threads in the JVM (peak):            44 (37 before the requests)
Rate tables built during the run:              200 (126,562 KB)
Answers:                                       200 x 200 OK
A fast GET /api/routes sent during the load:   answered after 32 ms
Time taken:                                    2,138 ms

RESULT: OK. 200 requests in flight at once on 10 carrier threads, at most 50 at the airline.
```

All 200 in flight, exactly 50 at the airline, 2.1 seconds instead of 5.2 in Task 1, and the route
list answers in 32 ms during the load.

```bash
./check 5
```

4 of 4 pass.

---

## Task 6: Inspect the Limits

### Step 1: the pool now

From Task 4: `active 0, idle 20` while 50 searches wait. 20 connections served all 200 searches,
because each one is held for a few milliseconds. Pool size is about how long you hold a connection,
not how many requests you have. HikariCP's own guidance is a small pool, about twice the number of
the database's CPU cores, not the number of threads.

### Step 2: why not 200 connections

You saw it: Postgres stopped at 100 (`max_connections`), and that limit is shared by every instance
of the service and every other client. Each connection is a Postgres process with its own memory,
and more active queries than database cores just queue inside Postgres instead of in your pool.

### Step 3: the thread-pool way

```bash
./demo --scenario pooled
```

```
Requests in flight at once (peak):             200
Airline calls at once (peak):                  50
Served by:                                     200 virtual threads (tomcat-handler-3, tomcat-handler-4 ... tomcat-handler-202)
Airline called from:                           50 platform threads (airline-pool-1, airline-pool-2 ... airline-pool-50)
Platform threads in the JVM (peak):            94 (38 before the requests)
Answers:                                       200 x 200 OK

RESULT: POOLED. 200 requests in flight at once, but every airline call was handed to one of 50 pooled platform threads.
```

`PooledFareController` hands each call to `Executors.newFixedThreadPool(50)` and waits on the
`Future`. It also limits the airline to 50. What it brings back:

- **50 more platform threads** (94 at the peak instead of 44), sized by hand.
- **A hidden unbounded queue** in front of the pool. Nothing tells you how long it is.
- **Two threads per request.** The request's virtual thread is parked on `Future.get()` while a pool
  thread makes the call. Anything the request thread carries in a `ThreadLocal` (a trace id in the
  logging MDC, the security context, the current transaction) is not on the pool thread.

That is the rule: **do not pool virtual threads**. A pool exists to reuse expensive threads and to
cap concurrency. Virtual threads are not expensive, so cap the resource instead, with a `Semaphore`
or the resource's own pool (HikariCP is the semaphore for connections). `./check 5` has a test for
it: with the thread pool, "called on the request's own virtual thread" fails.

### Step 4: `@Async`

`./inspect` and `./inspect --virtual off`, the SETTINGS block and the last lines:

```
  @Async and applicationTaskExecutor           SimpleAsyncTaskExecutor: a new virtual thread for every task, no limit
  An @Async method ran on                      VirtualThread[#811,task-2]/runnable@ForkJoinPool-1-worker-6

  @Async and applicationTaskExecutor           ThreadPoolTaskExecutor: a pool of 8 platform threads, unbounded queue
  An @Async method ran on                      Thread[#747,task-1,5,com.amigoscode.virtualthreads.demo.Inspect]
```

`spring.threads.virtual.enabled=true` changes more than Tomcat: Spring Boot's `applicationTaskExecutor`
(used by `@Async`) becomes a `SimpleAsyncTaskExecutor` that starts a virtual thread per task, and has
**no limit**. Before, it was 8 threads and a queue. If an `@Async` method calls something scarce,
set `spring.task.execution.simple.concurrency-limit` or put a `Semaphore` around the call.

### Step 5: where the time goes

`./demo --virtual off`: `Time taken: 5,244 ms` and `RESULT: QUEUED`. With virtual threads:
2,138 ms. 200 searches / 50 airline calls at once = 4 rounds of 500 ms = 2 seconds. The airline is
now the limit, and it should be: it is the real one.

### What to take away

The pool of 20 platform threads was limiting four things at once without anybody deciding it: the
requests, the connections, the airline calls and the number of rate tables. Virtual threads remove
the accidental limit. Every scarce resource needs its own, explicit one.

---

## Task 7: Fix the ThreadLocal Cache

### Before

Look at one line of the `./demo` output you already have, with and without virtual threads:

```
Rate tables built during the run:              200 (126,562 KB)        (virtual threads)
Rate tables built during the run:              17 (10,757 KB)          (./demo --virtual off)
```

Open `ExchangeRates`:

```java
private static final ThreadLocal<RateTable> TABLE = ThreadLocal.withInitial(RateTable::build);
```

A `ThreadLocal` gives each thread its own copy. With a pool of 20 reused threads that means at most
20 tables, built once and used for years. A virtual thread serves one request and ends, so every
request builds a 650 KB table, uses it once and throws it away: 124 MB of garbage for 200 searches.
With a million virtual threads it is not only garbage: each live thread holds its own copy.

```
  [FAIL] ThreadLocal: 20 searches on virtual threads build the rate table at most once, not once per request
           20 searches built the rate table 20 times (12,656 KB). Each virtual thread serves one request, so a ThreadLocal is never reused.
```

### The change

Why was it a `ThreadLocal` at all? Usually because the object is not thread-safe (like
`SimpleDateFormat`) or someone assumed it was not. Open `RateTable`: every field is `final` and
nothing writes to the array after the constructor. It is read-only, so one table can be shared by
every thread. In `ExchangeRates`:

```java
private final RateTable table = RateTable.build();

public BigDecimal fromUsd(long usdCents, String currency) {
    return table.fromUsd(usdCents, currency);
}
```

If the object really is not thread-safe: make it immutable (`DateTimeFormatter` instead of
`SimpleDateFormat`), create it per use if it is cheap, or keep a small bounded pool of the objects,
not of threads.

### After

```
Rate tables built during the run:              0 (0 KB)
RESULT: OK. 200 requests in flight at once on 10 carrier threads, at most 50 at the airline.
```

`./check 7`: 3 of 3 pass.

### `ThreadLocal` and `ScopedValue`

A `ThreadLocal` still works on virtual threads. Using one to **pass request data** down a call (the
current user, a trace id) is fine. Using one as a **cache** is the mistake. For passing data, Java 25
has `ScopedValue` (JEP 506, final in Java 25: no `--enable-preview`):

```java
static final ScopedValue<String> CUSTOMER = ScopedValue.newInstance();

ScopedValue.where(CUSTOMER, "alice").run(() -> service.search(...));   // CUSTOMER.get() inside
```

It is immutable, it ends with the `run`, and it cannot leak into the next task. (Structured
concurrency, `StructuredTaskScope`, is still a preview in Java 25.)

---

## Task 8: Inspect Pinning, and Decide

### Step 1: what pins on Java 25

```bash
./demo --scenario pinning
```

```
Scenario: pinning | Java 25+36-LTS | 20 virtual threads per case, each blocks for 100 ms | 10 CPU cores, so 10 carrier threads
Pinned: the virtual thread could not unmount while it was blocked, so it held on to its carrier thread.
Every pinned block is recorded with JFR (event jdk.VirtualThreadPinned), in this JVM.

  Case                                           Pinned   Time      Why, as JFR reports it
  --------------------------------------------   ------   -------   ----------------------
  synchronized, Thread.sleep inside              0        108 ms
  synchronized, Object.wait inside               0        106 ms
  ReentrantLock, Thread.sleep inside             0        110 ms
  Thread.sleep inside a static initializer       10       110 ms    VM call to SlowStaticInit.<clinit> on stack
                                                                    Waited for initialization of SlowStaticInit by another thread
  Thread.sleep in a callback from native code    20       220 ms    Native or VM frame on stack

RESULT: synchronized does NOT pin on Java 25 (JEP 491). Still pinned: blocking inside a static initializer; blocking in a callback from native code.
```

**Pinning** means a virtual thread blocks but cannot unmount, so it keeps its carrier busy. With
one carrier per core, 10 pinned threads stop every other virtual thread in the JVM.

- **`synchronized`: 0.** On Java 21 to 23 a virtual thread that blocked inside `synchronized` was
  pinned, which is why so much advice says "replace `synchronized` with `ReentrantLock`". Java 24
  (JEP 491) changed the JVM's monitors so it can unmount. We ran the same check on Java 21: one pinned
  event for one thread sleeping inside `synchronized`. On Java 25: none. `Object.wait()` does not pin
  either.
- **Static initializer: still pins.** 20 threads touched the same class. One ran its slow static
  initializer, pinned. The others waited for it to finish, also pinned. JFR saw 10, one per carrier:
  **every carrier was blocked**, and the other 10 virtual threads could not even start until the
  initializer was done.
- **Native callback: still pins.** The case calls C's `qsort` through the Foreign Function API, and
  `qsort` calls back into Java, which sleeps. The JVM cannot move a native frame to the heap, so the
  thread stays mounted. 20 threads on 10 carriers ran in two rounds: 220 ms instead of 110.

(On Windows, if `qsort` cannot be found, the native case says "skipped".)

### Step 3 and 4: the tests

```bash
./check 8
```

```
  [PASS] Java 25: Object.wait() inside synchronized does not pin either
  [PASS] Java 25: a virtual thread that blocks inside synchronized is not pinned (JEP 491, since Java 24)
  [PASS] Java 25: a virtual thread that blocks inside a static initializer is still pinned
  3 of 3 pass
```

They do not measure time. They start a JFR `RecordingStream` in the test's own JVM, block a virtual
thread on a latch in each way, and count the `jdk.VirtualThreadPinned` events.

### Step 5: pinning in the real application

The PINNING section of `./inspect`, in Task 3 (before the pool fix):

```
PINNING (JFR event jdk.VirtualThreadPinned, recorded during this run)
  80 pinned blocks:
    13 x Freeze or preempt failed (2) | at com.zaxxer.hikari.pool.HikariPool.createTimeoutException
    6 x Waited for initialization of java.sql.SQLTransientConnectionException by another thread | at com.zaxxer.hikari.pool.HikariPool.createTimeoutException
    29 x Freeze or preempt failed (2) | at org.codehaus.mojo.exec.URLClassLoaderBuilder$ExecJavaClassLoader.loadClass
    ...
```

And after all the fixes (some runs show none at all):

```
  6 pinned blocks:
    6 x Waited for initialization of java.util.concurrent.LinkedTransferQueue$DualNode by another thread | at com.zaxxer.hikari.util.ConcurrentBag.borrow
```

All of them happened the first time a class was loaded or initialized: 30 requests timed out at
the same moment and all needed `SQLTransientConnectionException`, used for the first time in that
JVM. ("Freeze or preempt failed" is the JVM saying it could not unmount the thread at that point,
here while a class was being loaded.) It happens once per class per JVM: the second time the same
code runs, it is gone. Pinning to worry about is pinning that repeats on every request.

### Step 6: how to find it on Java 25

`-Djdk.tracePinnedThreads` was removed in Java 24: on Java 25 the flag does nothing. Use JFR:

```bash
java -XX:StartFlightRecording:filename=app.jfr,settings=profile -jar app.jar
jfr print --events jdk.VirtualThreadPinned app.jfr
```

The event has the stack trace and, since Java 24, a `pinnedReason`.

### Step 7: decide

**Virtual threads help** when requests spend their time **waiting**: HTTP calls to other services,
JDBC, a message broker. Many waiting requests, written as plain blocking code.

**They do not help** with CPU-bound work, and they do not make a slow dependency faster: the airline
still takes 500 ms. They also do not remove limits; they move them to the pool, the database and the
partner API, where you must add them on purpose.

**Compared with WebFlux.** Both let a few OS threads serve thousands of waiting requests. WebFlux
gets there by never blocking: `Mono` and `Flux` everywhere, reactive drivers (R2DBC instead of JDBC),
and stack traces that show the framework instead of your code. Virtual threads get there with the
code you already write. Choose WebFlux when you need streaming and backpressure end to end, or the
code is already reactive. For a typical Spring MVC service on Java 21+, turn on virtual threads.

### How to say it in an interview

> "A virtual thread is a Java thread scheduled by the JVM instead of the OS. It runs on a small pool
> of carrier threads, one per core, and when it blocks on I/O the JVM unmounts it, so the carrier
> can run someone else. That makes blocking cheap, so we keep simple thread-per-request code without
> a 200-thread limit. In Spring Boot it is one property, `spring.threads.virtual.enabled`. It does
> not make anything faster, and CPU-bound work gains nothing. What changes is that the thread pool no
> longer limits concurrency, so the limits move to the real resources: I would make sure nothing
> holds a database connection across a slow call, put a semaphore around rate-limited dependencies
> instead of a thread pool, and never use a ThreadLocal as a cache. On Java 25, `synchronized` no
> longer pins; class initializers and native frames still do, and JFR's `jdk.VirtualThreadPinned`
> event shows where."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
