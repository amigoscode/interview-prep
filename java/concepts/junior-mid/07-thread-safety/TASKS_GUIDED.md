# Guided Tasks — Thread Safety in Spring Beans

The same ten tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

All the output below was copied from real runs and shortened to the lines that matter. **The exact
numbers differ per run and per machine**: how many visits are lost, which customer gets whose
receipt, the timings, the thread names and the `@1a2b3c` object ids. The `RESULT` line and the pass
counts should match.

**Before you start:** `cd start`. No Docker, no database: everything this project needs is the JDK.

---

## Task 1: See the Lost Visits

No code in this task. You are collecting evidence.

```bash
./demo
```

```
Scenario: counter | requests: 1,000 | in flight at the same time: 64
Every request is POST /api/visits. Each one calls VisitCounter.hit() once: one more visit.

Requests sent:                     1,000
Answered 200 OK:                   1,000
Counter says:                      934
Lost:                              66

RESULT: LOST UPDATES. 1,000 requests were answered 200 OK, but the counter says 934. 66 visits are missing, and nothing failed.
```

1,000 times "200 OK", and 66 visits are gone. Run it again: a different number is lost each time.
That is the first sign of a thread-safety bug: the result is wrong, and wrong in a different way on
every run. (If your machine prints `RESULT: OK`, send more: `./demo --requests 20000`. That lost
923 here.)

Now `./demo --threads 1`: the same 1,000 requests, one at a time. It prints `Lost: 0` and
`RESULT: OK. 1,000 requests, and the counter says 1,000.` The code is only wrong when two requests
are inside it at the same time.

### Find it in the code

Open `VisitCounter`:

```java
@Service
public class VisitCounter {

    private int count;

    public void hit() {
        count++;
    }
```

Two facts make this a bug.

**Fact 1: there is one `VisitCounter`.** `@Service` makes it a Spring bean, and the default scope
is **singleton**: Spring creates one object and gives that same object to everybody. Tomcat runs
every request on its own thread (up to 200 at a time by default), so all those threads read and
write the same `count` field.

**Fact 2: `count++` is not one step.** It is three: READ `count`, ADD 1, WRITE the result. A thread
can be interrupted between any two, and on several cores two threads really run them at the same
instant.

| Time | Thread A | Thread B | `count` |
|---|---|---|---|
| 1 | reads `count`: **41** | | 41 |
| 2 | | reads `count`: **41** | 41 |
| 3 | adds 1: 42 | adds 1: 42 | 41 |
| 4 | writes **42** | | 42 |
| 5 | | writes **42** | 42 |

Two visits, and the counter went up by one: a **lost update**, the same anomaly as in the
[Locking](../08-locking/) project, with a field in memory instead of a row. Nothing failed because
nothing went wrong from Java's point of view: each thread read an `int`, added 1 and wrote an
`int`. No exception, no log line. The only symptom is a number that is too low.

### Why the tests did not catch it

```bash
./check
```

```
Baseline: one thread, one request at a time (passes from the start, must stay green)
  [PASS] One thread: page views are counted per page
  [PASS] One thread: a shipping label reads 'Ships on 05 Mar 2026'
  ...
  12 of 12 pass
```

Twelve green tests on a project with six thread-safety bugs. They all use one thread, and every
bean here is correct with one thread. That is why these bugs reach production. Further down, 11
checks fail: the ones that use several threads at once. In total 18 of 29 pass.

`./check 1` prints 2 of 2. These pass on purpose. They pin down the cause: 8 requests at the same
moment are served by ONE controller and ONE `VisitCounter`.

---

## Task 2: Fix the Counter

**The idea:** make read-add-write one step that no other thread can get into the middle of.

`./check 2` starts at 0 of 2: "800,000 visits were recorded, but the counter says 336,950. 463,050
visits were lost." More than half the visits are lost when threads do nothing but count. (There is
no place inside `count++` where a test could pause a thread, so these tests use numbers: 8 threads
that start together and make 100,000 calls each, 5 times over.)

### The change

In `VisitCounter`, replace the `int` with an `AtomicInteger`
(`import java.util.concurrent.atomic.AtomicInteger;`):

```java
private final AtomicInteger count = new AtomicInteger();

public void hit() {
    count.incrementAndGet();
}
```

`count()` now returns `count.get()`, and `reset()` calls `count.set(0)`.

- `incrementAndGet()` does the read, the add and the write as **one atomic operation**. No other
  thread can see or change the value in the middle.
- The field is now `final`. The reference always points at the same `AtomicInteger`. Only the
  number inside it changes, and it changes safely.

`./demo` now prints `Lost: 0` and `RESULT: OK`. `./check 2` prints 2 of 2.

---

## Task 3: Inspect the Counter

### Step 1: what is shared?

```bash
./inspect
```

The first table lists every bean with a verdict for each field. The rows that matter now:

```
  bean                  scope      field            type                     verdict  why
  --------------------  ---------  ---------------  -----------------------  -------  ---------------------------------------------------------------------------
  volatileVisitCounter  singleton  count            volatile int             MUTABLE  not final. volatile makes writes visible, it does not make ++ one step
  visitCounter          singleton  count            AtomicInteger            CAREFUL  thread-safe type. One call is atomic, two calls in a row are not
```

Before your fix the `visitCounter` row said
`int  MUTABLE  not final: every request thread can write it`. `MUTABLE` means a request thread can
change this while another is using it: a field that is not `final` is the first thing to look for.
Now it says `CAREFUL`, not `OK`: an `AtomicInteger` is safe as long as every update is **one
call**. Two calls in a row (`if (count.get() < 10) count.incrementAndGet()`) are a race again. That
is Task 4.

### Step 2: who serves the requests?

The second table in the same output:

```
THREADS: 8 requests to GET /api/whoami at the same moment. Who served each one?

  request  thread  controller (singleton)     service (singleton)   request-scoped bean  prototype bean
  1        exec-1  WhoAmIController@2ffc11f9  VisitCounter@f8ceee9  RequestInfo #3       PrototypeHelper #1
  2        exec-4  WhoAmIController@2ffc11f9  VisitCounter@f8ceee9  RequestInfo #6       PrototypeHelper #1
  ...
  8 requests were served by 8 different threads.
  They all used 1 WhoAmIController and 1 VisitCounter: the fields of a singleton are shared by every thread.
```

Eight Tomcat threads (`exec-1` to `exec-8`), one `WhoAmIController@2ffc11f9`, one
`VisitCounter@f8ceee9`: the number after the `@` identifies the object, and it is the same in every
row. Keep this picture in your head. (The last two columns are for Task 7.)

### Steps 3 and 4: "just make it volatile"

Open `VolatileVisitCounter`: the broken counter with one extra word, `private volatile int count;`.
`./demo --scenario volatile` prints:

```
RESULT: LOST UPDATES. 1,000 requests were answered 200 OK, but the counter says 936. 64 visits are missing, and nothing failed.
```

Just as broken. There are two separate problems with shared state:

- **Visibility**: when thread A writes a value, does thread B see it the next time it reads?
  Without help, not always: a thread may keep working with an old copy.
- **Atomicity**: can several steps happen as one, with no other thread in between?

`volatile` solves visibility only. Two threads both read the *latest* value, 41. It is the same
value, and they both write 42.

| | Visibility | Atomicity of `count++` |
|---|---|---|
| plain `int` | no | no |
| `volatile int` | yes | **no** |
| `AtomicInteger` | yes | yes |
| `synchronized` block | yes | yes |

### Step 5: what volatile is for

A value that one thread writes and others only read, where the new value does not depend on the old
one. The classic case is a flag: a `private volatile boolean shuttingDown` that `stop()` sets to
`true` and `accepts()` reads. One plain write, plain reads, no read-then-write: nothing to get in
between.

### Step 6: how AtomicInteger does it, and LongAdder

`incrementAndGet()` takes no lock. It uses **compare-and-set**, a single CPU instruction: "write
42, but only if the value is still 41". If another thread got there first, it reads again and
retries: optimistic locking, done by the processor.

`AtomicLong` is the same for `long`. `LongAdder` is for a counter that very many threads increment
and that is read rarely, such as a metrics counter: it keeps several cells and adds them up when
you ask, so threads do not fight over one value. For a visit counter `AtomicInteger` is fine.

`./check 3` prints 1 of 1: it documents that a volatile counter still loses visits.

---

## Task 4: Fix the Maps

Two beans, three steps. Do them in order and look in between.

### Before

```bash
./demo --scenario pages
```

```
Every page is viewed exactly once, so the map should end up with one entry per request.
...
Pages the map says it holds:       4,713   (size())
Pages you can actually look up:    4,998
Pages that vanished:               2   (for example page-2126)

RESULT: LOST ENTRIES. 2 of 5,000 pages were answered 200 OK and are not in the map.
RESULT: CORRUPTED MAP. size() says 4,713, but 4,998 pages can be looked up.
```

`./demo --scenario hot-page` (every request views `home`) and `./demo --scenario price-cache`
(every request asks for the price of `ps5`, from a 50 ms supplier) print:

```
RESULT: LOST UPDATES. 1,000 requests viewed 'home', but the map says 899. 101 views are missing.
RESULT: DUPLICATE WORK. 50 requests for the same price made 50 calls to the supplier. 49 of them were wasted.
```

`./check 4` prints 0 of 4.

### Step 1: a map that survives several threads

Open `PageViewStats`: `private final Map<String, Integer> viewsByPage = new HashMap<>();`

`final` does not help: it protects the **reference**, so nobody can point the field at another
map. The `HashMap` behind it is as changeable as ever, and its Javadoc says "this implementation is
not synchronized". Change the type, remove `import java.util.HashMap;` and import
`java.util.concurrent.ConcurrentHashMap`:

```java
private final Map<String, Integer> viewsByPage = new ConcurrentHashMap<>();
```

Change nothing else yet.

### Look before you go on

`./demo --scenario pages` now prints `Pages that vanished: 0` and
`RESULT: OK. 5,000 pages viewed, 5,000 pages in the map.` Fixed. But:

```bash
./demo --scenario hot-page
./check 4
```

```
RESULT: LOST UPDATES. 1,000 requests viewed 'home', but the map says 923. 77 views are missing.

  [PASS] Pages: 4 threads view 1,000 different pages each. All 4,000 pages are in the map, with 1 view each
  [FAIL] Pages: 8 threads view the same page 50,000 times each. The page has exactly 400,000 views
           'home' was viewed 400,000 times, but the map says 74,781. 325,219 views were lost.
  1 of 4 pass
```

**Not fixed.** The map is thread-safe and the counts are still wrong. This is the most important
moment in the project. Look at `record`:

```java
Integer views = viewsByPage.get(page);                    // READ
if (views == null) {                                      // CHECK
    viewsByPage.put(page, 1);                             // WRITE
} else {
    viewsByPage.put(page, views + 1);                     // WRITE a value computed from a stale read
}
```

`ConcurrentHashMap` guarantees that each **call** is safe: `get` is atomic, `put` is atomic. It
guarantees nothing **between** two calls. Two threads both `get` 41, both compute 42, both `put`
42: `count++` again, spread over two method calls. The pattern is called **check-then-act** (or
read-modify-write), and a thread-safe collection does not fix it.

### Step 2: read and write in one call

`ConcurrentHashMap` has methods that do the whole read-modify-write as one atomic operation. For
"add 1, or start at 1" it is `merge`:

```java
public void record(String page) {
    viewsByPage.merge(page, 1, Integer::sum);
}
```

"Put 1 for this page. If there is already a value, combine the old value and 1 with
`Integer::sum`." No other thread can touch that key while it runs. `./demo --scenario hot-page`
now prints `RESULT: OK. 1,000 requests, 1,000 views.` and `./check 4` says 2 of 4.

### Step 3: the cache

`PriceCache` was a `ConcurrentHashMap` from the start. Its `priceOf` checks
`if (!prices.containsKey(product))`, then does `prices.put(product, source.fetchPrice(product))`.
Check-then-act again, with a 50 ms supplier call in the gap: 50 requests arrive together, all 50
see "not there", all 50 fetch. The atomic method for "get it, or compute it if missing" is
`computeIfAbsent`:

```java
public BigDecimal priceOf(String product) {
    return prices.computeIfAbsent(product, source::fetchPrice);
}
```

The first thread to ask for `ps5` runs `fetchPrice`. Every other thread asking for `ps5` meanwhile
**waits** inside `computeIfAbsent`, then gets the stored value. The function runs at most once per
key.

### After

`./demo --scenario price-cache` prints `RESULT: OK. 50 requests, 1 call to the supplier, 83 ms.`
and `./check 4` prints 4 of 4. The price cache tests do not rely on luck: in `PriceCacheIT` the
supplier is a stub (`support/Meeting`) that makes every caller wait until all the others have
called too. With check-then-act all four threads reach it, every time. With `computeIfAbsent` only
one does, and the stub lets it carry on once it sees the other three blocked.

---

## Task 5: Inspect the Maps

### Steps 1 and 2: what can happen to a HashMap under several threads

1. **Lost entries.** Two threads put into the same bucket, or one puts while another grows the
   table, and one entry is overwritten.
2. **A wrong size.** `size()` said 4,713 and 4,998 pages could be looked up. A `HashMap` keeps its
   size in a plain `int` and updates it with `++size`: the `count++` bug inside the map.
3. **Exceptions and endless loops.** While this project was being written, the same test was run
   harder (8 threads, 5,000 pages each, 150 times). 14 runs ended with a thread stuck for ever and
   7 with an exception:

   ```
   racer-1 did not finish within 20 seconds. It is stuck in java.base/java.util.HashMap$TreeNode.balanceInsertion(HashMap.java:2399)
   java.lang.ClassCastException: class java.util.HashMap$Node cannot be cast to class java.util.HashMap$TreeNode
   ```

   A request thread stuck like this never returns and burns a CPU core until a restart. If
   `./check 4` on the `HashMap` ever prints "did not finish", or the pages demo prints
   `RESULT: STUCK THREADS`, you have seen number 3.

### Step 3: what ./inspect cannot see

`./inspect`:

```
  pageViewStats         singleton  viewsByPage      Map (ConcurrentHashMap)  CAREFUL  thread-safe type. One call is atomic, two calls in a row are not
  priceCache            singleton  prices           Map (ConcurrentHashMap)  CAREFUL  thread-safe type. One call is atomic, two calls in a row are not
```

`priceCache` had exactly this line in `start/`, when it was broken. The report reads the **types**
of the fields, not your methods, so it cannot tell `computeIfAbsent` from `containsKey` + `put`.
That is why the verdict is `CAREFUL`, and why the report's last line says "It cannot see a
check-then-act". A code reviewer has the same problem: the field looks right.

### Step 4: the same three steps

`map.put(k, map.get(k) + 1)` is READ (`get`), ADD (`+ 1`), WRITE (`put`): `count++` from Task 1.

| Check-then-act | Atomic replacement |
|---|---|
| `map.put(k, map.get(k) + 1)` | `map.merge(k, 1, Integer::sum)` |
| `if (!map.containsKey(k)) map.put(k, v)` | `map.putIfAbsent(k, v)` |
| `if (!map.containsKey(k)) map.put(k, load(k))` | `map.computeIfAbsent(k, this::load)` |
| `if (map.get(k) != null) map.put(k, f(map.get(k)))` | `map.computeIfPresent(k, (key, old) -> f(old))` |
| anything else that reads then writes one key | `map.compute(k, (key, old) -> ...)` |

`Collections.synchronizedMap(new HashMap<>())` and `Hashtable` would not have fixed the counts
either: they lock the whole map for each call, and leave the same gap between two calls.

### Steps 5 and 6: who waits, and for what

The other 49 requests were blocked inside `computeIfAbsent` until the first `fetchPrice` returned,
which is why the run took about one supplier call (83 ms). Now ask for different products with
`./demo --scenario price-cache --requests 20 --products 20`:
`RESULT: OK. 20 requests, 20 calls to the supplier, 127 ms.`

20 calls of 50 ms took 127 ms, not 1,000, so they ran mostly **at the same time**.
`computeIfAbsent` does not lock the map, only the **bucket** where that key lives. It is 127 ms and
not 50 because a new `ConcurrentHashMap` has 16 buckets: with 20 products a few share one, and
those wait.

### Step 7: "short and simple"

The Javadoc of `computeIfAbsent` says: "Some attempted update operations on this map by other
threads may be blocked while computation is in progress, so the computation should be short and
simple." Ours is a 50 ms network call: if the supplier hangs, every request for a product in the
same bucket hangs with it. In production use a cache library built for slow loads, with expiry
(Caffeine, or Spring's `@Cacheable(sync = true)` on top of it).

---

## Task 6: Fix the Beans That Remember a Request

### Before: the receipt

```bash
./demo --scenario receipt
```

```
Customer N asks for their own receipt: GET /api/receipts?customer=customer-N&amountCents=...
Every customer pays a different amount.

Got their own receipt:             1
Got someone else's receipt:        99
    customer-1 paid 1001 and got the receipt of customer-30 for 1030

RESULT: DATA LEAK. 99 of 100 customers were shown another customer's receipt. Every answer was 200 OK.
```

The most damaging bug in the project: one customer looking at another customer's data. Now
`./demo --scenario receipt --threads 1 --requests 10`: `Got their own receipt: 10` and
`RESULT: OK`. That is what the developer saw on their machine, and what every test saw.

### Why

Open `ReceiptService`:

```java
private String customer;
private int amountCents;
private int points;

public Receipt receiptFor(String customer, int amountCents) {
    this.customer = customer;
    this.amountCents = amountCents;
    this.points = loyalty.pointsFor(customer, amountCents);   // slow: other requests arrive meanwhile
    return buildReceipt();
}

private Receipt buildReceipt() {
    return new Receipt(customer, amountCents, points);
}
```

It reads naturally: the fields carry data from `receiptFor` to `buildReceipt`. In a class created
with `new` per request that is fine. But this is a singleton: there is **one** `customer` field for
the whole application.

| Time | Alice's request | Bob's request | `customer` field |
|---|---|---|---|
| 1 | `this.customer = "alice"` | | alice |
| 2 | calls the loyalty service (20 ms) | | alice |
| 3 | | `this.customer = "bob"` | **bob** |
| 4 | `buildReceipt()` reads `customer` | calls the loyalty service | bob |
| 5 | **returns Bob's receipt to Alice** | | bob |

### The change: ReceiptService

Data that belongs to one request goes in **parameters and local variables**. Delete the three
fields and write:

```java
public Receipt receiptFor(String customer, int amountCents) {
    int points = loyalty.pointsFor(customer, amountCents);
    return buildReceipt(customer, amountCents, points);
}

private Receipt buildReceipt(String customer, int amountCents, int points) {
    return new Receipt(customer, amountCents, points);
}
```

`customer`, `amountCents` and `points` now live on the **stack** of the thread running the method.
Every thread has its own stack, and no thread can see another's local variables. Nothing is shared,
so nothing needs protecting. The one field left, `loyalty`, is `final` and points at another bean:
a **stateless** bean, the normal shape of a Spring service. `./demo --scenario receipt` now prints
`RESULT: OK. Every customer got their own receipt.`

**Why not just add `synchronized`?** On `receiptFor` it would pass the behaviour tests, and the
shop would produce one receipt at a time, every customer waiting for somebody else's 20 ms loyalty
lookup: a lock protecting state that should not exist. One Task 6 check reads the class with
reflection and fails if any field is not `final`, to point you at the real fix.

### Before: the labels

```bash
./demo --scenario labels
```

```
Labels with the right date:        1,808
Labels with the WRONG date:        192
    asked for 2026-01-10, label says "Ships on 24 Jul 2028"
    asked for 2026-02-05, label says "Ships on 16 Feb 2026"

RESULT: WRONG DATES. 192 of 2,000 labels were answered 200 OK with a date nobody asked for.
```

Some are another request's date. Some mix the day of one request with the month of another.

### Why

```java
private final SimpleDateFormat format = new SimpleDateFormat("dd MMM yyyy", Locale.ENGLISH);

public String labelFor(LocalDate shipDate) {
    Date date = Date.from(shipDate.atStartOfDay(ZoneOffset.UTC).toInstant());
    return "Ships on " + format.format(date);
}
```

No request data in a field, and the field is `final`. Still broken, because `format(date)` stores
the date in an internal `Calendar`, then reads the day, month and year back out of it one after the
other. That `Calendar` is a field of the `SimpleDateFormat`: the receipt bug again, one level down,
inside a JDK class. Its Javadoc says "Date formats are not synchronized." Under heavier load it
also throws (`ArrayIndexOutOfBoundsException`). From `./check 6`:

```
           Of 160,000 labels, 91,118 show a date that was not asked for and 220 threw an exception. For example: asked for 2033-08-17, got "Ships on 17 May 2033"
```

### The change: ShippingLabels

`DateTimeFormatter` from `java.time` is **immutable**: nothing in it changes after it is built, so
any number of threads can share it. Replace the field, the constructor and `labelFor`:

```java
private static final DateTimeFormatter FORMAT = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH);

public String labelFor(LocalDate shipDate) {
    return "Ships on " + FORMAT.format(shipDate);
}
```

The constructor that set the time zone goes: a `LocalDate` has no time zone to get wrong. Import
`java.time.format.DateTimeFormatter`, and remove `SimpleDateFormat`, `Date`, `TimeZone` and
`ZoneOffset`.

`./demo --scenario labels` prints `RESULT: OK. Every label shows the date that was asked for.` and
`./check 6` prints 4 of 4.

The lesson: a field of a singleton is shared by every request, and `final` protects the reference,
not the object. A `final` field of a mutable, non-thread-safe type (`SimpleDateFormat`, `HashMap`,
`ArrayList`) is shared mutable state. Prefer immutable helpers: `DateTimeFormatter`, `String`,
records, `List.of(...)`.

---

## Task 7: Inspect the Scopes

### Step 1: the report now

`./inspect`. Both beans have left the `MUTABLE` list: each is now
`(1 field)  OK  stateless: only final references and immutable values`. Before your fix:

```
  receiptService        singleton  loyalty          LoyaltyClient            OK       final reference to another bean
                                   customer         String                   MUTABLE  not final: every request thread can write it
                                   amountCents      int                      MUTABLE  not final: every request thread can write it
                                   points           int                      MUTABLE  not final: every request thread can write it
  shippingLabels        singleton  format           SimpleDateFormat         MUTABLE  final, but SimpleDateFormat is not thread-safe
```

A singleton with a `MUTABLE` field is either a bug or something that needs a very good reason.

### Step 2: why it survived

It needs two requests inside `receiptFor` at the same moment. On a developer's machine there is one
request at a time, a unit test has one thread, and in a code review the class reads like normal
Java. It breaks on the first busy day in production, for a few customers, and cannot be reproduced.

### Steps 3 and 4: the request-scoped bean

Back to the last two columns of the THREADS table (`RequestInfo #3`, `#6`, ... and
`PrototypeHelper #1` in every row), and the lines under it:

```
  They used 8 different RequestInfo objects: a request-scoped bean is built once per request.
  They all used 1 PrototypeHelper: a prototype injected into a singleton is built once, with the singleton.
```

`scope/RequestInfo` is annotated `@RequestScope`: Spring builds a new one for every HTTP request
and throws it away when the request ends.

But the singleton `WhoAmIController` gets its `RequestInfo` once, in the constructor. How does one
field reach eight objects? Spring injects a **proxy**: a generated object that looks like a
`RequestInfo` and, on every call, finds the real `RequestInfo` of the request the current thread is
serving. The BEANS table says so:

```
  whoAmIController      singleton  visitCounter     VisitCounter             OK       final reference to another bean
                                   requestInfo      RequestInfo              OK       a proxy: each request reaches its own RequestInfo
                                   prototypeHelper  PrototypeHelper          CAREFUL  a prototype bean, injected once: this singleton keeps the same one for ever
```

So "make `ReceiptService` request-scoped and keep the fields" would work. It is rarely the best
answer: a new object and a proxy call on every request, to keep three values that fit in local
variables.

### Step 5: the prototype trap

`PrototypeHelper` is a prototype: "a new instance every time the container is asked for one". The
table shows `PrototypeHelper #1` in all eight rows, because the container is asked **once**, when
it builds the singleton controller, which then keeps that object for ever. A prototype injected
into a singleton behaves like a singleton. To get a new one per use, ask the container each time:
`ObjectProvider<PrototypeHelper>` and `getObject()`, `@Lookup`, or a scoped proxy.

### Step 6: where per-request data can live

| Where | Use it when |
|---|---|
| Parameters and local variables | Always, first. Nothing is shared |
| A request-scoped bean | Many beans need the same per-request value and passing it through every method is impractical (the current tenant, a request id) |
| A `ThreadLocal` | The same, without Spring. Frameworks use it: the security context, the transaction. You must clear it, because Tomcat reuses its threads for the next request |

`./check 7` prints 1 of 1: it documents the request and prototype scopes.

---

## Task 8: Fix It With a Lock

**The idea:** when one update changes two variables that must agree, no atomic class can help,
because each protects a single variable. You need something that covers both: a lock.

### Before

```bash
./demo --scenario sales
```

```
Half of the requests record a sale of 5.00: POST /api/sales?amountCents=500.
The other half read the dashboard: GET /api/sales/summary.
...
Summaries that do not add up:      14
    orders=6,342 revenueCents=3,170,500   (6,342 x 500 = 3,171,000)
Final orders:                      10,000
Final revenue (cents):             5,000,000

RESULT: TORN READ. 14 of 10,000 summaries showed orders and revenue that do not belong together.
```

The final totals are exact: no update was lost. Still, 14 dashboards showed numbers that cannot
both be true: 6,342 orders with the revenue of 6,341. (Rare over HTTP. If you get 0, run it again
or use `--requests 50000`.) `./check 8` prints 1 of 2: the totals test passes, and
"27,865 of 50,000 summaries do not add up".

### Why

Open `SalesStats`. Both fields are `AtomicLong`, and `summary()` reads `orders.get()` then
`revenueCents.get()`:

```java
public void record(long amountCents) {
    orders.incrementAndGet();
    revenueCents.addAndGet(amountCents);
}
```

Each line is atomic. The **pair** is not. A writer increments `orders` to 6,342; a reader reads
`orders` (6,342) and `revenueCents` (3,170,500); then the writer adds its 500. The reader looked
in between the writer's two steps. The lesson of Task 4 again: two atomic operations in a row are
not one atomic operation.

### The change

Make the fields plain `long` (and remove the `AtomicLong` import), and synchronize every method:

```java
private long orders;
private long revenueCents;

public synchronized void record(long amountCents) {
    orders++;
    revenueCents += amountCents;
}

public synchronized SalesSummary summary() {
    return new SalesSummary(orders, revenueCents);
}
```

`reset()` becomes `synchronized` too, and sets both fields to `0`.

- **`synchronized` on a method locks `this`**: the one `SalesStats` object. Only one thread at a
  time can be inside *any* synchronized method of that object.
- **The reader is synchronized too.** If only `record` took the lock, `summary()` could still walk
  in between a writer's two steps. A lock only protects data if **every** access takes it, reads
  included.
- **Plain `long` is enough.** Once every read and write holds the lock, atomic classes add nothing:
  `synchronized` gives both atomicity and visibility.

### After

`./demo --scenario sales` prints `Summaries that do not add up: 0` and
`RESULT: OK. Every summary added up, and the final totals match the 10,000 sales.` `./check 8`
prints 2 of 2, and `./check` is all green: 29 of 29.

**Another correct fix:** keep both numbers in one immutable object and swap the whole object
atomically. A reader always gets a complete `SalesSummary`, old or new. It passes the same tests,
with no lock:

```java
private final AtomicReference<SalesSummary> summary = new AtomicReference<>(new SalesSummary(0, 0));

public void record(long amountCents) {
    summary.updateAndGet(s -> new SalesSummary(s.orders() + 1, s.revenueCents() + amountCents));
}
```

---

## Task 9: Inspect the Lock

### Step 1: synchronized, and still broken

```bash
./demo --scenario wrong-lock
```

```
RESULT: TORN READ. 984 of 1,000 summaries showed orders and revenue that do not belong together.
RESULT: LOST UPDATES. 1,000 sales of 500 should give orders=1,000 and revenue=500,000, but the bean says orders=973 and revenue=496,000.
```

Worse than no lock at all: sales are lost too. Open `WrongLockSalesStats`:

```java
public void record(long amountCents) {
    Object lock = new Object();               // a brand new lock for every call
    synchronized (lock) {                     // nobody else can ever hold this one
        orders++;
        revenueCents += amountCents;
    }
}

public SalesSummary summary() {
    synchronized (this) {                     // a different object from the one record() locks
```

`record()` locks an object it has just created, so no other thread ever waits. `summary()` locks
`this`, which `record()` never locks.

### Step 2: the rule

**A lock protects data only if every thread that touches the data takes the same lock object.**
`synchronized` does not mean "this code is safe". It means "only one thread at a time may hold the
lock of *this particular object*".

- `synchronized` method: locks `this`.
- `static synchronized` method: locks the `Class` object. A different lock from `this`.
- `synchronized (x) { ... }`: locks whatever `x` points at **right now**.

### Step 3: locks that change under you

`synchronized (count) { count++; }` with `private Integer count` locks the `Integer` that `count`
points at now, and `count++` makes it point at a **new** `Integer`. The next thread locks the new
one while the first still holds the old: the `new Object()` mistake, harder to see. Strings are bad
locks for the opposite reason: equal string literals are the same object across the whole JVM, so
you may share a lock with code you have never seen. Lock on `this`, or on a dedicated
`private final Object lock = new Object();` **field**.

### Steps 4 and 5: correct, and slow

`./demo --scenario locked-cache` sends 20 requests for 20 different products to
`GET /api/prices/locked/product-N`:

```
RESULT: OK. 20 requests, 20 calls to the supplier, 1,141 ms.
```

Correct, and 1,141 ms. The same work with your `computeIfAbsent` cache,
`./demo --scenario price-cache --requests 20 --products 20`, took 126 ms: nine times faster. Open
`LockedPriceCache`: it is the old check-then-act `priceOf` on a plain `HashMap`, made
`public synchronized`. One lock for the whole bean, held during the 50 ms supplier call. The request
for `product-2` has nothing to do with `product-1` and still waits for it: 20 x 50 ms, one after
another. With 200 Tomcat threads and one slow supplier, every thread ends up in this queue and the
application stops answering.

### Step 6: the report says MUTABLE

```
  salesStats            singleton  orders           long                     MUTABLE  not final: every request thread can write it
  ...
  wrongLockSalesStats   singleton  orders           long                     MUTABLE  not final: every request thread can write it
```

In `./inspect`, your correct `SalesStats` and the broken exhibit get the same verdict. The report
reads fields, and a lock is not a field. `MUTABLE` here means "this needs a lock, go and check that
it has one"; under the table it says "Only safe if every read and every write holds the same lock."
That is the weakness of a lock: nothing in the field's type shows it is protected. It depends on
every method, including the ones somebody adds next year, remembering to take it.

### Step 7: what goes inside a lock

- As little as possible: the reads and writes of the shared state, nothing else.
- Never a slow call: no HTTP, no database, no file, no `Thread.sleep`.
- If you need a slow result, get it **before** you take the lock, then lock only to store it.

Your `SalesStats` holds its lock for two additions, a few nanoseconds. That is what a lock is for.

`./check 9` prints 1 of 1: it documents that a lock nobody shares protects nothing.

---

## Task 10: The Rule of Thumb, and Where It Stops

### Steps 1 and 2: the fixes, in order of preference

`./check` prints 29 passes and no failures.

| Preference | Approach | Bean in this project | Why it is safe |
|---|---|---|---|
| 1 | **No state**: parameters and local variables | `ReceiptService` | Nothing is shared |
| 2 | **Immutable state**: `final` fields of immutable types | `ShippingLabels` (`DateTimeFormatter`) | Shared, but it never changes |
| 3 | **A thread-safe type, with atomic operations** | `VisitCounter` (`AtomicInteger`), `PageViewStats` (`merge`), `PriceCache` (`computeIfAbsent`) | Each update is one call that nobody can get into |
| 4 | **A lock** | `SalesStats` (`synchronized`) | One thread at a time, for every reader and writer |

Start at the top and go down only when you have to: each step down is more to get wrong. At level 3
the mistakes are a thread-safe type used in **two** calls, and `volatile` where atomicity is
needed. At level 4: the wrong lock object, a reader without the lock, a slow call inside the lock.

### Step 3: logins per customer

`loginsToday.merge(customer, 1, Integer::sum)` on a
`private final Map<String, Integer> loginsToday = new ConcurrentHashMap<>()`. For very hot counters:
`ConcurrentHashMap<String, LongAdder>` with
`computeIfAbsent(customer, c -> new LongAdder()).increment()`.

### Step 4: the half-built PDF in a field

"This bean is a singleton. Two requests will write into the same half-built document, and each
customer gets pages from the other one's PDF. Keep the document in a local variable and pass it to
the steps as a parameter, or create a new builder with `new` inside the method." The receipt bug.

### Steps 5 and 6: two instances

Run two copies behind a load balancer and send 1,000 visits: about 500 go to each. Each JVM has its
own Spring context, so its own `VisitCounter` and `AtomicInteger`. `GET /api/visits` returns about
500, and a different number depending on which instance answers. `AtomicInteger` is correct in
both. So is `synchronized`, but a lock in one JVM cannot make a thread in another JVM wait.
Everything in this project protects **one object in one process**.

State that must be correct across instances lives outside them, in the database or Redis. There
the same race comes back, between instances instead of threads, and you fix it with the database's
tools: an atomic `UPDATE ... SET count = count + 1`, a row lock, a version column. That is the
[Locking](../08-locking/) project. The in-memory techniques stay right for state that may be
per-instance: a local cache, metrics, rate counters that only need to be roughly right.

### How to say it in an interview

> "Not by default. A Spring bean is a singleton unless you say otherwise, so one instance is used
> by every request thread at the same time, and Spring does nothing to protect its fields. A bean
> is thread-safe if it is stateless: its fields are final and point at other beans or immutable
> objects, and everything that belongs to a request is in parameters and local variables. That is
> how I write services, and it is why most Spring code needs no locks at all. If a bean really
> needs shared state, like a counter or a cache, I use a thread-safe type such as AtomicInteger or
> ConcurrentHashMap, and I make sure each update is a single atomic call, like incrementAndGet,
> merge or computeIfAbsent, because get-then-put on a ConcurrentHashMap is still a race. Volatile
> only gives visibility, so it does not fix count++. I use synchronized when one update has to
> change several fields together, with the reader taking the same lock, and I keep slow calls out
> of it. And all of that is per JVM: with more than one instance, shared state belongs in the
> database or Redis."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

Nothing to stop: there are no containers. The demo and inspect tools shut the application down
when they finish. To start again from scratch: `git checkout -- start`.
