# Timeouts, Retries and Circuit Breakers — When a Dependency Is Slow or Down

> **In `start/`, `./check` FAILS on purpose: 7 of 29 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 6 turn the other 22 green.

A checkout service asks a provider for prices and takes payments through it, over HTTP. One
afternoon the provider stops answering. It does not fail, it just never replies. Twenty customers
open a product page, and the checkout service stops answering too: all 10 of its Tomcat threads are
waiting on the provider, and `/actuator/health` does not answer either, so the load balancer takes
the instance out. The provider broke, and your service went down with it.

This project lets you watch that happen, then fix it the way a senior engineer is expected to
explain it in an interview: timeouts, retries that do not make things worse, a circuit breaker, a
bulkhead, and fallbacks that do not lie to the customer.

It answers the interview questions that separate a senior answer from a junior one:

- "A downstream service is slow. What happens to your service?"
- "What timeouts would you set, and to what?"
- "Would you retry? Which calls, how many times, and what about a POST?"
- "What is a circuit breaker? What are its states?"
- "What is a bulkhead? Why is a thread pool limit not enough?"
- "The payment provider is down. What do you show the customer?"

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC on Tomcat, `RestClient`, Actuator)
- **Spring Framework 7** resilience: `@Retryable` and `@ConcurrencyLimit`
- **Resilience4j 2.4** for the circuit breaker (`resilience4j-spring-boot4`)
- JUnit 5, AssertJ, Awaitility
- No database and no Docker. The provider is a small HTTP server that runs inside the application,
  on its own port, and can be told to hang or fail

## What you need

- JDK 25

That is all. **Docker is not needed** for this project: there is no database and no
`compose.yaml`.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
./demo                    # the provider hangs, and so does your service
./check                   # 7 of 29 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

## The three tools

### `./demo` — see what happens

Starts the real application with its fake provider, makes the provider misbehave, sends requests at
the checkout service and prints what happened. It ends with a `RESULT:` line. Every run starts a
fresh application.

```
./demo                                  the provider stops answering, 20 price lookups (scenario: hang)
./demo --scenario retry-storm           one scenario per problem, see the list below
./demo --requests 5                     how many requests to send
./demo --help
```

| Scenario | What it shows | Tasks |
|---|---|---|
| `hang` | the provider stops answering: are the server threads and `/actuator/health` still there? | 1, 2 |
| `retry-storm` | the payment provider answers 500: how many calls does one checkout make? | 3 |
| `declined` | the card is declined (402): is a 4xx retried? | 3 |
| `double-charge` | the provider takes the payment, then answers 503: is the customer charged twice? | 3 |
| `outage` | the pricing provider is down: does a circuit breaker stop the calls, and recover? | 4 |
| `bulkhead` | the provider is slow (10 s read timeout): do the other endpoints keep answering? | 5 |
| `fallback` | the provider fails: what does the customer see for a price, and for a payment? | 6 |

### `./inspect` — look inside

Starts the application and prints what you cannot see from outside:

1. **SETTINGS**: the timeouts, retry policies, concurrency limits and circuit breaker settings the
   application is really running with (read from the beans and annotations, not from the docs).
2. **THREADS**: a thread dump of Tomcat's request threads, summarised, while the provider hangs:
   their state and what each one is waiting for.
3. **CIRCUIT BREAKER**: the state and metrics of the `pricing` breaker while the provider fails.
4. **PROVIDER**: how many calls the provider received, how many payments it took.

`./inspect --requests 20` sends more requests while the provider hangs.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way (`*Test` are plain unit tests, `*IT` start
the application).

The tests never measure time. A slow provider holds its calls at a gate until the test lets them
go; the tests count requests, calls, threads and states. A test may check that a call **failed with
a timeout**, never how long it took.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/
├── resources/
│   └── application.properties    Tomcat 10 threads. THE TIMEOUTS (Task 2) AND THE BREAKER (Task 4) GO HERE
└── java/com/amigoscode/resilience/
    ├── pricing/
    │   ├── PricingClient.java     GET /prices/{sku} on the provider. Tasks 2, 3, 4, 5
    │   └── PriceService.java      the price to show. Task 6
    ├── checkout/
    │   ├── PaymentClient.java     POST /payments on the provider. Tasks 3, 4, 5
    │   └── CheckoutService.java   price, payment, order. Tasks 3 and 6
    ├── catalogue/                 GET /api/catalogue: needs nothing from the provider
    ├── web/
    │   └── ApiExceptionHandler.java   what our caller is told. Every task adds to it
    ├── provider/
    │   ├── ProviderClients.java   the two RestClients. Task 3
    │   ├── FakeProvider.java      the provider: an in-process HTTP server you can make hang or fail
    │   └── Provider*Exception     the kinds of failure, and ProviderErrors to tell them apart. Ready to use
    ├── threads/                   ServerThreads (Tomcat's pool) and ThreadReport (a thread dump, summarised)
    └── demo/                      the demo and inspect tools. Nothing to change here
```

| Endpoint | What it does |
|---|---|
| `GET /api/prices/{sku}` | The price for the product page. Asks the provider every time |
| `POST /api/checkout` | `{"sku":"sku-1","cardToken":"tok_visa"}`: a fresh price, the payment, the order. Optional `Idempotency-Key` header |
| `GET /api/catalogue` | The product list. Needs nothing from the provider |
| `GET /actuator/health` | What a load balancer or Kubernetes asks: are you alive? |

Every place you will change has a `TODO Task N` comment.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: no timeouts | `./check 1` (passes: it documents the cause) |
| 2 | Connect and read timeouts, and a deliberate 503 or 504 | `./check 2` |
| 3 | Retries that do not make it worse: one layer, only retryable failures, backoff, jitter, an idempotency key | `./check 3` |
| 4 | A circuit breaker (Resilience4j) | `./check 4` |
| 5 | A bulkhead: `@ConcurrencyLimit`, and why the default policy is not one | `./check 5` |
| 6 | Fallbacks: a cached price yes, a fake "payment succeeded" never | `./check 6` |
| 7 | Timeout budgets, deadlines, and the whole picture | you answer questions |

Each task ends with an inspection: run `./demo` and `./inspect` again and explain what changed.

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 29 of 29.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the problems and the fixes</summary>

**No timeouts (Task 1).** Spring Boot sets no connect or read timeout on `RestClient`
(`HttpClientSettings.defaults()` has none). A provider that accepts the connection and never answers
holds the calling thread for ever. Tomcat has a fixed pool of request threads, and
`/actuator/health` is served by the same pool, so ten stuck calls take the whole service down. In a
thread dump the stuck threads are `RUNNABLE`, inside the socket read: the JVM cannot tell waiting
for the network from working.

**Timeouts (Task 2).** `spring.http.clients.connect-timeout=250ms` and
`spring.http.clients.read-timeout=500ms`. Boot 4 renamed these from `spring.http.client.*`, and the
old names are silently ignored on 4.0.2. Then say
what happened on purpose: a timeout is a **504**, a failing provider a **503**, a 4xx from the
provider a **502** (we built a bad request). Never a 500, which says "this service has a bug".

**Retries (Task 3).** Three layers each retried 3 times (an HTTP interceptor, `@Retryable` on the
client, a loop in the service): 3 x 3 x 3 = **27 calls** for one checkout, a declined card sent 27
times, and a payment POST with no idempotency key charged twice. Fix: retry in **one** layer, the
client; only timeouts and 5xx/429, never a 4xx; 3 attempts with exponential backoff and jitter
(`@Retryable(includes = ..., maxRetries = 2, delay = 50, multiplier = 2, jitter = 25)`, Spring
Framework 7); and a POST only with an `Idempotency-Key` made **before** the first attempt.

**Circuit breaker (Task 4).** Resilience4j, count-based: of the last 5 calls, 50% failed, so it
opens. While open, calls fail in microseconds with `CallNotPermittedException` and the provider gets
nothing. After 5 s it goes half-open and lets 2 trial calls through: success closes it, failure opens
it again. Only timeouts and 5xx count as failures; a 4xx is ignored.

**Bulkhead (Task 5).** `@ConcurrencyLimit(4)` alone does not help: its default policy is `BLOCK`,
so the 5th caller waits, on a Tomcat thread, and the pool is gone again. With
`policy = ConcurrencyLimit.ThrottlePolicy.REJECT` the 5th caller gets an
`InvocationRejectedException` at once (a 503), and the other 6 threads stay free for health checks
and the catalogue.

**Fallbacks (Task 6).** A price can fall back to the last known price, marked `"source":"cache"`.
A payment cannot fall back to anything: the start code confirmed the order as PAID when the provider
failed. The honest answer is `503 PAYMENT_NOT_CONFIRMED`, with the idempotency key to retry safely.

**Budgets (Task 7).** Worst case for a price lookup: 3 attempts x 500 ms + 50 ms + 100 ms of
backoff (plus jitter), about 1.7 s. A checkout does two of those. If your caller gives up after 2
seconds, the last attempts are wasted work. Set timeouts from the outside in, and pass the deadline
down.

</details>
