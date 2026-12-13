# Guided Tasks — Timeouts, Retries and Circuit Breakers

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Timings, thread numbers, port numbers and idempotency keys will differ on your machine. The counts
and the `RESULT` lines should match.

**Before you start:** `cd start`. No Docker, nothing to start. Every `./demo`, `./inspect` and `./check` starts its own copy of the
application, with the fake provider inside it.

---

## Task 1: See It Break — No Timeouts

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

### What you should see

```
Scenario: hang | requests: 20
The provider stops answering: it holds every call and never replies.
20 customers open a product page at the same moment: GET /api/prices/sku-1.
  Tomcat request threads:                    10   (server.tomcat.threads.max)
  Read timeout:                              not set (wait for ever)   (spring.http.clients.read-timeout)

One second later:
  Tomcat threads busy:                       10 of 10
  Requests waiting in Tomcat's queue:        10
  Calls the provider is holding:             10
  Requests answered so far:                  0 of 20

THREAD DUMP of the Tomcat request threads (like jstack, summarised):
   10 x RUNNABLE      waiting for the provider to answer (in the socket read)
                            for example exec-1, top frame: sun.nio.ch.SocketDispatcher.read0

  GET /actuator/health:                      no answer within 3 s
  GET /api/catalogue (needs no provider):    no answer within 3 s
  Answered while the provider hung:          0 of 20
  (the provider was then released; the requests still waiting got their answer after that)

RESULT: DOWN. 10 of 10 server threads stuck waiting on the provider; /actuator/health did not answer.
```

### What just happened

| Who | What it is doing |
|---|---|
| Requests 1 to 10 | Each got a Tomcat thread, called the provider, and is waiting for an answer that never comes |
| Requests 11 to 20 | Read by Tomcat, waiting in its queue for a free thread. There is none |
| `GET /actuator/health` | Number 21 in the same queue |
| `GET /api/catalogue` | Number 22. It needs nothing from the provider, and it waits anyway |

Tomcat serves every request on a thread from one pool (10 here, 200 by default). The pool does not
know which requests call the provider. Ten slow calls are enough to use it up, and then **every**
endpoint waits, the health check included. A load balancer or Kubernetes sees a failed health check
and takes the instance out, or restarts it. The provider broke, and this service went down with it.

A slow dependency is worse than a dead one. A dead one refuses the connection and you fail in a
millisecond. A slow one holds your thread for as long as it likes.

### Read the thread dump

The 10 threads are `RUNNABLE`. Not `BLOCKED`, not `WAITING`. A thread inside a blocking socket read
is in native code, and the JVM reports it as runnable: it cannot tell "waiting for the network"
from "working". In a real incident, `jstack` shows a wall of `RUNNABLE` threads in
`SocketDispatcher.read0` while the CPU is idle. That picture means "everyone is waiting on a
socket", not "everyone is busy".

### Fewer requests than threads

`./demo --requests 5`:

```
  Tomcat threads busy:                       5 of 10
  ...
  GET /actuator/health:                      200
  GET /api/catalogue (needs no provider):    200
  Answered while the provider hung:          0 of 5

RESULT: STUCK. 5 of 5 requests got no answer while the provider hung; /actuator/health answered only because 5 of 10 threads were still free.
```

The service looks healthy. It is not: 5 threads are gone until the provider answers, and the next
5 slow requests finish the job. Outages like this start with green health checks.

### Look at the settings

`./inspect`, first block:

```
  Tomcat request threads:                    10
  HTTP client factory:                       simple
  connect timeout:                           not set: wait for ever
  read timeout:                              not set: wait for ever
  interceptors on paymentsRestClient:        RetryEverythingInterceptor
  @Retryable on PaymentClient.charge:        3 attempts, delay 0 ms x1.0, jitter 0 ms; retries on every exception
```

No timeouts. Spring Boot does not set any: `HttpClientSettings.defaults()` has no connect timeout
and no read timeout, and the JDK's HTTP clients wait for ever unless told otherwise. (Keep the two
retry lines in mind for Task 3.)

> **About `factory: simple`.** `application.properties` picks the JDK's `HttpURLConnection` for
> `RestClient`, so the request thread reads the socket itself and the thread dump is easy to read.
> With nothing else on the classpath, Boot would pick the JDK `HttpClient`; then the stuck threads
> show as `WAITING (parking)` in `CompletableFuture.get`, inside `JdkClientHttpRequest`. Different
> picture, same problem.

### Check

`./check 1` prints 3 of 3. These tests pass on purpose: they pin down the facts behind the outage
(10 threads for everything, a socket read with no timeout waits as long as the provider does and
shows as `RUNNABLE`, and Boot's defaults have no timeouts).

---

## Task 2: Timeouts, and a Clear 503 or 504

**The idea:** never wait for ever. Give up after a sensible time, free the thread, and tell the
caller what happened.

### Step 1: set the timeouts

Spring Boot 4 configures the `RestClient.Builder` it hands you from `spring.http.clients.*`. Add to
`application.properties`, in place of the `TODO Task 2` line:

```properties
spring.http.clients.connect-timeout=250ms
spring.http.clients.read-timeout=500ms
```

Two timeouts, two jobs:

- **connect timeout**: how long to wait for the TCP connection. A healthy server accepts in
  milliseconds, so keep it short. A long one only helps when the network is broken.
- **read timeout**: how long to wait for data once connected. Set it a little above the provider's
  slowest normal answer (its p99), not its average.

> **Boot 4 renamed these.** In Boot 3 they were `spring.http.client.connect-timeout` and
> `read-timeout`, without the "s". Boot 4.0.2 marks the old names as deprecated in the metadata
> and then ignores them: the application starts, no warning, and the timeout is not set. Copying a
> Boot 3 snippet gives you exactly the outage of Task 1. `./inspect` shows what is really set.

### Look before you go on

Run `./demo`:

```
  Answered while the provider hung:          20 of 20   (500 x 20)
  For example: {"timestamp":"2026-12-11T00:25:18.089Z","status":500,"error":"Internal Server Error","message":"I/O error on GET request for \"http://127.0.0.1:62222/prices/sku-1\": Read timed out","path":"/api/prices/sku-1"}

RESULT: UP, BUT 20 of 20 answers were 500 Internal Server Error: the caller cannot tell a slow provider from a bug in this service.
```

The service survives: every request was answered and health is green. But a 500 means "this
service has a bug". The caller cannot tell it from a `NullPointerException`, cannot decide whether
to retry, and your alerts page the wrong team. Half a fix.

### Step 2: say what kind of failure it was

`RestClient` throws a `ResourceAccessException` caused by a `SocketTimeoutException` for a timeout,
an `HttpServerErrorException` for a 5xx, and so on. `ProviderErrors.translate` (already written)
turns those into `ProviderTimeoutException`, `ProviderUnavailableException` or
`ProviderRejectedException`. In `PricingClient.price`, add a second `catch`:

```java
        } catch (HttpClientErrorException.NotFound e) {
            throw new UnknownProductException(sku, e);
        } catch (RestClientException e) {
            throw ProviderErrors.translate("pricing", e);
        }
```

Imports: `org.springframework.web.client.RestClientException` and
`com.amigoscode.resilience.provider.ProviderErrors`.

### Step 3: decide what the caller sees

In `ApiExceptionHandler`, replace the `TODO Task 2` comment:

```java
    @ExceptionHandler(ProviderTimeoutException.class)
    ProblemDetail timeout(ProviderTimeoutException e) {
        return problem(HttpStatus.GATEWAY_TIMEOUT, "PROVIDER_TIMEOUT", e.getMessage());
    }

    @ExceptionHandler(ProviderUnavailableException.class)
    ProblemDetail unavailable(ProviderUnavailableException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_UNAVAILABLE", e.getMessage());
    }

    @ExceptionHandler(ProviderRejectedException.class)
    ProblemDetail rejected(ProviderRejectedException e) {
        return problem(HttpStatus.BAD_GATEWAY, "PROVIDER_REJECTED", e.getMessage());
    }
```

Imports: the three exceptions from `com.amigoscode.resilience.provider`.

- **504 Gateway Timeout**: we are a gateway to the provider, and it did not answer in time.
- **503 Service Unavailable**: the provider is failing. Temporary: the caller may try later.
- **502 Bad Gateway** for a provider 4xx: the provider rejected a request **we** built. The caller
  did nothing wrong, so passing the provider's 400 through would blame them.

### After

`./demo` again:

```
  Answered while the provider hung:          20 of 20   (504 PROVIDER_TIMEOUT x 20)
  For example: {"detail":"The pricing provider did not answer in time (Read timed out)","instance":"/api/prices/sku-1","status":504,"title":"Gateway Timeout","code":"PROVIDER_TIMEOUT"}

RESULT: OK. 20 of 20 requests answered while the provider hung; /actuator/health answered 200.
```

`./check 2`: 4 of 4 pass.

### Inspect it

Look at the first block of the demo output again: `Tomcat threads busy: 10 of 10`, `Requests
waiting in Tomcat's queue: 0`, `Calls the provider is holding: 20`, `answered so far: 10 of 20`.

- The first 10 requests timed out after 500 ms, freeing their threads for the next 10. Requests now
  queue for half a second, not for ever.
- **The provider is holding 20 calls.** A timeout frees *your* thread. It does not tell the provider
  anything: it is still working on 10 requests nobody is listening to. Timeouts protect you, not
  the provider. Remember that for Task 4.
- With a timeout the top frame is `Net.poll` instead of `read0` (a wait with a deadline). Still `RUNNABLE`.

### How to say it in an interview

> "Every remote call needs a connect timeout and a read timeout, and Spring Boot sets neither by
> default. Without them one slow dependency holds a request thread per call, the pool runs out, and
> the whole service stops answering, health checks included. I set the connect timeout short and
> the read timeout just above the dependency's p99. When it fires I answer 504, and 503 when the
> dependency is failing, so the caller knows it is not our bug and can decide whether to retry."

---

## Task 3: Retries That Do Not Make It Worse

### Before

`./demo --scenario retry-storm`:

```
What the provider received (POST /payments):
  #1   +   28 ms  POST /payments  Idempotency-Key: (none)     -> 500
  #2   +   30 ms  POST /payments  Idempotency-Key: (none)     -> 500
  #3   +   36 ms  POST /payments  Idempotency-Key: (none)     -> 500
  ...
  #27  +   97 ms  POST /payments  Idempotency-Key: (none)     -> 500

  Customers told:                            201 x 1
  Payment calls the provider received:       27

RESULT: RETRY STORM. provider calls: 27 for 1 request. Every layer retried the layer below it.
```

27 calls in 70 ms, to a provider that is already failing. (And the customer was told 201: that is
Task 6.) `./demo --scenario declined` is the same with a declined card: 27 calls, every one
answered 402. And `./demo --scenario double-charge` ends with
`RESULT: CHARGED TWICE. 1 checkout, the provider took 2 payments.` The provider took the money, then crashed before it answered. The retry looked like a new payment.

### Find the three layers

| Layer | Where | Attempts |
|---|---|---|
| HTTP | `RetryEverythingInterceptor` on `paymentsRestClient` (`ProviderClients`) | 3 per call |
| Client | `@Retryable(maxRetries = 2, delay = 0)` on `PaymentClient.charge` | 3 per call |
| Service | the loop in `CheckoutService.chargeWithRetries` | 3 per call |

3 x 3 x 3 = 27. Each layer was added by someone who did not know about the others, and each one
looks reasonable on its own. That is how retry storms happen. A gateway or a service mesh in front
of you that also retries is a fourth factor.

### Step 1: delete the hidden layer

In `ProviderClients`, `paymentsRestClient` becomes the same as `pricingRestClient`:

```java
        return builder.baseUrl(provider.baseUri().toString()).build();
```

Delete `RetryEverythingInterceptor.java`. An interceptor cannot know whether a request is safe to
repeat, and it retries a 402 as happily as a 503.

### Step 2: one key per checkout, and no loop

In `CheckoutService`, delete `chargeWithRetries` and change `checkout`:

```java
    public Order checkout(String sku, String cardToken, String idempotencyKey) {
        Price price = pricing.price(sku);
        String key = idempotencyKey != null && !idempotencyKey.isBlank() ? idempotencyKey : UUID.randomUUID().toString();
        try {
            Payment payment = payments.charge(key, price.amountCents(), cardToken);
            return orders.paid(sku, price.amountCents(), payment.paymentId());
        } catch (RuntimeException e) {
            // TODO Task 6: ... (leave this catch alone for now)
            return orders.paid(sku, price.amountCents(), "pending-" + UUID.randomUUID());
        }
    }
```

The key is made **once, before the first attempt**, and passed in. If the client made it inside the
retried method, every attempt would get a new key and the provider could not recognise a repeat. If
the caller sent an `Idempotency-Key` header, we use theirs, so their own retry is safe too.

### Step 3: the client retries, carefully

Replace `PaymentClient.charge`:

```java
    @Retryable(includes = {ProviderTimeoutException.class, ProviderUnavailableException.class},
            maxRetries = 2, delay = 50, multiplier = 2, jitter = 25)
    public Payment charge(String idempotencyKey, long amountCents, String cardToken) {
        try {
            return http.post()
                    .uri("/payments")
                    .header("Idempotency-Key", idempotencyKey)
                    .body(new PaymentRequest(amountCents, cardToken))
                    .retrieve()
                    .body(Payment.class);
        } catch (HttpClientErrorException e) {
            if (e.getStatusCode().value() == 402) {
                throw new PaymentDeclinedException(e);
            }
            throw ProviderErrors.translate("payments", e);
        } catch (RestClientException e) {
            throw ProviderErrors.translate("payments", e);
        }
    }
```

Imports: `ProviderErrors`, `ProviderTimeoutException`, `ProviderUnavailableException`,
`HttpClientErrorException`, `RestClientException`.

`@Retryable` is Spring Framework 7's own (`org.springframework.resilience.annotation`), switched on
by `@EnableResilientMethods` on `ResilienceApplication`. No Spring Retry, no Resilience4j needed.

- `includes`: only failures that might go away. A 402 becomes `PaymentDeclinedException`, a
  `ProviderRejectedException`, which is not included, so it is never retried.
- `maxRetries = 2`: retries, not attempts. 3 attempts in all. (The start code had the same
  `maxRetries = 2`; without `includes` it retried everything, with no delay.)
- `delay = 50, multiplier = 2`: wait 50 ms, then 100 ms. Exponential backoff gives the provider
  time to recover instead of hitting it again at once.
- `jitter = 25`: each delay moves by up to 25 ms either way, at random. Without jitter, every client
  that failed at the same moment retries at the same moment, in waves.
- Note the defaults if you leave them out: every exception is retried, and `delay` is 1 second.

### Step 4: the price lookup is a GET, so retry it too

On `PricingClient.price`, the same annotation:

```java
    @Retryable(includes = {ProviderTimeoutException.class, ProviderUnavailableException.class},
            maxRetries = 2, delay = 50, multiplier = 2, jitter = 25)
    public Price price(String sku) {
```

Imports: `org.springframework.resilience.annotation.Retryable`, `ProviderTimeoutException`,
`ProviderUnavailableException`.

### After

`./demo --scenario retry-storm`:

```
What the provider received (POST /payments):
  #1   +   15 ms  POST /payments  Idempotency-Key: 222c58f0   -> 500
  #2   +   87 ms  POST /payments  Idempotency-Key: 222c58f0   -> 500
  #3   +  240 ms  POST /payments  Idempotency-Key: 222c58f0   -> 500

RESULT: OK. provider calls: 3 for 1 request.
```

`./demo --scenario double-charge`:

```
  #1   +   18 ms  POST /payments  Idempotency-Key: dcede267   -> 503
  #2   +   92 ms  POST /payments  Idempotency-Key: dcede267   -> 201
  ...
  Payments the provider took:                1   [pay-1 (key dcede267)]
  Repeats answered by Idempotency-Key:       1

RESULT: OK. 1 checkout, 2 calls, 1 payment taken: the retry carried the same Idempotency-Key.
```

The provider recognised the key and answered with the payment it had already taken. And
`./demo --scenario declined` now prints `RESULT: OK. provider calls: 1 for 1 request`, followed by
`RESULT: FAKE SUCCESS`, which is Task 6.

`./check 3`: 6 of 6. `./check 2`: still 4 of 4.

### Inspect it

- **The gaps.** In the retry-storm log the gaps were 72 ms and 153 ms: 50 and 100 ms of backoff,
  each moved by the jitter, plus the time of the call itself. Run it again and they change.
- **The cost.** `./demo` again: one second after the start, 0 of 20 requests are answered (it was
  10 of 20 after Task 2). A hung provider now costs a price lookup up to 3 x 500 ms + 50 + 100 ms
  (+ jitter), about 1.7 s, and the 20 requests still hold all 10 threads while they retry. Every
  retry is another read timeout's worth of a thread. Task 4 stops that.
- **GET and POST.** A timeout on a GET is harmless to repeat. A timeout on a POST means "I do not
  know if it happened". Without a key you must not retry it; with a key you may.

### How to say it in an interview

> "I retry only failures that can go away, timeouts, connection errors, 5xx and 429, never a 4xx,
> and only calls that are safe to repeat: a GET, or a POST with an idempotency key created once
> before the first attempt. A few attempts, exponential backoff, and jitter so clients do not retry
> in waves. And in one layer only: retries multiply, three layers of three is 27 calls for one
> click, sent to a service that is already struggling."

---

## Task 4: A Circuit Breaker

### Before

`./demo --scenario outage`:

```
  request   1  503 PROVIDER_UNAVAILABLE   provider calls so far:    3   breaker: CLOSED
  request   2  503 PROVIDER_UNAVAILABLE   provider calls so far:    6   breaker: CLOSED
  ...
  request  50  503 PROVIDER_UNAVAILABLE   provider calls so far:  150   breaker: CLOSED

RESULT: NO CIRCUIT BREAKER. 50 requests failed and every one of them reached the provider: 150 calls to a provider that is down.
```

Every request fails, after three attempts, slowly. The provider gets 150 calls while it is trying to
restart. Retries assume a failure is short; nothing here notices that it is not.

### Step 1: configure the breakers

`resilience4j-spring-boot4` (version 2.4.0, the first with a Spring Boot 4 module) is in the pom and
builds a `CircuitBreakerRegistry` from properties. Replace the `TODO Task 4` lines in
`application.properties`:

```properties
resilience4j.circuitbreaker.configs.default.sliding-window-type=COUNT_BASED
resilience4j.circuitbreaker.configs.default.sliding-window-size=5
resilience4j.circuitbreaker.configs.default.minimum-number-of-calls=5
resilience4j.circuitbreaker.configs.default.failure-rate-threshold=50
resilience4j.circuitbreaker.configs.default.wait-duration-in-open-state=5s
resilience4j.circuitbreaker.configs.default.permitted-number-of-calls-in-half-open-state=2
resilience4j.circuitbreaker.configs.default.record-exceptions=com.amigoscode.resilience.provider.ProviderTimeoutException,com.amigoscode.resilience.provider.ProviderUnavailableException
resilience4j.circuitbreaker.configs.default.ignore-exceptions=com.amigoscode.resilience.provider.ProviderRejectedException
resilience4j.circuitbreaker.instances.pricing.base-config=default
resilience4j.circuitbreaker.instances.payments.base-config=default
```

Read it as: look at the last 5 calls; once there are at least 5, if 50% or more failed, **open**.
Stay open 5 seconds, then go **half-open** and let 2 trial calls through. Only a timeout or an
unavailable provider is a failure. A 4xx is ignored: the provider answered, so it is up.

> **Why both lists?** With only `record-exceptions`, Resilience4j counts every other exception as a
> **success**. A run of 400s would then look like a healthy provider in the metrics. With
> `ignore-exceptions` they are not counted at all.

### Step 2: put every attempt through the breaker

In `PricingClient`, take the registry in the constructor and split `price`:

```java
    private final RestClient http;
    private final CircuitBreaker breaker;

    public PricingClient(@Qualifier("pricingRestClient") RestClient http, CircuitBreakerRegistry breakers) {
        this.http = http;
        this.breaker = breakers.circuitBreaker("pricing");
    }

    @Retryable(...)                       // unchanged
    public Price price(String sku) {
        try {
            return breaker.executeSupplier(() -> fetch(sku));
        } catch (CallNotPermittedException e) {
            throw new CircuitOpenException("pricing", e);
        }
    }

    private Price fetch(String sku) {
        try {
            // ... the old body of price(), unchanged
```

Do the same in `PaymentClient`: a `breakers.circuitBreaker("payments")`, and `charge` calls a new
private `post(idempotencyKey, amountCents, cardToken)` that holds the old body. Imports:
`io.github.resilience4j.circuitbreaker.CallNotPermittedException`, `CircuitBreaker`,
`CircuitBreakerRegistry` and `com.amigoscode.resilience.provider.CircuitOpenException`.

The breaker is **inside** the retry: the `@Retryable` proxy calls `price` up to 3 times, and each
attempt is one call the breaker counts. When the breaker is open, `CallNotPermittedException`
becomes `CircuitOpenException`, which is not in `includes`, so the retry stops at once instead of
retrying a call that cannot happen.

### Step 3: tell the caller

In `ApiExceptionHandler`:

```java
    @ExceptionHandler(CircuitOpenException.class)
    ProblemDetail circuitOpen(CircuitOpenException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "CIRCUIT_OPEN", e.getMessage());
    }
```

### After

`./demo --scenario outage`:

```
  request   1  503 PROVIDER_UNAVAILABLE   provider calls so far:    3   breaker: CLOSED
  request   2  503 CIRCUIT_OPEN           provider calls so far:    5   breaker: OPEN
  request   3  503 CIRCUIT_OPEN           provider calls so far:    5   breaker: OPEN
  ...
  request  50  503 CIRCUIT_OPEN           provider calls so far:    5   breaker: OPEN
  ...
RESULT: OPEN. 48 of 50 requests failed fast, provider received 5 calls.

The provider recovers. The breaker stays open for 5.0 s, then lets trial calls through.
  trial 1  200                        provider calls so far:   6   breaker: HALF_OPEN
  trial 2  200                        provider calls so far:   7   breaker: CLOSED
  trial 3  200                        provider calls so far:   8   breaker: CLOSED
  Breaker transitions:                       CLOSED -> OPEN, OPEN -> HALF_OPEN, HALF_OPEN -> CLOSED

RESULT: CLOSED again. The trial calls succeeded, so the breaker closed by itself.
```

From 150 calls to 5. Request 1 made 3 calls (3 failures, below the minimum of 5). Request 2 made 2:
the 5th failure filled the window at 100% and opened the breaker, so the third attempt was refused
without being sent. After that, nothing reaches the provider. When it recovers, nobody has to flip
a switch: the first call after 5 seconds is a trial, two good trials close the breaker.

`./check 4`: 6 of 6. The tests never wait 5 seconds: they move the breaker to half-open by hand
(`transitionToHalfOpenState()`), which is exactly what the wait does. A test that sleeps 5 s and
hopes is slow, and flaky on a busy CI machine.

### Inspect it

`./inspect`:

```
3. CIRCUIT BREAKER 'pricing': the provider answers 500, 10 requests one after another
  ...
  State:                                     OPEN
  Failure rate:                              100%
  Calls in the window (buffered):            5
    failed / successful:                     5 / 0
  Calls not permitted (failed fast):         9
```

- **Buffered calls**: the window of the last 5 calls. Below `minimum-number-of-calls` the failure
  rate is not even calculated, so one unlucky call cannot open the breaker.
- **Not permitted**: calls refused while open. 9, not 8: request 2's third attempt counts too.
- Half-open allows exactly 2 calls in flight. A third request arriving while those two are running
  is refused with `CallNotPermittedException`, like when it is open.

### How to say it in an interview

> "A circuit breaker counts the failures of calls to one dependency. Closed, calls go through. When
> the failure rate over a window crosses a threshold it opens, and calls fail immediately without
> being sent, which protects the dependency while it recovers and frees our threads. After a wait
> it goes half-open and lets a few trial calls through; success closes it, failure opens it again.
> I count only timeouts and 5xx, never 4xx, and I put it inside the retry so an open breaker stops
> the retries too."

---

## Task 5: A Bulkhead — Limit the Calls That Can Wait

### Before

```bash
./demo --scenario bulkhead
```

This scenario raises the read timeout to 10 seconds: a provider that is slow, not dead. The output
is the Task 1 picture again, `RESULT: DOWN. 10 of 10 server threads stuck waiting on the provider`.
Timeouts and a breaker do not help while calls are slow but not failing. Nothing has failed yet;
everything is waiting.

### Step 1: a concurrency limit, the obvious way

Spring Framework 7 has `@ConcurrencyLimit`. On `PricingClient.price`, above `@Retryable`:

```java
    @ConcurrencyLimit(4)
```

Import `org.springframework.resilience.annotation.ConcurrencyLimit`. Run
`./demo --scenario bulkhead`:

```
One second later:
  Tomcat threads busy:                       10 of 10
  Requests waiting in Tomcat's queue:        10
  Calls the provider is holding:             4

THREAD DUMP of the Tomcat request threads (like jstack, summarised):
    6 x WAITING       waiting for a permit at @ConcurrencyLimit
                            for example exec-1, top frame: jdk.internal.misc.Unsafe.park
    4 x RUNNABLE      waiting for the provider to answer (in the socket read)
                            for example exec-2, top frame: sun.nio.ch.Net.poll

  GET /actuator/health:                      no answer within 3 s

RESULT: DOWN. 10 of 10 server threads stuck waiting on the provider (4 waiting on the provider, 6 waiting for a permit); /actuator/health did not answer.
```

The limit works: only 4 calls reach the provider. And the service is still down. The default
policy of `@ConcurrencyLimit` is `BLOCK`: the 5th caller **waits** for a permit, and it waits on a
Tomcat thread. You moved the queue from the provider to the permit, and the pool is gone again.
`./check 5` still fails 2 of 3. A limit that queues is a throttle, not a bulkhead.

### Step 2: turn the extra calls away

```java
    @ConcurrencyLimit(limit = 4, policy = ConcurrencyLimit.ThrottlePolicy.REJECT)
```

Put the same annotation on `PaymentClient.charge`: the payment endpoint is its own compartment.
A rejected call throws Spring's `InvocationRejectedException` at once. Tell the caller, in
`ApiExceptionHandler`:

```java
    @ExceptionHandler(InvocationRejectedException.class)
    ProblemDetail busy(InvocationRejectedException e) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_BUSY",
                "Too many calls are already waiting for the provider: " + e.getMessage());
    }
```

Import `org.springframework.resilience.InvocationRejectedException`.

### After

`./demo --scenario bulkhead`:

```
THREAD DUMP of the Tomcat request threads (like jstack, summarised):
    6 x WAITING       idle: waiting for a request
    4 x RUNNABLE      waiting for the provider to answer (in the socket read)
                            for example exec-7, top frame: sun.nio.ch.Net.poll

  GET /actuator/health:                      200
  GET /api/catalogue (needs no provider):    200
  Answered while the provider hung:          16 of 20   (503 PROVIDER_BUSY x 16)

RESULT: OK. 4 calls waited on the provider, 16 requests were turned away at once with 503; /actuator/health and /api/catalogue answered.
```

The provider can hold at most 4 of our 10 threads, whatever it does. The other 6 are idle and
serve health checks and the catalogue.

`./check 5`: 3 of 3.

### Inspect it

- **Which runs first?** On a method with both annotations, the concurrency limit wraps the retry
  (we checked the call stack: `ConcurrencyLimitInterceptor`, then `AbstractRetryInterceptor`, then
  the method). A permit is held for all attempts of one request, backoff included. So 4 permits
  means 4 user requests in flight, and a rejected request is never retried.
- **Why not more threads?** `server.tomcat.threads.max=500` moves the cliff, it does not remove it.
  A provider that takes 60 s at 100 requests a second needs 6,000 threads. Virtual threads make
  waiting cheap, but the waiting requests still pile up. A bulkhead makes the limit explicit and
  fails the excess fast.
- Resilience4j has a bulkhead too (`maxWaitDuration = 0` rejects at once). Spring's
  `@ConcurrencyLimit` with `REJECT` does the same job with no extra library.

### How to say it in an interview

> "A bulkhead caps how much of my service one dependency can use. I cap concurrent calls to the
> slow dependency, say at 4, and reject the 5th immediately with a 503, so the rest of the threads
> keep serving health checks and other endpoints. The policy matters: a limit where extra callers
> wait is not a bulkhead, because the waiting callers are still holding request threads."

---

## Task 6: Fallbacks, and What Never to Fake

### Before

`./demo --scenario fallback`:

```
1. The provider is healthy. A customer looks at a product.
  GET /api/prices/sku-1:                     200   {"sku":"sku-1","amountCents":2499,"source":"provider"}
2. The pricing provider fails (500). Another customer looks at the same product.
  GET /api/prices/sku-1:                     503 PROVIDER_UNAVAILABLE   {"detail":"The pricing provider answered 500","instance":"/api/prices/...
3. Pricing is back, the payment provider fails (500). A customer checks out.
  POST /api/checkout:                        201
  Orders marked PAID:                        1
  Payments the provider took:                0

RESULT: FAKE SUCCESS. The customer was told the payment succeeded (201, order PAID) and the provider took 0 payments.
RESULT: NO FALLBACK. The product page got 503 PROVIDER_UNAVAILABLE while the price from a moment ago was known.
```

Two problems, opposite ways round. The product page shows an error although we knew the price a
second ago. The checkout says "paid" although nobody paid: the `catch (RuntimeException e)` in
`CheckoutService` confirms the order whatever happened, a declined card included.

### Step 1: a price can fall back

In `PriceService`:

```java
    public Price price(String sku) {
        try {
            Price price = client.price(sku);
            lastKnown.remember(price);
            return price;
        } catch (ProviderTimeoutException | ProviderUnavailableException | CircuitOpenException
                 | InvocationRejectedException e) {
            return lastKnown.find(sku)
                    .map(Price::fromCache)
                    .orElseThrow(() -> e);
        }
    }
```

Imports: the three provider exceptions and `InvocationRejectedException`.

- Only "the provider cannot answer" falls back. A 404 (`UnknownProductException`) or another
  rejection does not: the provider answered, and the answer was no.
- The price is marked `"source":"cache"`, so the page can say "price may have changed".
- Never seen it? The error stays. A fallback must not invent data. (A default list price from the
  catalogue would also be honest, if the page says so.)
- `CheckoutService` calls `PricingClient` directly, not `PriceService`: a stale price is fine to
  show, not to charge.

### Step 2: a payment cannot

In `CheckoutService`, replace the `catch (RuntimeException e)` block:

```java
        } catch (ProviderTimeoutException | ProviderUnavailableException | CircuitOpenException
                 | InvocationRejectedException e) {
            throw new PaymentNotConfirmedException(key, e);
        }
```

Imports: the three provider exceptions and `InvocationRejectedException`.

`PaymentDeclinedException` is not caught any more: a declined card is a declined card.

### Step 3: say so

In `ApiExceptionHandler`:

```java
    @ExceptionHandler(PaymentDeclinedException.class)
    ProblemDetail declined(PaymentDeclinedException e) {
        return problem(HttpStatus.PAYMENT_REQUIRED, "PAYMENT_DECLINED", e.getMessage());
    }

    @ExceptionHandler(PaymentNotConfirmedException.class)
    ProblemDetail notConfirmed(PaymentNotConfirmedException e) {
        ProblemDetail problem = problem(HttpStatus.SERVICE_UNAVAILABLE, "PAYMENT_NOT_CONFIRMED", e.getMessage());
        problem.setProperty("idempotencyKey", e.idempotencyKey());
        return problem;
    }
```

Imports: both from `com.amigoscode.resilience.checkout`. Spring picks the most specific handler, so
`PaymentDeclinedException` gets the 402 even though it is also a `ProviderRejectedException`.

### After

`./demo --scenario fallback`:

```
2. The pricing provider fails (500). Another customer looks at the same product.
  GET /api/prices/sku-1:                     200   {"sku":"sku-1","amountCents":2499,"source":"cache"}
3. Pricing is back, the payment provider fails (500). A customer checks out.
  POST /api/checkout:                        503 PAYMENT_NOT_CONFIRMED
  Orders marked PAID:                        0
  Payments the provider took:                0

RESULT: OK. The price came from the cache (marked "cache"); the checkout was refused with 503 PAYMENT_NOT_CONFIRMED and no order is marked PAID.
```

`./demo --scenario declined` now ends with `402 PAYMENT_DECLINED x 1` and `RESULT: OK. provider
calls: 1 for 1 request: a 4xx is not retried.`

`./check`: 29 of 29.

### Inspect it

The 503 body carries the idempotency key. The client can retry with it, and if the first payment
did go through after all, the provider answers with that payment instead of taking a second one.

A payment that **timed out** is the hard case: we do not know whether the customer paid. The honest
status is "unknown", not "failed" and not "paid". A real system records the order as pending and
**reconciles**: it asks the provider later, by idempotency key, what happened. What it never does
is guess.

### How to say it in an interview

> "A fallback is fine for data you display: the last known price, marked as such, or a default
> recommendation. It is never fine for something that moves money or makes a promise. If the
> payment provider fails, I tell the customer the payment is not confirmed and give them a safe way
> to retry, with the same idempotency key. If it timed out, the state is unknown, and I reconcile
> with the provider instead of guessing."

---

## Task 7: Timeout Budgets, Deadlines, and the Whole Picture

No code. Numbers and arguments.

### The worst case of one request

With the settings from Tasks 2 and 3, a price lookup against a provider that hangs:

| | Time |
|---|---|
| Attempt 1: read timeout | 500 ms |
| Backoff 1: 50 ms, jitter up to 25 ms | up to 75 ms |
| Attempt 2 | 500 ms |
| Backoff 2: 100 ms, jitter up to 25 ms | up to 125 ms |
| Attempt 3 | 500 ms |
| **Total** | **about 1.7 s** |

A checkout makes a price lookup and a payment: up to about 3.4 s. If the mobile app gives up after
2 seconds, the payment's later attempts can never reach anyone. They still cost a thread, a permit
and a call to the provider. Worse: the customer taps again, and now there are two checkouts.

### Budgets, from the outside in

Timeouts must shrink as you go down the call chain. If the app waits 2 s, the gateway must answer
in less, the checkout service in less than that, and its calls to the provider in less again,
retries included. Set them the other way round and the outer layer gives up while the inner layers
are still working, and retrying, for nobody.

Spring's `@Retryable` can cap the retries as a whole: its `timeout` attribute. We measured it: with
attempts of 100 ms, `maxRetries = 5`, `delay = 100` and `timeout = 350`, it stopped after 2
attempts; without the timeout it would have made 6. A retry budget like that keeps the worst case inside what your caller allows.

### Deadline propagation, honestly

A fixed budget per layer is a guess. **Deadline propagation** passes the real remaining time down:
the caller sends "answer within 1,200 ms" (gRPC does this with a deadline; over HTTP it is a header
you agree on), every service subtracts what it has spent, uses the rest as its timeout, and does
not start an attempt it cannot finish. It saves real work in deep call chains.

What it costs: every service in the chain must read, honour and forward it; time spent on the
network and in queues is not seen by anyone; and clocks on different machines disagree if you send
an absolute time instead of a remaining duration. Most teams start with timeouts that shrink down
the chain and a retry budget, and add deadlines where the chain is deep.

### The gateway in front

If the API gateway retries once on 503 and 504, it multiplies too: one tap can cause 2 x 3 = 6
calls to the provider. While the breaker is open, the retry costs only microseconds and no provider
call. Count every layer, including the ones you do not own.

### The whole picture

Run every scenario in `start/` and in `solution/`:

| Scenario | start/ | solution/ |
|---|---|---|
| `hang` | DOWN: 10 of 10 threads stuck, health silent | OK: every request answered 503 or 504, health 200 |
| `retry-storm` | 27 provider calls for 1 checkout | 3 |
| `declined` | 27 calls, then "paid" | 1 call, 402 |
| `double-charge` | 2 payments taken | 1 |
| `outage` | 50 calls (150 once Task 3 retries) | 5, then it closes by itself |
| `bulkhead` | DOWN | 4 waiting, 16 turned away, health 200 |
| `fallback` | error page, and a fake payment | cached price, 503 PAYMENT_NOT_CONFIRMED |

| Tool | The failure it handles | What it cannot do |
|---|---|---|
| Timeout | a call that never ends | protect the provider, which keeps working on abandoned calls |
| Retry | a failure that goes away by itself | help with a long outage: it makes it worse |
| Circuit breaker | a dependency that is down for a while | help while calls are slow but not failing yet |
| Bulkhead | a dependency that is slow and holds your threads | make anything faster |
| Fallback | a page that can live with old or default data | apply to anything that moves money |

### How to say it in an interview

> "When a dependency is slow, the danger is that it takes my threads with it. Timeouts make every
> call end. Retries, carefully, cover short blips. A circuit breaker stops calling a dependency that
> is clearly down and lets it recover. A bulkhead caps how many threads it can hold while it is
> slow. Fallbacks give the customer something useful, but only where old data is honest. And the
> timeouts have to fit inside what my caller allows me, retries included."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).
