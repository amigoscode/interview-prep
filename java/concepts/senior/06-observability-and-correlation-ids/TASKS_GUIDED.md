# Guided Tasks — Observability and Correlation Ids

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

All output below was copied from real runs. Times, ids, order numbers and the exact order of the
lines will differ on your machine, because 50 requests really do run at the same moment. The counts
and the `RESULT` lines should match: the payment service holds every charge until all 50 have
arrived, so the overlap is not left to chance.

**Before you start**

```bash
cd start
```

No `docker compose up`: this project has no containers.

---

## Task 1: See It Break

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: orders | 50 orders at the same moment, number 37 is paid with an expired card

Answered 201 Created:              49
Answered 422:                      1   (order 41: Payment for order 41 was declined: card_expired)
X-Request-Id in the answers:       none

THE LOG, AS THE CONSOLE PRINTED IT (lines 332 to 347 of 448, around the error)
  2026-12-11T00:09:34.147Z  INFO 95614 --- [order-service] [TaskExecutor-15] c.a.o.orders.NotificationService         : Sending confirmation email for order 21 to user-19
  2026-12-11T00:09:34.125Z  INFO 95614 --- [order-service] [ment-service-40] payment-service                          : Charge for order 35 approved: pay-000035
  2026-12-11T00:09:34.146Z ERROR 95614 --- [order-service] [-auto-1-exec-35] c.a.observability.orders.OrderService    : Order 41 failed: payment declined (card_expired)   (+66 lines of stack trace)
  2026-12-11T00:09:34.151Z  INFO 95614 --- [order-service] [-auto-1-exec-31] c.a.observability.orders.OrderService    : Order 35 confirmed, payment pay-000035
  2026-12-11T00:09:34.125Z  INFO 95614 --- [order-service] [ment-service-45] payment-service                          : Charge for order 45 approved: pay-000045
  ...

Order 41 failed. Which of these lines belong to that request?
Only the ones that happen to print its order number. The price, the fraud check and the
payment service's lines do not say which order they were for, and 50 orders were in flight.

WHERE THE LINES CAME FROM
  part               threads (for example)      lines  with a request id
  request thread     http-nio-auto-1-exec-6       150                  0
  pricing pool       pricing-2                     50                  0
  fraud check        fraud-check-6                 50                  0
  @Async email       SimpleAsyncTaskExecut...      98                  0
  payment service    payment-service-6            100                  0

RESULT: LOST. 448 log lines, 0 carry a request id. Nothing ties the lines of the failed order together.
```

(The demo shows 16 lines; a few are left out here.) Look at the timestamps: they are not even in
order. Each thread takes the time when it logs, then waits its turn for the console.

### One order, five threads

Open `OrderService.place`. One order writes 7 lines (9 when it is confirmed), from five places:

| Line | Where it runs | Thread |
|---|---|---|
| `Placing order 41 ...` | `OrderService`, the request itself | Tomcat's `http-nio-auto-1-exec-35` |
| `Priced 2 x monitor at 378.00` | `PricingService`, through `CompletableFuture.supplyAsync(..., pricingExecutor)` | `pricing-4` |
| `Fraud check passed for user-37` | `FraudCheck`, on `fraudCheckExecutor` | a virtual thread, `fraud-check-41` |
| `Charging 378.00 for order 41` | `PaymentClient` | the request thread |
| `Charge request for order 41 ...`, `... declined` | the payment service, another "service" | `payment-service-43` |
| `Order 41 failed ...` or `... confirmed` | `OrderService` | the request thread |
| `Sending confirmation email ...`, `... sent` | `NotificationService`, an `@Async` method | `SimpleAsyncTaskExecutor-15` |

The price and the fraud check lines do not mention the order at all. With 50 orders in flight,
nothing says which of the 50 `Priced ...` lines was for order 41.

### Search for what you have

Support gave you the time and, if you are lucky, a request id from a gateway. `./inspect` plays the
gateway: it sends the 50 orders with `X-Request-Id: req-001` to `req-050`.

```bash
./inspect
```

```
REQUEST req-037
  answer:                          422 {"detail":"Payment for order 16 was declined: card_expired",...
  X-Request-Id in the answer:      (no header)

EVERY LOG LINE THAT CONTAINS req-037 (0 of 448 lines, 0 threads, 0 parts of the system)
  None. No line printed on the console contains req-037.
  The order service called it order 16. Searching for "order 16" instead finds 5 lines:
  00:51:50.304  http-nio-auto-1-... request thread   INFO  Placing order 16: 2 x monitor for user-37
  00:51:50.306  http-nio-auto-1-... request thread   INFO  Charging 378.00 for order 16
  00:51:50.327  payment-service-9   payment service  INFO  Charge request for order 16: 378.00 on card tok_expired
  00:51:50.358  payment-service-9   payment service  WARN  Charge for order 16 declined: card expired
  00:51:50.375  http-nio-auto-1-... request thread   ERROR Order 16 failed: payment declined (card_expired) (+66 lines)
  The price, the fraud check and the email lines of that order are in the log too, somewhere, but nothing in them says so.
```

The gateway's id went nowhere: not into a log line, not back to the caller. And searching for the
order number only finds the lines whose message happens to contain it: 5 of the order's 7. (The
error line says `Order 16`, with a capital O: `./inspect` searches without case, a quick grep
would miss it.)

### What Boot already does

```bash
./demo --scenario trace
```

```
WHAT THE PAYMENT SERVICE RECEIVED FOR ORDER 34
  traceparent:                     (no header)
  X-Request-Id:                    (no header)

TRACE IDS IN THE LOG LINES OF ORDER 34
  order service:                   a2d1152f44b49945667c24d64063fc0e in 3 lines
  payment service:                 (none) in 2 lines

RESULT: NOT PROPAGATED. The payment service received no traceparent header: its lines cannot be joined to the order service's lines of order 34.
```

Surprise: three lines of the order service do have a trace id in their MDC. Boot 4 with
`spring-boot-starter-opentelemetry` starts a trace for every request, and Micrometer Tracing puts
`traceId` and `spanId` in the MDC of the request thread. Even with
`management.tracing.export.enabled=false`, as `application.properties` has it: that switches off
exporting the spans, and Boot then leaves the trace id out of the console pattern. It is in the
MDC, and you cannot see it.

Three lines, because only the request thread has it: placing, charging, failed. The pricing pool and
the virtual thread start with an empty MDC. The payment service gets no `traceparent` header at all.

### The MDC

`./check 1` passes from the start: its two tests, in `MdcFactsTest`, document how the MDC works.
The MDC (Mapped Diagnostic Context) is a `Map<String, String>` that SLF4J keeps **per thread**, in a
`ThreadLocal`. Whatever you put in it can be printed with every log line written on that thread:
by the log pattern (`%X{requestId}`) or as a field of a JSON line. That is the whole mechanism of a
correlation id. And the two tests are its two traps:

1. Another thread does not see it. Every `supplyAsync`, every `@Async`, every executor starts with
   the MDC of the thread that runs the task, not of the thread that asked for it.
2. A pool thread keeps what nobody removed. Tomcat reuses its threads. If a request leaves its id
   in the MDC, the next request on that thread logs with the wrong id. A wrong id is worse than
   none: it sends you to the wrong request.

### How to say it in an interview

> "With fifty requests in flight, the log is an interleaved wall of lines from many threads, and a
> line only belongs to a request if it says so. So the first thing I need is a correlation id in
> every line. In Java that means the MDC, which is per thread, so I have to watch every place the
> work moves to another thread, and clean it up, because threads are reused."

---

## Task 2: Give Every Request an Id

**The idea:** one filter in front of every request. It takes the caller's id or makes one, puts it in
the MDC for the duration of the request, returns it in the response, and takes it out again.

### Step 1: the filter

Replace `web/CorrelationIdFilter.java` with:

```java
package com.amigoscode.observability.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-Request-Id";
    public static final String MDC_KEY = "requestId";

    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = idFor(request.getHeader(HEADER));
        MDC.put(MDC_KEY, requestId);
        response.setHeader(HEADER, requestId);
        try {
            chain.doFilter(request, response);
        } finally {
            MDC.remove(MDC_KEY);
        }
    }

    static String idFor(String incoming) {
        if (incoming != null && SAFE.matcher(incoming).matches()) {
            return incoming;
        }
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
}
```

Line by line:

- **`OncePerRequestFilter`**: once per request, even when it is forwarded inside the server.
- **`idFor`**: the caller's id if there is one, so a gateway, another service or a support engineer
  replaying a request can choose it. But only if it is safe. A header is input from outside: a
  newline in it would let a caller write fake lines into your log (log injection), and a 10 KB value
  would end up in every line. Anything else gets a fresh id.
- **`response.setHeader` before the chain**: once the controller has written the body, the headers
  are already on their way and a header set afterwards is silently lost.
- **`MDC.remove` in `finally`**: the thread goes back to Tomcat's pool when the request ends, also
  when it ends with an exception. `remove`, not `clear`: other code keeps values in the MDC too (the
  trace id, for one), and they are not yours to delete.

### Step 2: print it

The MDC is filled; nothing prints it yet. Add to `src/main/resources/application.properties`:

```properties
# Task 2: the request id in every log line. \u0020 is a space.
logging.pattern.correlation=[%X{requestId:-}]\u0020
```

Boot's default console pattern has a slot for exactly this, between the thread name and the logger
name. `%X{requestId:-}` prints the MDC value, or nothing. The pattern needs a space at the end, and
editors like to delete a trailing space in a `.properties` file; `\u0020` is a space they leave alone.

### Check

`./check 2` prints `6 of 6 pass`. The four `Filter:` tests run the filter alone, with Spring's mock
request and response, one request after the other on the test thread: exactly what Tomcat does
with a thread it reuses. The two others
start the application and capture every log line with a Logback `ListAppender`
(`support/LogCapture`), then check both the MDC of each line and the text the console would print.

### Inspect

```bash
./demo
```

```
WHERE THE LINES CAME FROM
  part               threads (for example)      lines  with a request id
  request thread     http-nio-auto-1-exec-6       150                150
  pricing pool       pricing-2                     50                  0
  fraud check        fraud-check-6                 50                  0
  @Async email       SimpleAsyncTaskExecut...      98                  0
  payment service    payment-service-6            100                  0

SEARCH THE LOG FOR 6e7921a21ea848ac (3 lines)
  2026-12-11T00:13:10.262Z  INFO 5264 --- [order-service] [-auto-1-exec-35] [6e7921a21ea848ac] c.a.observability.orders.OrderService    : Placing order 40: 2 x monitor for user-37
  ...

RESULT: LOST. 448 log lines, 150 carry a request id. 298 lines cannot be tied to the request that wrote them.
```

Better: the error line now has an id, and the answer carries it back (`X-Request-Id in the answers:
yes`). But a search for it finds 3 of the order's 7 lines: the request thread's. The price, the
fraud check and the payment service are still anonymous. And in the wall of lines, the email lines
print `[]`: the filter's id is not on their thread.

`./inspect` now shows `X-Request-Id in the answer: req-037` and finds 3 lines for it.

### How to say it in an interview

> "I add a servlet filter at the start of the chain. It takes the X-Request-Id header if the caller
> sent a sane one, otherwise it generates an id, puts it in the MDC and in the response header, and
> removes it from the MDC in a finally block, because Tomcat reuses threads. The log pattern prints
> it with %X. I validate the incoming value, because a header is user input and ends up in every
> log line."

---

## Task 3: Keep the Id Across Threads

### Before

```bash
./check 3
```

```
  [FAIL] The fraud check line (a virtual thread) carries the request id
           error: org.opentest4j.AssertionFailedError: [[fraud-check-52] com.amigoscode.observability.orders.FraudCheck requestId=null traceId=null: Fraud check passed for user-3 (189.00)]
           expected: "it-fraud-check"
  ...
  1 of 5 pass
```

The MDC is a `ThreadLocal`, and these three run on other threads. Nothing copies it.

### Step 1: a TaskDecorator that copies the MDC

Spring has a hook for exactly this: a `TaskDecorator` wraps every task an executor is given.
`decorate` runs on the thread that **submits** the task; the `Runnable` it returns runs on the
thread that **runs** it. So: take a copy of the MDC in `decorate`, and install it in the `Runnable`.

Replace the body of `async/MdcTaskDecorator.java` (keep `@Component` and `@Order`):

```java
@Override
public Runnable decorate(Runnable task) {
    Map<String, String> submitter = MDC.getCopyOfContextMap();     // runs on the submitting thread
    return () -> {                                                 // runs on the worker thread
        Map<String, String> worker = MDC.getCopyOfContextMap();
        replaceMdc(submitter);
        try {
            task.run();
        } finally {
            replaceMdc(worker);
        }
    };
}

private static void replaceMdc(Map<String, String> context) {
    if (context == null) {
        MDC.clear();
    } else {
        MDC.setContextMap(context);
    }
}
```

Imports: `java.util.Map` and `org.slf4j.MDC`. The worker's own MDC goes back in `finally`, so a pool
thread never keeps a request id that is not its own: that is the trap from Task 1, and
`poolThreadsForget` is the test that would catch it.

Run `./check 3`. **Still 1 of 5.** The decorator is a bean, and no executor uses it.

### Step 2: executors that take the decorator

Boot applies every `TaskDecorator` bean to the executors **it builds**. If there is more than one
`TaskDecorator` bean, it chains them in `@Order` order. But `ExecutorsConfig` builds its two
executors with `Executors.newFixedThreadPool` and `Executors.newThreadPerTaskExecutor`, which have
never heard of Spring. Build them with the builders Boot configures instead. Replace
`async/ExecutorsConfig.java`:

```java
package com.amigoscode.observability.async;

import org.springframework.boot.task.SimpleAsyncTaskExecutorBuilder;
import org.springframework.boot.task.ThreadPoolTaskExecutorBuilder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

@Configuration
class ExecutorsConfig {

    /** A pool of 4 platform threads, named pricing-1 to pricing-4. */
    @Bean
    ThreadPoolTaskExecutor pricingExecutor(ThreadPoolTaskExecutorBuilder builder) {
        return builder.corePoolSize(4).maxPoolSize(4).threadNamePrefix("pricing-").build();
    }

    /** A new virtual thread for every task, named fraud-check-1, fraud-check-2, ... */
    @Bean
    SimpleAsyncTaskExecutor fraudCheckExecutor(SimpleAsyncTaskExecutorBuilder builder) {
        return builder.virtualThreads(true).threadNamePrefix("fraud-check-").build();
    }
}
```

`SimpleAsyncTaskExecutor` with `virtualThreads(true)` starts a virtual thread per task, like
`newThreadPerTaskExecutor` did, and it accepts a decorator. `OrderService` only needs an `Executor`,
so nothing else changes.

```
  [FAIL] The confirmation email lines (@Async) carry the request id
           [SimpleAsyncTaskExecutor-1] com.amigoscode.observability.orders.NotificationService requestId=null traceId=debd9a61c3f886d653b7f0bf416ba0ed: Sending confirmation email for order 1 to user-3
  [FAIL] 50 orders at the same moment: every line of the order service carries the id of its own request (7 per confirmed order, 5 for the refused one)
  [PASS] The fraud check line (a virtual thread) carries the request id
  [PASS] The pricing line (CompletableFuture.supplyAsync on the pricing pool) carries the request id
  ...
  3 of 5 pass
```

### Step 3: the @Async executor that was not there

Read the thread name: `SimpleAsyncTaskExecutor-1`. `application.properties` says
`spring.task.execution.thread-name-prefix=email-`, so Boot's `@Async` executor would be called
`email-1`. It is not running.

Boot creates its `applicationTaskExecutor` only when the application has **no** `Executor` bean of
its own. `ExecutorsConfig` has two, so Boot backed off, and Spring's `@Async` fell back to a bare
`SimpleAsyncTaskExecutor`: a new platform thread per call, no limit, and no decorator. This was
already true in `start/` (look at the Task 1 table). It is the kind of change nobody notices until
something like this goes missing.

Add to `application.properties`:

```properties
# Task 3: create the @Async executor even though ExecutorsConfig defines two others.
spring.task.execution.mode=force
```

`./check 3` prints `5 of 5 pass`.

### Inspect

```bash
./demo
```

```
WHERE THE LINES CAME FROM
  part               threads (for example)      lines  with a request id
  request thread     http-nio-auto-1-exec-6       150                150
  pricing pool       pricing-2                     50                 50
  fraud check        fraud-check-6                 50                 50
  @Async email       email-1                       98                 98
  payment service    payment-service-6            100                  0

SEARCH THE LOG FOR a9907654655b4039 (5 lines)
  ... [-auto-1-exec-39] [a9907654655b4039] c.a.observability.orders.OrderService    : Placing order 44: 2 x monitor for user-37
  ... [      pricing-4] [a9907654655b4039] c.a.observability.orders.PricingService  : Priced 2 x monitor at 378.00
  ... [ fraud-check-44] [a9907654655b4039] c.a.observability.orders.FraudCheck      : Fraud check passed for user-37 (378.00)
  ... [-auto-1-exec-39] [a9907654655b4039] c.a.observability.payment.PaymentClient  : Charging 378.00 for order 44
  ... [-auto-1-exec-39] [a9907654655b4039] c.a.observability.orders.OrderService    : Order 44 failed: payment declined (card_expired)

RESULT: LOST. 448 log lines, 348 carry a request id. 100 lines cannot be tied to the request that wrote them.
```

Every thread of the order service carries the id. The 100 lines left are the payment service's:
another service, another process in real life. No decorator reaches into it. The id has to travel
with the HTTP call, which is Task 4.

- **A virtual thread is never reused.** It still needs the decorator: it starts with an empty MDC,
  like any new thread. It cannot leak an id to the next task, but it cannot inherit one either.
- **`supplyAsync(supplier)` without an executor** runs on `ForkJoinPool.commonPool()`. No Spring
  executor, no decorator, no id. Always pass the executor.

### How to say it in an interview

> "The MDC is a ThreadLocal, so it stays behind when work moves to another thread: @Async,
> CompletableFuture on an executor, virtual threads. I fix that with a TaskDecorator that copies the
> submitter's MDC into the task and restores the worker's afterwards. Boot applies TaskDecorator
> beans to the executors it builds, so I build my executors with Boot's ThreadPoolTaskExecutorBuilder
> and SimpleAsyncTaskExecutorBuilder rather than Executors.newFixedThreadPool. And one trap: as soon
> as you define your own Executor bean, Boot stops creating its @Async executor, and @Async silently
> runs on a SimpleAsyncTaskExecutor with no decorator. spring.task.execution.mode=force brings it
> back."

---

## Task 4: Follow the Request into the Payment Service

Three changes, one at a time, with `./check 4` after each.

### Step 1: switch tracing back on, for every request

In `application.properties`, delete the three lines about tracing export (the comment, the `TODO`
and `management.tracing.export.enabled=false`) and add:

```properties
# Task 4: trace every request (the default is 0.1, one in ten).
management.tracing.sampling.probability=1.0
```

**Sampling** decides which requests are recorded as a trace. Boot's default, 0.1, keeps one in ten,
because traces cost storage and money. The decision is made where the trace starts (Boot uses a
"parent-based" sampler) and travels with the trace, so a trace is either complete or absent. Here we
want every request. In production you would think about it.

A Boot 4 detail: the property used to be `management.tracing.enabled`. Boot 4 renamed it, and the
old name is **ignored without a word**. A Boot 3 configuration that turned tracing off with it has
tracing on after the upgrade.

`./check 4` prints `1 of 6 pass`: only `Every request is traced: 10 orders, 10 traces recorded`.
The traces are recorded (by `tracing/SpanRecorder`, which plays the part of a collector), but the
payment service still gets nothing.

### Step 2: an HTTP client that is instrumented

Open `PaymentClient`. It builds its client with `RestClient.builder()`: a plain builder that knows
nothing about observations. Boot also auto-configures a `RestClient.Builder` **bean**, with an
observation customizer on it. Every call through a client built from that bean is a client span, and
carries the W3C `traceparent` header. Replace the constructor:

```java
public PaymentClient(RestClient.Builder builder, PaymentServiceStub paymentService) {
    this.http = builder
            .baseUrl(paymentService.baseUrl())
            .requestInterceptor((request, body, execution) -> {
                String requestId = MDC.get(CorrelationIdFilter.MDC_KEY);
                if (requestId != null) {
                    request.getHeaders().set(CorrelationIdFilter.HEADER, requestId);
                }
                return execution.execute(request, body);
            })
            .build();
}
```

Imports: `com.amigoscode.observability.web.CorrelationIdFilter` and `org.slf4j.MDC`. The interceptor
passes our own request id on as well: the payment service puts both in its MDC.

(In Boot 4, `RestClient.Builder` and its auto-configuration live in their own starter,
`spring-boot-starter-restclient`. The `pom.xml` already has it.)

```
  [FAIL] The confirmation email (@Async) is a span in the trace of its request, not the root of a new trace
           [trace id of the email span]
           expected: "9b90bc1ae287a8d41a3e8fcbd2404a9e"
           but was: "9946b8e5d1a927b55e25d9b6a5197582"
  ...
  5 of 6 pass
```

### Step 3: copy the trace, not only the log fields

`NotificationService` wraps the email in an `Observation`: a timer and, with tracing, a span. That
span has a trace id of its own. `MdcTaskDecorator` copied the MDC, the request's trace id with it,
but the MDC only holds text for log lines. The **current span** lives in Micrometer's observation
context, another `ThreadLocal`. On the `@Async` thread there is no current span, so the new one
becomes the root of a new trace, and tracing writes its new ids over the copied ones.

Spring has a decorator for that: `ContextPropagatingTaskDecorator`. It takes a snapshot of every
`ThreadLocal` that Micrometer's context-propagation library knows about (the current observation
among them) and restores it on the worker. Boot 4 does not define it for you. Add to
`ExecutorsConfig`:

```java
/** Copies the current observation, and with it the current span, to the worker thread. */
@Bean
TaskDecorator contextPropagatingTaskDecorator() {
    return new ContextPropagatingTaskDecorator();
}
```

Imports: `org.springframework.core.task.TaskDecorator` and
`org.springframework.core.task.support.ContextPropagatingTaskDecorator`. Now there are two
`TaskDecorator` beans, and Boot chains them for every executor it builds. Why not use only this one?
It does not copy MDC values that tracing does not own, like `requestId`. You need both.

`./check 4` prints `6 of 6 pass`.

### Inspect

`./demo` now ends with `RESULT: OK. 448 log lines, 448 carry a request id; failing request
d37020806da34e9c has 7 lines.` Follow the failing one across the HTTP call:

```bash
./demo --scenario trace
```

```
WHAT THE PAYMENT SERVICE RECEIVED FOR ORDER 49
  traceparent:                     00-e173fe26621530743f02153daf315d5f-72d34448936c2e6f-01
  X-Request-Id:                    9dd93860ca9d4bd5

TRACE IDS IN THE LOG LINES OF ORDER 49
  order service:                   e173fe26621530743f02153daf315d5f in 5 lines
  payment service:                 e173fe26621530743f02153daf315d5f in 2 lines

THE TRACE e173fe26621530743f02153daf315d5f (2 spans recorded)
  SERVER http post /api/orders              2d819643d461e67f  +0 ms, 72 ms  status=422 outcome=CLIENT_ERROR user.id=user-37 order.id=49 uri=/api/orders
    CLIENT http post                          72d34448936c2e6f  +2 ms, 57 ms  status=402 outcome=CLIENT_ERROR uri=/payments
  (a payment-service span is not in the list: it runs in "another service" that has no recorder)

RESULT: OK. Trace e173fe26621530743f02153daf315d5f reached the payment service: 7 lines in 2 services carry it, and the trace has 2 spans.
```

Take the `traceparent` apart:

```
00-e173fe26621530743f02153daf315d5f-72d34448936c2e6f-01
|  |                                |                |
|  trace id: the whole request      parent span id   flags: 01 = sampled
version
```

The parent span id is the **client** span (`72d3...`), not the server span: the payment service's
work hangs under the call that reached it. `PaymentServiceStub` reads the header by hand, to show
what is in it; a real second Boot service with the same starter would do it by itself, and its
spans would join the same tree in the collector.

`user.id=user-37 order.id=49` on the server span: `OrderService.tagTheRequestSpan` puts them there.
One value per request is fine on a span, because a span **is** one request. Keep that in mind for
Task 6.

A confirmed order has a third span:

```bash
./inspect --request-id req-012
```

```
EVERY LOG LINE THAT CONTAINS req-012 (9 of 448 lines, 5 threads, 5 parts of the system)
  ...
  00:15:00.203  email-8             @Async email     INFO  Sending confirmation email for order 29 to user-12
  00:15:00.203  email-8             @Async email     INFO  Confirmation email for order 29 sent

TRACE c8b2d01a2c6d01ea7c1a31ceea2be6b3 (3 spans)
  SERVER http post /api/orders              b23d64b922ca3e14  +0 ms, 310 ms  status=201 outcome=SUCCESS user.id=user-12 order.id=29 uri=/api/orders
    CLIENT http post                          6e22894f835fc87f  +4 ms, 249 ms  status=201 outcome=SUCCESS uri=/payments
    INTERNAL order.confirmation-email           03330d75296d584b  +311 ms, 0 ms
```

The email span starts at +311 ms, after the server span ended at 310 ms: the answer had already gone
to the customer. That is what `@Async` means, and the trace shows it. (The 249 ms in the payment
service is the demo's gate, holding every charge until all 50 have arrived.)

**Sampling, once more.** With 0.1, nine requests in ten have no recorded trace, but still a trace id in
their log lines and in `traceparent` (flags `00`). The logs are complete; the traces are a sample.

### How to say it in an interview

> "Within one service I have the MDC; across services the context travels in the W3C traceparent
> header: a trace id, the id of the calling span, and a sampled flag. With Spring Boot 4 that is
> spring-boot-starter-opentelemetry: Micrometer Observation and Tracing with the OpenTelemetry
> bridge. It instruments incoming requests, and outgoing calls if they go through the RestClient.Builder
> that Boot configures, not one I built myself. For async work I add ContextPropagatingTaskDecorator,
> so a span on another thread stays in the trace; copying the MDC only copies the log fields. And I
> set the sampling rate on purpose: the default is 10%."

---

## Task 5: Log Lines a Machine Can Read

### Before

```bash
./demo --scenario json
```

```
THE ERROR LINE OF ORDER 6, AS THE CONSOLE PRINTED IT (67 lines)
  2026-12-11T00:15:18.192Z ERROR 10735 --- [order-service] [o-auto-1-exec-7] [672f55812dc54916] c.a.observability.orders.OrderService    : Order 6 failed: payment declined (card_expired)

  com.amigoscode.observability.payment.PaymentDeclinedException: The payment service declined the charge for order 6: card_expired
  	at com.amigoscode.observability.payment.PaymentClient.lambda$charge$1(PaymentClient.java:53) ~[classes/:na]
  	at org.springframework.web.client.StatusHandler.handle(StatusHandler.java:75) ~[spring-web-7.0.3.jar:7.0.3]
  ... 59 more lines

RESULT: TEXT. One log event, 67 lines on the console. A search for a field means a regular expression, and only the first line has a timestamp and a level.
```

One event, 67 lines. A log shipper that reads line by line stores 67 "events"; 66 of them have no
time, no level and no request id. And the request id is just text in a pattern: to find "all errors
of req-037" you write a regular expression that breaks the day someone changes the pattern.

### The change

Add to `application.properties`:

```properties
# Task 5: one JSON object per log line (also: logstash, gelf).
logging.structured.format.console=ecs
```

Boot 3.4 and later write structured logs with no extra library. Three formats are built in: `ecs`
(Elastic Common Schema), `logstash` and `gelf` (Graylog). All three pass the tests here. There is also
`logging.structured.format.file` for the log file.

`./check 5` prints `3 of 3 pass`.

### After

```
THE ERROR LINE OF ORDER 6, AS THE CONSOLE PRINTED IT (1 line)
  {"@timestamp":"2026-12-11T00:15:30.609408Z","log":{"level":"ERROR","logger":"com.amigoscode.observability.orders.OrderService"},"process":{"pid":11357,"thread":{"name":"http-nio-auto-1-exec-6"}},"s...

THE SAME LINE, FIELD BY FIELD (the fields a log tool can filter on)
  @timestamp                       2026-12-11T00:15:30.609408Z
  log.level                        ERROR
  process.thread.name              http-nio-auto-1-exec-6
  service.name                     order-service
  requestId                        f1b6c779bb724884
  traceId                          3fc07ffe5e07dbf21c0ce311c04b854a
  spanId                           b68cd709f7742262
  orderId                          6
  message                          Order 6 failed: payment declined (card_expired)
  error.type                       com.amigoscode.observability.payment.PaymentDeclinedException
  error.message                    The payment service declined the charge for order 6: card_expired

RESULT: JSON. One log event, one line, with requestId, traceId and orderId as fields, and the stack trace inside it.
```

- **Every MDC value became a field**, without listing them: `requestId` from the filter, `orderId`
  from `OrderService`, `traceId` and `spanId` from tracing.
- **The stack trace is a field** (`error.stack_trace`), inside the one line.
- **`service.name`** comes from `spring.application.name`: with ten services in one index, the first filter.
- `logging.pattern.correlation` does nothing now: there is no pattern. It is harmless to keep for
  a developer who switches JSON off locally.

The questions that are now one filter instead of a regular expression: `requestId:"req-037"`;
`log.level:ERROR AND service.name:"order-service"` over the last hour, grouped by `error.type`; every
line of one trace across all services, `traceId:"3fc0..."`. And nothing breaks when somebody
rewords a log message.

The demo shortens JSON lines to `{json} level [thread] requestId=... message`: a full line does not
fit in a terminal. That is also why many teams keep the pattern locally and JSON where a machine reads.

### How to say it in an interview

> "In production I log JSON, one event per line. Every MDC value becomes a field, so the request id
> and trace id can be filtered on exactly, and a stack trace stays inside its event instead of
> becoming sixty lines without a timestamp. Since Boot 3.4 that is one property,
> logging.structured.format.console, with ECS, Logstash or GELF built in. Grepping text works on one
> machine with one request at a time, and stops working exactly when you need it."

---

## Task 6: Count Failures Without Exploding the Metrics

### Before

```bash
./demo --scenario metrics
```

```
Answered 201 Created:              400
Answered 422:                      100
orders.failed, counted:            100
orders.failed, time series:        100
    orders.failed{endpoint=POST /api/orders, orderId=500, reason=payment_declined, userId=user-325}
    orders.failed{endpoint=POST /api/orders, orderId=225, reason=payment_declined, userId=user-150}
    orders.failed{endpoint=POST /api/orders, orderId=16, reason=payment_declined, userId=user-40}
    ... 97 more

METERS (49 names, 185 time series; the 8 with the most series)
  orders.failed                                   100  endpoint, orderId, reason, userId
  ...

RESULT: EXPLODED. 100 refused orders made 100 time series of orders.failed: one for every user and order. A metrics backend stores and bills each one.
```

A metric is not a list of events. It is a set of **time series**, one per distinct combination of
tag values, each a number over time. `endpoint` x `reason` is a handful of series, however many orders
you take. Add `orderId` and every refused order creates a new series that will never be incremented
again. Add `userId` and it is one per customer. Each series costs memory in the application (the
registry keeps every meter it has ever seen) and storage, indexing and money in the backend.
Prometheus, Datadog and the like slow down and bill by series long before anything breaks. That
is **cardinality**.

The dashboard question was "how many orders fail, where and why?". It never needed the user.

### Step 1: bounded tags

In `metrics/OrderMetrics.java`, delete the two lines:

```java
                .tag("userId", userId)
                .tag("orderId", String.valueOf(orderId))
```

Keep the method signature: callers pass the user and the order, and the method decides what is a
tag. Where did that information go? Nowhere, it was already in two better places: the `orderId` is in
the MDC of every log line (a JSON field since Task 5), and the user and the order are on the request's span (Task 4).

`./check 6` prints `3 of 4 pass`. The one left:
`Metrics: the application's registry keeps at most 10 values of the reason tag on orders.failed (a MeterFilter)`.

### Step 2: a safety net

The next person can add an unbounded tag just as easily. Micrometer's `MeterFilter` can cap it.
Replace `metrics/MetricsConfig.java`:

```java
package com.amigoscode.observability.metrics;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MetricsConfig {

    @Bean
    MeterFilter ordersFailedReasonGuard() {
        return MeterFilter.maximumAllowableTags(OrderMetrics.FAILED, "reason", 10, MeterFilter.deny());
    }
}
```

Boot applies every `MeterFilter` bean to the registry it creates. After 10 distinct values of
`reason` on `orders.failed`, the filter hands every new value to `MeterFilter.deny()`: the meter is
not registered, and the increment goes nowhere. `MeterFilterGuardIT` plays the bug: a `reason` that
contains the order number, 1,000 times. It runs in a Spring context of its own, because it fills the
filter's memory with junk values.

It is a safety net, not a design. It drops data silently once it trips. Bounded tags are the fix;
the filter makes sure a mistake costs ten series instead of a million.

`./check` now passes all 29 checks.

### Inspect

```bash
./demo --scenario metrics
```

```
orders.failed, counted:            100
orders.failed, time series:        1
    orders.failed{endpoint=POST /api/orders, reason=payment_declined}

METERS (58 names, 104 time series; the 8 with the most series)
  name                                         series  tag keys
  jvm.memory.committed                              8  area, id
  ...
  logback.events                                    5  level
  ...
  orders.failed                                     1  endpoint, reason

RESULT: OK. 100 refused orders, 1 time series of orders.failed (endpoint and reason). Which user and which order is in the logs and the traces.
```

The same count, 100. The busiest meters now are the JVM's own, with tags like `area` and `level`
that have a few fixed values. `http.server.requests` has a `uri` tag, and Spring fills it with the
**template** of the endpoint (`/api/orders/{id}`, never `/api/orders/42`) for the same reason.

Micrometer's Observation API makes the split explicit. `NotificationService` uses
`lowCardinalityKeyValue("channel", "email")`: that becomes a tag on the timer **and** on the span.
`OrderService.tagTheRequestSpan` uses `highCardinalityKeyValue("user.id", ...)`: that goes on the span
only, never into a metric.

### How to say it in an interview

> "Every distinct combination of tag values is a time series, and the backend stores and bills each
> one. So metric tags must have a small, fixed set of values: endpoint, status, reason. Never a user
> id, an order id, a request id or a raw URL. That data goes in the logs and on the span, where one
> value per request is normal. Micrometer even has the words for it: low and high cardinality key
> values. As a safety net I can add MeterFilter.maximumAllowableTags, which caps the number of values
> of a tag, but that drops data once it trips, so it does not replace bounded tags."

---

## Task 7: Logs, Metrics and Traces

### Steps 1 to 3: before and after

Run `./demo` and `./inspect` in `start/` and in `solution/` side by side. Every `RESULT` line of
`start/` has one cause:

| `RESULT` in `start/` | Cause | Task |
|---|---|---|
| 0 carry a request id | `CorrelationIdFilter` did nothing; nothing printed the MDC | 2 |
| lines on other threads had no id | plain executors; Boot's `@Async` executor switched off by our own `Executor` beans | 3 |
| no `traceparent` | `RestClient.builder()`; tracing export off; sampling 0.1 | 4 |
| 67 lines for one event | text pattern | 5 |
| 100 series | `userId` and `orderId` tags | 6 |

### Step 4: which one first

| Question | Reach for | Why |
|---|---|---|
| "Are orders failing more than usual?" | **Metrics** | cheap, aggregated, kept for months; what alerts and dashboards are made of. Cannot tell you which order |
| "Which call makes checkout slow?" | **Traces** | the path of one request through the services, with the time of every step. Usually sampled |
| "Why did req-037 fail?" | **Logs** | the details, as the code wrote them, filtered by `requestId` or `traceId`. The most expensive per byte |

They are not three separate worlds: they share ids. A trace id is in every log line, so a slow trace
leads straight to its logs. Some backends attach example trace ids to metrics (exemplars), so a
spike on a graph leads to a trace.

### Step 5: 03:00, the alert fires

1. **Metric:** the alert on `orders.failed` per minute fires. The dashboard shows
   `reason=payment_declined` climbing, on one endpoint. That is the size and the shape of the
   problem, in seconds, without reading a single log line.
2. **Trace:** in the tracing UI, failed traces of `POST /api/orders` from the last 15 minutes. One
   shows the client span to the payment service returning 402 in 3 seconds instead of 50 ms.
3. **Logs:** filter on that trace's `traceId` (or the `requestId` a customer quoted): every line of
   that request, from every thread and both services, in order. The payment service's `WARN` says
   why.

### How to say it in an interview

> "I start from the metrics: they tell me something is wrong and how big it is, because they are
> cheap enough to keep for everything. Then a trace of a failed request shows me which service and
> which call. Then I filter the logs on that trace id, or on the request id the customer gave me, and
> I see every line of that one request across threads and services, as JSON. That only works if it
> was built in beforehand: a correlation id in the MDC, carried to every thread and every downstream
> call, structured logs, and metrics with bounded tags."

---

## Clean up

Nothing is running when a tool ends: no containers, no ports left open. To free the disk space of the
build, delete `start/target` and `solution/target`.
