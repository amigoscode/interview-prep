# Virtual Threads — Java 25 and Spring Boot 4

> **In `start/`, `./check` FAILS on purpose: 17 of 25 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5 and 7 turn the other 8 green.

A flight search waits half a second for the airline on every request. 200 customers search at the
same moment, and Tomcat serves them **20 at a time**: the other 180 wait in a queue, and so does a
request that would have taken 3 ms. You turn on virtual threads with one property, all 200 are
served at once... and 120 of them fail, because the connection pool was the next thing in line.

This project lets you watch the thread-per-request ceiling, lift it, then find every limit the
thread pool used to hide: the connection pool, a partner API's rate limit, a `ThreadLocal` cache.
And it shows you, on your own JVM, what still pins a virtual thread on Java 25.

It answers the interview questions students most often get wrong:

- "What is a virtual thread? How is it different from a platform thread?"
- "Do virtual threads make my application faster?"
- "What happens to the connection pool when you switch to virtual threads?"
- "Should you pool virtual threads? How do you limit concurrency then?"
- "What is pinning? Does `synchronized` still pin?"
- "Virtual threads or WebFlux?"

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC on Tomcat), Spring JDBC, HikariCP
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, Testcontainers, JFR (JDK Flight Recorder, in-process)

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Postgres on port 5457
./demo                    # 200 searches, at most 20 in flight
./check                   # 17 of 25 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts the real application, sends many requests at it at the same moment, and prints how many were
in flight at once, which threads served them, what the airline and the connection pool saw, and
ends with a `RESULT:` line. Every run starts a fresh application.

```
./demo                                  200 searches at GET /api/fares (scenario: search)
./demo --virtual on                     virtual threads on (or off) for this run only
./demo --requests 500                   how many requests to send at the same moment
./demo --airline-ms 1000                how long the airline takes to answer (default 500)
./demo --pool-size 200                  database connections, for this run only
./demo --scenario cpu                   CPU-bound requests, on platform and then on virtual threads
./demo --scenario pooled                the airline calls handed to a thread pool (exhibit)
./demo --scenario pinning               what pins a virtual thread on this JVM (no database needed)
./demo --help
```

### `./inspect` — look at the threads

Starts the application, sends 50 slow searches, and while they all wait it takes a snapshot: the
executor Tomcat uses, the threads holding the requests (as `Thread.toString()` prints them, carrier
included), how many are mounted on a carrier right now, HikariCP's active and waiting counts, what
Postgres sees in `pg_stat_activity`, and which thread runs an `@Async` method. It records JFR's
`jdk.VirtualThreadPinned` events the whole time and ends with a pinning report.

```
./inspect                               50 searches, settings from application.properties
./inspect --virtual off                 the same with platform threads
./inspect --requests 200
```

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way (`*Test` are plain unit tests, `*IT` start
the application against Postgres in Testcontainers).

The tests never measure time. They hold the slow call at a gate and count: how many requests are in
flight, how many wait in Tomcat's queue, how many connections are held, how many callers are inside
the airline at once, which thread made the call, and what JFR recorded.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/
├── resources/
│   └── application.properties   Tomcat 20 threads, pool 20, the airline. THE TASK 2 PROPERTY IS HERE
└── java/com/amigoscode/virtualthreads/
    ├── fares/
    │   ├── FareController.java   GET /api/fares?route=LHR-JFK (slow) and GET /api/routes (fast)
    │   ├── FareService.java      route, airline, currency, save. THE BUGS OF TASKS 4 AND 5 ARE HERE
    │   └── ...Repository.java    plain JdbcTemplate
    ├── money/
    │   ├── ExchangeRates.java    converts the price. THE BUG OF TASK 7 IS HERE
    │   └── RateTable.java        650 KB of exchange rates; counts how often it is built
    ├── airline/                  the HTTP client, and a fake airline: answers in 500 ms, allows 50 calls at once
    ├── cpu/                      GET /api/cpu: pure computation, for ./demo --scenario cpu
    ├── exhibit/                  PooledFareController: the thread-pool way to limit calls. Do not fix
    ├── pinning/                  PinningLab, for ./demo --scenario pinning
    ├── threads/                  InFlightRequests and ServerThreads: what the tools and tests measure
    └── demo/                     the demo and inspect tools. Nothing to change here
```

| Endpoint | What it does |
|---|---|
| `GET /api/fares?route=LHR-JFK&currency=GBP` | Looks up the route, asks the airline (500 ms), converts the price, saves the search |
| `GET /api/routes` | Lists the routes. One small query, a few milliseconds |
| `GET /api/cpu?rounds=500000` | Hashes a value over and over. No waiting at all |
| `GET /api/fares/pooled?route=LHR-JFK` | The exhibit: the airline call goes through a fixed thread pool |

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same eight tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See the thread-per-request ceiling | `./check 1` (passes: it documents the ceiling) |
| 2 | Turn on virtual threads | `./check 2` |
| 3 | Inspect virtual threads: carriers, unmounting, CPU-bound work | you answer questions (`./check 3` passes) |
| 4 | Fix the new bottleneck: the connection pool | `./check 4` |
| 5 | Limit the airline calls with a `Semaphore`, not a thread pool | `./check 5` |
| 6 | Inspect the limits: the pool, Postgres, the thread-pool exhibit, `@Async` | you answer questions |
| 7 | Fix the `ThreadLocal` cache | `./check 7` |
| 8 | Inspect pinning on Java 25, and decide when virtual threads help | you answer questions (`./check 8` passes) |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 25 of 25.

`start/` and `solution/` use the same database. `schema.sql` runs on every start and the demo
empties the search table before each run, so switching between them is safe.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the problems and the fixes</summary>

**The ceiling (Task 1).** Tomcat serves each request on one platform thread from a pool (here 20,
200 by default). A platform thread is an OS thread: about 1 MB of stack reserved, and the OS
schedules it. While a request waits 500 ms for the airline, its thread does nothing and nobody else
can use it. The 21st request waits in Tomcat's queue, even a request that needs 3 ms.

**Virtual threads (Task 2).** `spring.threads.virtual.enabled=true`. Tomcat starts a new virtual
thread for every request. A virtual thread is a Java object scheduled by the JVM; it runs **mounted**
on a carrier thread (a platform thread of a `ForkJoinPool`, one per CPU core by default). When it
blocks on I/O, a lock or a sleep, the JVM **unmounts** it and the carrier runs another one. Waiting
becomes cheap, so you can have one thread per request again, with no pool and no limit. It does not
make CPU-bound work faster: 10 cores still do 10 things at once.

**The connection pool (Task 4).** `FareService.search` was `@Transactional`, so each search held a
connection for the whole airline call. With 20 threads and 20 connections that was invisible. With
200 virtual threads, 180 wait for a connection and fail after 2 seconds (`SQLTransientConnectionException`).
Fix: do not hold a connection while you wait for something else. Remove the transaction around the
slow call (or do the slow call first, then a short transaction for the writes). Raising the pool to
200 is not a fix: Postgres allows 100 connections here, and every connection costs Postgres memory.

**The airline's limit (Task 5).** Without the thread pool, 200 calls hit an airline that allows 50.
Fix: a `Semaphore(50)` around the call, `acquire()` before, `release()` in `finally`. The 51st
request waits on its own virtual thread. Not `Executors.newFixedThreadPool(50)`: that brings back a
pool of platform threads, a hidden queue and a second thread per request. Do not pool virtual
threads; limit the resource.

**The ThreadLocal cache (Task 7).** A `ThreadLocal<RateTable>` was built once per pooled thread and
reused for years. A virtual thread serves one request and is gone, so the 650 KB table was built for
every request. Fix: the table is read-only, so share one instance. Prefer `ScopedValue` (final in
Java 25) to pass request data down a call; it is not a cache.

**Pinning (Task 8).** On Java 21 to 23 a virtual thread that blocked inside `synchronized` stayed
on its carrier (pinned). Since Java 24 (JEP 491) it does not. On Java 25 it still pins while it
blocks inside a class initializer (or waits for another thread to finish one) and while a native
frame is on its stack. JFR's `jdk.VirtualThreadPinned` event shows every case, with the reason.

**When to use which.**

| | Platform threads (a pool) | Virtual threads | WebFlux (reactive) |
|---|---|---|---|
| Code style | Plain blocking code | The same plain blocking code | Non-blocking, `Mono`/`Flux` everywhere |
| Requests waiting on I/O at once | The pool size (200 by default) | As many as memory allows | As many as memory allows |
| A slow call costs | A whole OS thread | A small heap object | A callback |
| CPU-bound work | Limited by cores | Limited by cores, no gain | Limited by cores, no gain |
| Debugging, stack traces, `ThreadLocal` | Normal | Normal (but do not cache in a `ThreadLocal`) | Hard: stack traces are the framework's |
| Limits on shared resources | The pool hides them | You must add them: pool, semaphore | You must add them |
| Use it when | Little I/O waiting, or older Java | Many blocking I/O calls, Java 21+ (25 for `synchronized`) | Already reactive, streaming, backpressure end to end |

</details>
