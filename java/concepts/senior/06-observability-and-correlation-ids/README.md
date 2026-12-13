# Observability — Correlation Ids, Traces, Structured Logs and Metrics

> **In `start/`, `./check` FAILS on purpose: 7 of 29 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 6 turn the other 22 green.

An order API takes 50 orders at the same moment. One of them fails. The log has 448 lines from five
kinds of threads and two services, all mixed together, and not one of them says which request it
belongs to. Support has a customer on the phone. Which lines are about their order?

The interview question is: **"A request failed in production. How do you find out what happened?"**
The answer has three parts, and this project makes you build each one and watch it work:

- **Logs** that you can filter down to one request: a correlation id in every line, on every thread,
  in every service, written as JSON so a machine can search it.
- **A trace** that shows the request's path through the services, and where the time went.
- **Metrics** that tell you something is wrong before a customer calls, without one time series per
  user.

It answers the questions that come up in senior interviews:

- "What is a correlation id, and how do you add one in Spring?"
- "What is the MDC? Why does it lose the id on `@Async`, `CompletableFuture` and virtual threads?"
- "How does a trace id get from one service to the next?"
- "Why structured (JSON) logs?"
- "What is metric cardinality, and how do you blow up Prometheus by accident?"
- "Logs, metrics and traces: when do you reach for which?"

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC on Tomcat)
- **Micrometer Observation, Tracing and metrics**, with the OpenTelemetry bridge
  (`spring-boot-starter-opentelemetry`, new in Boot 4)
- Boot's built-in **structured logging** (`logging.structured.format.console`)
- JUnit 5, AssertJ, Awaitility, Logback's `ListAppender`
- No database. The "payment service" is a small JDK `HttpServer` in the same JVM

## What you need

- JDK 25

That is all. **Docker is not needed** for this project: there is no database, no collector and no
`compose.yaml`. Spans are kept in memory instead of being sent to Jaeger, Zipkin or Tempo, and the
"other service" runs in the same JVM on a random port.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
./demo                    # 50 orders, one fails: find its lines
./check                   # 7 of 29 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

## The three tools

### `./demo` — see what happens

Starts the real application and the payment service, sends orders at the same moment, and prints
what the logs, the traces and the metrics make of it. It ends with a `RESULT:` line. While it runs
it takes the place of the console: every log line is recorded exactly as the console would have
printed it (the log pattern, or JSON), and then counted.

```
./demo                                  50 orders, the 37th fails (scenario: orders)
./demo --scenario trace                 one scenario per task, see the list below
./demo --requests 5                     how many orders to send at the same moment
./demo --help
```

| Scenario | What it shows | Tasks |
|---|---|---|
| `orders` | 448 interleaved log lines, and how many of them carry a request id | 1, 2, 3 |
| `trace` | the failing order in the payment service: `traceparent`, trace ids, the trace tree | 4 |
| `json` | the error line of a failed order, exactly as the console prints it | 5 |
| `metrics` | 500 orders, 100 refused: how many time series of `orders.failed` | 6 |

### `./inspect` — one request, everything about it

Sends 50 orders with `X-Request-Id` `req-001` to `req-050` (as a gateway in front of the service
would), then looks at **one** request the way you would after a support ticket:

1. every log line that contains its id, on every thread and in both services;
2. what the payment service received: the `traceparent` and `X-Request-Id` headers;
3. its trace, as a tree of spans;
4. every meter name with its number of time series.

`./inspect` looks at `req-037`, the one that fails. `./inspect --request-id req-012` looks at
another.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way (`*Test` are unit tests in plain Java,
`*IT` are integration tests that start the application).

The tests are the acceptance criteria. **Never edit, delete or disable a test.** They capture every
log line with a Logback `ListAppender` and check its MDC, and they read what the console would print
through the console's own encoder. That is why there is no `logback-test.xml`: it would replace the
log configuration the tests are checking.

## The code

```
start/src/main/java/com/amigoscode/observability/
├── orders/      OrderService: one order, five threads (request, pricing pool, virtual thread,
│                payment service, @Async). OrderController, PricingService, FraudCheck,
│                NotificationService (@Async)
├── web/         CorrelationIdFilter: does nothing yet (Task 2)
├── async/       MdcTaskDecorator, ExecutorsConfig: the threads lose the id (Task 3)
├── payment/     PaymentClient: the call to the payment service (Task 4)
│                PaymentServiceStub: "the payment service". Nothing to change here
├── tracing/     SpanRecorder: keeps finished spans in memory, in place of a collector. Nothing to change
├── metrics/     OrderMetrics, MetricsConfig: the cardinality trap (Task 6)
└── demo/        the demo and inspect tools. Nothing to change here
```

`src/main/resources/application.properties` changes in Tasks 2 to 5. Every class to change has a
`TODO Task N` comment.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: 448 lines, which ones are about the failed order? | you answer questions (`./check 1` passes: it documents the MDC) |
| 2 | Give every request an id: a filter, the MDC, the log pattern, the response header | `./check 2` |
| 3 | Keep the id across threads: `@Async`, a pool, a virtual thread | `./check 3` |
| 4 | Follow the request into the payment service: `traceparent`, one trace | `./check 4` |
| 5 | Log lines a machine can read: JSON | `./check 5` |
| 6 | Count failures without exploding the metrics | `./check 6` |
| 7 | Logs, metrics and traces: when to reach for which | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 29 of 29.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the fixes</summary>

| Where | Problem | Fix | Task |
|---|---|---|---|
| `CorrelationIdFilter` | nothing ties a log line to its request | read `X-Request-Id` or generate one, `MDC.put`, return it in the response header, `MDC.remove` in `finally` | 2 |
| `application.properties` | the MDC is not printed | `logging.pattern.correlation=[%X{requestId:-}]\u0020` | 2 |
| `MdcTaskDecorator` | the MDC is a `ThreadLocal`: other threads start without it | copy the submitter's MDC into the worker, put the worker's back after | 3 |
| `ExecutorsConfig` | plain `Executors.newFixedThreadPool` and `newThreadPerTaskExecutor` take no decorator | build them with Boot's `ThreadPoolTaskExecutorBuilder` and `SimpleAsyncTaskExecutorBuilder` | 3 |
| `application.properties` | with your own `Executor` beans, Boot backs off and `@Async` runs on a bare `SimpleAsyncTaskExecutor` | `spring.task.execution.mode=force` | 3 |
| `application.properties` | tracing export off, and 1 request in 10 sampled | remove `management.tracing.export.enabled=false`, `management.tracing.sampling.probability=1.0` | 4 |
| `PaymentClient` | `RestClient.builder()` has no observation: no span, no `traceparent` | inject Boot's `RestClient.Builder`, and pass `X-Request-Id` on with an interceptor | 4 |
| `ExecutorsConfig` | copying the MDC does not copy the trace context | a `ContextPropagatingTaskDecorator` bean | 4 |
| `application.properties` | a stack trace is 67 lines, and fields are text | `logging.structured.format.console=ecs` | 5 |
| `OrderMetrics` | `userId` and `orderId` tags: one time series per order | tag with `endpoint` and `reason` only | 6 |
| `MetricsConfig` | nothing stops the next unbounded tag | `MeterFilter.maximumAllowableTags(...)` | 6 |

**The rule of thumb.** Logs answer "what happened to this request?", traces answer "where did it
go and where did the time go?", metrics answer "is something wrong, and how much?". A value with
one entry per request (a user, an order, a request id) belongs in a log line or on a span, never in
a metric tag.

</details>
