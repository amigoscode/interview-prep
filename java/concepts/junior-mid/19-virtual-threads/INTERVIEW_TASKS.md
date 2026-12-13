# Interview Tasks — Virtual Threads

> **In `start/`, `./check` FAILS on purpose: 17 of 25 checks pass.** Tasks 2, 4, 5 and 7 turn the
> other 8 green. Tasks 1, 3, 6 and 8 are inspection tasks: you run things, look, and answer
> questions.

Do the tasks in order. Every fix is followed by an inspection task: a green test tells you the fix
works, the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change
`server.tomcat.threads.max` or the pool size in `application.properties` to make a test pass. Do not
fix the exhibit (`PooledFareController`): it stays as it is so you can compare against it.

---

## Task 1: See the Thread-per-Request Ceiling (10 min)

**Story:** *Every Monday at 9:00 the marketing email goes out and 200 people search for flights at
once. Searches take seconds, and even the route list, one tiny query, hangs. The airline answers in
half a second, the database is idle. Find out where the time goes before you change anything.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many searches were in flight at the same moment? How
   many waited, and where? How long did the run take, and why roughly that long?
2. Read the "Served by" line. How many threads served 200 requests? What kind of thread?
3. Read "A fast GET /api/routes sent during the load". Why did a 3 ms request take seconds?
4. `./demo --requests 500`. Predict the time taken before you run it.
5. Open `application.properties`. Which line explains step 1? What is its default value in Spring
   Boot, and what would change with the default?
6. What is a thread doing while its request waits for the airline?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the ceiling)
- [ ] You can explain the thread-per-request model in two sentences
- [ ] You can say why the 21st request waits, and where it waits
- [ ] You can explain why a fast request is slow when the slow ones fill the pool
- [ ] You can say why "just raise the thread count to 10,000" is not the answer with platform threads
- [ ] `PlatformThreadsIT` passes

**Hints:**
- Total time is about (requests / threads) x 500 ms
- A platform thread is an OS thread. Look up what one costs in memory and in scheduling

---

## Task 2: Turn On Virtual Threads (5 min)

**Story:** *You read that Java 21 brought virtual threads and that Spring Boot supports them. Turn
them on. Keep `server.tomcat.threads.max=20` as it is.*

**Acceptance Criteria** (`./check 2`)
- [ ] 50 slow searches are all in flight at the same moment
      — `VirtualThreadsIT.allFiftyInFlight`
- [ ] Every request is served by a virtual thread — `VirtualThreadsIT.servedByVirtualThreads`
- [ ] The request threads run on a few carrier threads, fewer than the requests
      — `VirtualThreadsIT.aFewCarrierThreads`
- [ ] `./demo` shows 200 requests in flight at once. (Look at the `RESULT` line too. It is the start
      of Task 4.)

**Hints:**
- One property in `application.properties`
- After the change, look at "Requests waiting in Tomcat's queue" and at the thread names

---

## Task 3: Inspect Virtual Threads (20 min)

**Story:** *A colleague asks three questions: "Where did the limit of 20 go? If there is no pool,
what runs these threads? And does this make our pricing engine faster too?"*

**Steps:**
1. `./inspect`. Read "Threads holding them" and the three `Thread.toString()` lines. What is
   missing from a blocked virtual thread's `toString()` compared with `./demo`'s carrier names?
2. Read "Virtual threads mounted on a carrier now". 50 requests are in flight. How many carrier
   threads are busy? What does "unmounted" mean?
3. Read "Carriers they started on" and "CPU cores". What decides the number of carrier threads?
4. Compare "Platform threads in the whole JVM" with `./inspect --virtual off`. What happened to the
   20 Tomcat threads?
5. `./demo --scenario cpu`. Compare "In flight at once" and "Time taken" on platform and virtual
   threads. Why are only as many requests in flight as you have cores?
6. `./check 3`. What do the two tests prove about a blocked virtual thread?

**Acceptance Criteria** (no code; `./check 3` passes from the start)
- [ ] You can explain mount, unmount and carrier thread in your own words
- [ ] You can say why a blocking call is cheap on a virtual thread and expensive on a platform thread
- [ ] You can say why CPU-bound work gains nothing
- [ ] You can say what a virtual thread costs, compared with a platform thread

---

## Task 4: Fix the New Bottleneck: the Connection Pool (20 min)

**Story:** *Virtual threads went to staging and the error rate went up: 503s with "Connection is not
available, request timed out after 2000ms". Nothing changed in the database. Fix `FareService`.*

**Steps before you change anything:**
1. `./demo`. How many searches failed, and with what? How many waited for a connection at the peak?
2. `./inspect`. What does Postgres say the 20 connections are doing? What is each one waiting for?
3. Try the obvious fix: `./demo --pool-size 200`. How many connections did the pool really get? Why
   that number? (`./inspect` prints `max_connections`.) What fails now instead?

**Acceptance Criteria** (`./check 4`)
- [ ] While 30 searches wait for the airline, none of them holds a database connection
      — `ConnectionPoolIT.noConnectionHeldWhileWaitingForTheAirline`
- [ ] 30 searches at the same moment, a pool of 10: every search gets a fare
      — `ConnectionPoolIT.nobodyTimesOutWaitingForAConnection`
- [ ] Every search is still saved — `ConnectionPoolIT.everySearchIsSaved`
      (already passing: keep it that way)
- [ ] `./demo` has no `DB_POOL_TIMEOUT` any more. (It has a new problem. That is Task 5.)

**Hints:**
- When does a `@Transactional` method take its connection, and when does it give it back?
- Does anything in `search` need to be atomic? If it did, how would you keep a transaction without
  holding it across the airline call?
- Do not touch the pool size

---

## Task 5: Limit the Airline Calls, Not the Threads (20 min)

**Story:** *The 503s are now "The airline answered 429 Too Many Requests". The airline's contract
says 50 calls in progress at once; Tomcat's 20 threads used to keep you under it without anyone
knowing. Make `FareService` send at most `fares.max-airline-calls` calls at once. A search over the
limit waits for its turn. It must not fail and must not move to another thread.*

**Acceptance Criteria** (`./check 5`)
- [ ] 15 searches, the airline allows 5: it never has more than 5 calls in progress
      — `AirlineLimitIT.neverMoreThanFiveAtTheAirline`
- [ ] All 15 get a fare — `AirlineLimitIT.everySearchGetsAFare`
- [ ] The call runs on the request's own virtual thread, not in a thread pool
      — `AirlineLimitIT.calledOnTheRequestThread` (already passing: keep it that way)
- [ ] A failed call gives its slot back — `AirlineLimitIT.aFailedCallGivesItsSlotBack`
      (already passing: keep it that way)
- [ ] `./demo` prints `RESULT: OK`

**Hints:**
- `java.util.concurrent` has a class that hands out N permits
- What happens to a permit when `airline.quote` throws?
- Do not use `tryAcquire` without a wait: that turns "wait your turn" into "fail"

---

## Task 6: Inspect the Limits (20 min)

**Story:** *In the design review someone asks: "Why not raise the pool? Why not a thread pool of 50
for the airline, like we always did? And what about our `@Async` jobs?"*

**Steps:**
1. `./inspect`. What do the 20 connections do now while 50 searches wait? Compare with Task 4 step 2.
2. You tried `--pool-size 200` in Task 4. What did Postgres do, and why is a pool that big a bad idea
   even when the database allows it?
3. `./demo --scenario pooled`. It limits the airline calls with `Executors.newFixedThreadPool(50)`.
   It works. Compare "Airline called from" and "Platform threads in the JVM" with `./demo`. List
   three things this pool brings back.
4. In `./inspect`, read "@Async and applicationTaskExecutor" and "An @Async method ran on". Then
   `./inspect --virtual off`. What does Spring Boot use for `@Async` in each case? Which one has a
   limit?
5. `./demo --virtual off`. Compare time taken with `./demo`. Where does the remaining time go?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain why a connection pool should stay small, with numbers from this project
- [ ] You can say why "do not pool virtual threads" and how to limit concurrency instead
- [ ] You can name every limit the platform thread pool was hiding in this application
- [ ] You can say what `spring.threads.virtual.enabled` changes besides Tomcat

---

## Task 7: Fix the ThreadLocal Cache (15 min)

**Story:** *After the switch, memory use went up and the garbage collector got busy. A heap profile
points at `RateTable`: hundreds of them. Fix `ExchangeRates`.*

**Acceptance Criteria** (`./check 7`)
- [ ] 20 searches on virtual threads build the rate table at most once
      — `RateTableOnVirtualThreadsIT.builtAtMostOnce`
- [ ] On 20 platform threads, 50 searches build it at most 20 times
      — `RateTableOnPlatformThreadsIT.builtAtMostOncePerPooledThread` (already passing)
- [ ] The conversions stay correct, from any number of threads
      — `ExchangeRatesTest.convertsFromAnyThread` (already passing: keep it that way)
- [ ] `./demo` shows "Rate tables built during the run: 0"

**Hints:**
- Before you change it: `./demo` and `./demo --virtual off`. Compare "Rate tables built"
- Can two threads use one `RateTable` at the same time? Look for anything that writes to it after
  the constructor
- What would you use instead of a `ThreadLocal` to pass the current customer down a call?

---

## Task 8: Inspect Pinning, and Decide (20 min)

**Story:** *A blog post from 2023 says "never use `synchronized` with virtual threads, it pins the
carrier". Your codebase is full of `synchronized`. Find out what is true on Java 25, and finish with
a recommendation: virtual threads, platform threads or WebFlux.*

**Steps:**
1. `./demo --scenario pinning`. Which cases pin? Read the reasons JFR gives.
2. In the static initializer case, JFR saw as many pinned threads as you have cores, not as many as
   were started. Where were the others?
3. Why does the native case take about twice as long as the others?
4. `./check 8`. How do these tests know that a thread was pinned, without measuring time?
5. Look at the PINNING section of every `./inspect` you ran. When did pinned events appear, and in
   which code? Do they come back on the second run of the same code?
6. `-Djdk.tracePinnedThreads=full` was the Java 21 way to find pinning. What is the Java 25 way?
7. Write down when you would use virtual threads, when not, and how you would answer "virtual
   threads or WebFlux?".

**Acceptance Criteria** (no code; `./check 8` passes from the start)
- [ ] You can define pinning and say why it matters with only a few carrier threads
- [ ] You can say what changed in Java 24 (JEP 491) and what still pins on Java 25
- [ ] You can name the JFR event to look for
- [ ] You can give one workload where virtual threads help and one where they do not

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is a virtual thread? (A `java.lang.Thread` that the JVM schedules, not the OS. It is an
  object on the heap. It runs mounted on a carrier, a platform thread of a `ForkJoinPool`. When it
  blocks on I/O, a lock or a sleep, the JVM saves its stack to the heap and unmounts it, and the
  carrier runs another virtual thread.)
- Do virtual threads make code faster? (No. Each request takes as long as before. They raise how
  many requests can wait at the same time, so throughput goes up when the work is mostly waiting on
  I/O. CPU-bound work gains nothing: the cores are the limit.)
- How do you turn them on in Spring Boot? (`spring.threads.virtual.enabled=true`, Java 21 or later.
  Tomcat then starts a virtual thread per request, and `@Async`, the task scheduler and other
  auto-configured executors use virtual threads too.)
- Should you pool virtual threads? (No. They are cheap to create and meant to be used once per task.
  A pool exists to reuse expensive threads and to limit concurrency. To limit, use a `Semaphore`
  around the scarce resource, or the resource's own pool, like HikariCP for connections.)
- What happens to the connection pool when you switch? (It becomes the real limit. With 20 platform
  threads at most 20 requests could ask for a connection. With virtual threads all of them can, and
  any code that holds a connection while it waits for something slow exhausts the pool.)
- Why not make the pool as big as the number of requests? (The database has a hard limit,
  `max_connections`, 100 by default in Postgres, shared by every instance of the service. Each
  connection is a process with its own memory in Postgres, and more connections running at once make
  the database slower, not faster. Keep the pool small and hold connections briefly.)
- What is pinning? (A virtual thread that cannot unmount while it blocks, so it keeps its carrier
  busy. With one carrier per core, a few pinned threads can stop all the others.)
- Does `synchronized` still pin? (Not since Java 24, JEP 491. On Java 21 to 23 it did, which is why
  older advice says to replace it with `ReentrantLock`. On Java 25 a virtual thread still pins when
  it blocks inside a class initializer, waits for another thread's class initializer, or blocks with
  a native frame on its stack. JFR's `jdk.VirtualThreadPinned` event reports each case.)
- Why is a `ThreadLocal` cache a problem? (A virtual thread usually serves one task and ends, so a
  per-thread cache is built for every task and never reused, and there can be millions of threads.
  Share an immutable or thread-safe object instead. To pass request data, use `ScopedValue`, final
  in Java 25.)
- Virtual threads or WebFlux? (Both let a few OS threads serve many waiting requests. Virtual
  threads keep plain blocking code, normal stack traces and the libraries you know, like JDBC.
  WebFlux makes every call non-blocking, which pays off for streaming and end-to-end backpressure,
  and when the code is already reactive. For a typical CRUD service on Java 21+, virtual threads.)

## Tips for Interviewers

- The most common wrong answer is "virtual threads are faster threads". Ask what happens to a
  CPU-bound endpoint, and what happens to the 201st request when the pool has 200 connections.
- Ask the candidate to predict `./demo` right after Task 2. Most expect `RESULT: OK`. A strong
  candidate asks what the request holds while it waits, and finds the transaction.
- Watch how they limit the airline in Task 5. `newFixedThreadPool(50)` passes three of the four
  checks, and `tryAcquire()` without a timeout fails one. Ask them why `release()` goes in `finally`.
- In Task 8, a candidate who says "replace every `synchronized` with `ReentrantLock`" is quoting Java
  21 advice. Ask them how they would find out on Java 25. The answer is JFR, not a blog post.
- For senior candidates: "What is still limited after all these fixes?" (the airline, the database,
  memory per in-flight request) and "what would you monitor after the switch?" (pool waiting count,
  pinned events, heap, downstream 429s).
