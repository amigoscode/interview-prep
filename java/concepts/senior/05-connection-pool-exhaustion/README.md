# Connection Pool Exhaustion — When Ten Slow Requests Take Everything Down

> **In `start/`, `./check` FAILS on purpose: 14 of 30 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 5 turn the other 16 green.

A shop's checkout reads the cart, asks a payment provider for the money over HTTP, and saves the
order, all inside one `@Transactional` method. One afternoon the provider gets slow. Ten customers
check out, and the whole shop stops: the product list, which has nothing to do with payments, fails
with `SQLTransientConnectionException`, and `/actuator/health` says DOWN. Postgres looks idle. Every
one of the pool's 10 connections is held by a checkout that is doing nothing but wait for HTTP.

This project lets you watch that happen, then fix it the way a senior engineer is expected to
explain it in an interview: short transactions, no Open Session in View, a pool sized with
arithmetic instead of hope, and leak detection.

It answers the interview questions that separate a senior answer from a junior one:

- "Our app froze under load and the database looked idle. What do you check?"
- "Why should you not call another service inside a transaction?"
- "What is Open Session in View, and why does Spring Boot warn about it?"
- "How big should a connection pool be? Would you raise it to 200?"
- "How do you find a connection leak?"

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC, Spring Data JPA with Hibernate 7, Actuator)
- **HikariCP 7**, the connection pool Spring Boot uses by default
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, Awaitility, Testcontainers
- The payment and shipping provider is a small HTTP server inside the application, on its own port,
  that can be told to stop answering

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Postgres on port 5475
./demo                    # the provider hangs, and the whole shop goes with it
./check                   # 14 of 30 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts the real application, makes the provider hang (or sends reports that leak), sends requests
at it over HTTP and prints what the pool and Postgres did. It ends with a `RESULT:` line. Every run
starts a fresh application.

```
./demo                                  10 checkouts while the provider hangs, then 20 product lists
./demo --scenario osiv                  one scenario per problem, see the list below
./demo --checkouts 9                    how many slow requests
./demo --requests 50                    how many GET /api/products to send while it is stuck
./demo --help
```

| Scenario | What it shows | Tasks |
|---|---|---|
| `checkout` | the provider hangs while 10 customers check out: does `/api/products` still answer? | 1, 2, 3 |
| `one-transaction` | the same with the original checkout, kept for comparison (always broken) | 1, 6 |
| `osiv` | the provider hangs while 10 customers ask for a shipping quote | 3 |
| `big-pool` | 2 instances with a pool of 60 each, against a Postgres that allows 100 connections | 4 |
| `leak` | 10 low-stock reports that Postgres rejects: do their connections come back? | 5 |

### `./inspect` — look inside

Starts the application, runs a scenario (`--scenario`, same names, except `big-pool`) and prints
what you cannot see from outside:

1. **POOL OVER THE RUN**: HikariCP's own numbers (active, idle, waiting, total) from
   `HikariPoolMXBean`, a row each time one of them changes.
2. **POSTGRES**: `pg_stat_activity` while the requests are stuck, grouped by state, then every
   session with its state, how long its transaction has been open and its last statement.
3. **CONNECTIONS**: `max_connections`, the reserved slots, and how many connections each
   application holds (`application_name`).

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way (`*Test` are plain unit tests, `*IT` start
the application against Postgres in Testcontainers).

The tests never measure time. The provider holds its calls at a gate until the test lets them go;
the tests count connections with `HikariPoolMXBean`, read `pg_stat_activity`, and look at the
exceptions.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/
├── resources/
│   ├── application.properties    the pool settings. TASKS 3 AND 5 CHANGE IT
│   └── schema.sql                products, carts, orders (with a status and an idempotency key)
└── java/com/amigoscode/pool/
    ├── checkout/
    │   ├── CheckoutService.java       the checkout. Task 2
    │   ├── PaymentReconciler.java     finishes orders whose payment is not confirmed. Task 2
    │   ├── OneTransactionCheckout.java  the original checkout, kept broken on purpose. Do not fix it
    │   └── OrderBook.java             the SQL of a checkout. Ready to use
    ├── cart/
    │   ├── ShippingService.java       a shipping quote: the cart's items, then the provider. Task 3
    │   └── CartRepository.java        Task 3
    ├── sizing/
    │   ├── PoolSizing.java            Little's law and the connection budget. Task 4
    │   └── ConnectionBudget.java      checks the pool fits in Postgres at startup. Task 4
    ├── report/StockReport.java        the low-stock report, plain JDBC. Task 5
    ├── product/                       GET /api/products: one quick query, nothing to do with checkout
    ├── provider/                      FakeProvider (the provider) and the two HTTP clients
    ├── web/ApiExceptionHandler.java   a pool timeout becomes 503 DB_POOL_TIMEOUT
    └── demo/                          the demo and inspect tools. Nothing to change here
```

| Endpoint | What it does |
|---|---|
| `POST /api/carts/{id}/checkout` | Reads the cart, takes the payment, saves the order |
| `POST /api/carts/{id}/checkout?flow=one-transaction` | The original checkout, for comparison |
| `GET /api/carts/{id}/shipping` | The cart's items and a shipping quote from the provider |
| `GET /api/products` | The product list |
| `GET /api/reports/low-stock?below=100&limit=20` | Products low on stock |
| `GET /actuator/health` | What a load balancer asks: are you alive? Includes a database check |

Every place you will change in Tasks 2 to 4 has a `TODO Task N` comment. Task 5 has none: finding the
leak is the task.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same six tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break | `./check 1` (passes: it documents the problem) |
| 2 | Move the remote call out of the transaction | `./check 2` |
| 3 | Turn off Open Session in View, and fix the lazy loading properly | `./check 3` |
| 4 | Size the pool: Little's law, `max_connections`, instances | `./check 4` |
| 5 | Find the leak with leak detection, then fix it | `./check 5` |
| 6 | Compare everything, and answer "the app froze and the database looked idle" | you answer questions |

Each task ends with an inspection: run `./demo` and `./inspect` again and explain what changed.

## Related projects

- [Timeouts, retries and circuit breakers](../02-timeouts-retries-circuit-breakers/): what to do
  about the slow provider itself. This project is about what it does to your connection pool.
- [@Transactional](../../junior-mid/01-transactional/), [Locking](../../junior-mid/08-locking/),
  [Idempotency](../../junior-mid/09-idempotency/) and
  [Virtual threads](../../junior-mid/19-virtual-threads/) in the junior/mid track.

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 30 of 30.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the problems and the fixes</summary>

**The freeze (Task 1).** A `@Transactional` method takes a connection at its first SQL statement
and gives it back when it returns. Everything in between, including a slow HTTP call, holds the
connection. Ten checkouts waiting on the provider hold all 10. The next caller, whatever it wants,
waits `connection-timeout` (500 ms here, 30 s by default) and gets `SQLTransientConnectionException`.
Postgres shows 10 sessions `idle in transaction`: no CPU, no locks, no queries. It looks idle.

**Short transactions (Task 2).** Transaction 1 reads the cart, reserves the stock and saves the
order as `PAYMENT_PENDING` with an idempotency key. The payment call happens with no transaction
and no connection. Transaction 2 marks the order `PAID`. If transaction 2 fails after the provider
took the money, the order stays `PAYMENT_PENDING` and `PaymentReconciler` asks the provider again
with the same key: the provider returns the first payment instead of charging twice. Use
`TransactionTemplate` or a second bean: a `@Transactional` method called on `this` gets no
transaction at all (self-invocation).

**Open Session in View (Task 3).** Spring Boot turns it on by default and logs a warning saying so.
Once a request has run a transaction or a repository call, it keeps that connection until the
response is written. So the split checkout still held 10 connections over HTTP. Turning it off
makes the shipping quote fail with `LazyInitializationException`; the proper fix is a query that
fetches the cart, its items and their products in one statement, before the slow call.

**Pool size (Task 4).** A bigger pool only moves the queue into Postgres. Postgres 17 allows 100
connections by default, 3 of them kept for superusers. Two instances with a pool of 60 get 60 and 39,
and the rest fail with `FATAL: sorry, too many clients already`. Little's law says how many you
need: requests per second x seconds each request holds a connection. Cut the hold time first.
Then check at startup that instances x pool size fits.

**Leaks (Task 5).** The low-stock report closes its connection on the happy path only. A query
that fails skips `close()`, and the connection never comes back. `leak-detection-threshold`
(2000 ms minimum) logs the stack trace of where it was taken. The fix is try-with-resources, or
`JdbcTemplate`, which closes for you.

</details>
