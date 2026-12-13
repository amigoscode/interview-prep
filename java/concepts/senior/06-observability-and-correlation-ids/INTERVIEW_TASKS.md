# Interview Tasks — Observability and Correlation Ids

> **In `start/`, `./check` FAILS on purpose: 7 of 29 checks pass.** Tasks 2 to 6 turn the other 22
> green. Tasks 1 and 7 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order: each one builds on the one before (Task 5 expects the trace id from Task 4,
for example). Every fix ends with an **Inspect** part. A green test tells you the fix works, the
inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change
`PaymentServiceStub`, `SpanRecorder` or anything in `demo/`. Keep the signature of
`OrderMetrics.failed`.

---

## Task 1: See It Break (15 min)

**Story:** *Friday, 17:40. A customer calls: their order failed, they have the time it happened and
nothing else. Fifty orders were placed that minute. You have the logs. Before you change anything,
find out how much the logs can tell you.*

**Steps:**
1. `./demo`. Read the 16 lines around the error. Which of them belong to the failed order? How do
   you know?
2. Read "WHERE THE LINES CAME FROM". How many kinds of threads write lines for one order? Which of
   them are not the request's own thread?
3. `./demo --requests 5`. Is it easier? Would it be easier in production?
4. `./inspect`. It sends the orders with `X-Request-Id: req-001` to `req-050`. Did the id reach any
   log line? Did it come back in the answer? Searching for the order number instead: which lines of
   the order does that miss?
5. `./demo --scenario trace`. What did the payment service receive? The order service has a trace id
   in its MDC on the request thread: in how many of the order's lines, and why not in the others?
6. Open `OrderService.place`. Follow one order through the threads it uses.
7. `./check 1`, and read `MdcFactsTest`. What is the MDC, and what does the second test tell you
   about thread pools?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the MDC)
- [ ] You can name the five places one order writes log lines from, and say which threads they run on
- [ ] You can explain why searching for the order number finds some of the order's lines and not others
- [ ] You can say what the MDC is, in one sentence, and why it is per thread
- [ ] You can explain what goes wrong when a pool thread keeps an MDC value nobody removed

**Hints:**
- MDC: Mapped Diagnostic Context. A `Map<String, String>` that SLF4J keeps per thread, and that the
  log pattern or the JSON format can print with every line
- Tomcat serves each request on a thread from a pool, and gives the same thread to the next request

---

## Task 2: Give Every Request an Id (20 min)

**Story:** *Every request gets an id. A gateway in front of the service may already send one in
`X-Request-Id`: keep it. If not, make one. Every log line written for the request shows it, and the
caller gets it back, so a customer can quote it in a ticket. Change `CorrelationIdFilter` and
`application.properties`.*

**Acceptance Criteria** (`./check 2`)
- [ ] No `X-Request-Id`: a new id, in the response header and in the MDC while the request runs
      — `CorrelationIdFilterTest.generatesAnId`
- [ ] `X-Request-Id: checkout-7f3a` is kept — `CorrelationIdFilterTest.keepsTheCallersId`
- [ ] When the request ends, also with an exception, the id leaves the MDC, and the next request on
      the same thread gets its own — `CorrelationIdFilterTest.doesNotLeakToTheNextRequest`
- [ ] An id with a line break in it is replaced by a new one — `CorrelationIdFilterTest.doesNotTrustAnUnsafeId`
- [ ] Every line on the request thread carries the id — `CorrelationIdIT.requestThreadLinesCarryTheId`
- [ ] The console line shows the id — `CorrelationIdIT.theConsoleShowsTheId`
- [ ] `./demo`: the request-thread lines carry an id

**Hints:**
- `OncePerRequestFilter`, `MDC.put`, and `finally`
- Set the response header before calling the chain. Why not after?
- Boot inserts `logging.pattern.correlation` into its default console pattern. `%X{key:-}` prints
  an MDC value, or nothing
- What could a caller put in a header that you would not want in your log file?

**Inspect:**
1. `./demo`. How many lines carry an id now? Which parts of the system still have none?
2. Search the output for the failing request's id. Which lines of that order are missing?
3. `./inspect`. Does `req-037` come back in the answer? In how many lines is it?
4. What would happen without the `finally`? Which test proves it cannot happen?

---

## Task 3: Keep the Id Across Threads (25 min)

**Story:** *The id is on the request thread and nowhere else. The price is worked out on a thread
pool, the fraud check on a virtual thread, and the confirmation email is `@Async`. Make all three
carry the id of the request that started them. Change `MdcTaskDecorator`, `ExecutorsConfig` and
`application.properties`.*

**Acceptance Criteria** (`./check 3`)
- [ ] The pricing line (`CompletableFuture.supplyAsync` on the pricing pool) carries the id
      — `AsyncContextIT.pricingPool`
- [ ] The fraud check line (a virtual thread) carries the id — `AsyncContextIT.virtualThread`
- [ ] The confirmation email lines (`@Async`) carry the id, on threads named `email-`
      — `AsyncContextIT.asyncMethod`
- [ ] A pool thread does not keep a request's id after the task — `AsyncContextIT.poolThreadsForget`
      (already passing: keep it that way)
- [ ] 50 orders at the same moment: every line of the order service carries the id of its own
      request — `AsyncContextIT.fiftyRequestsFiftyStories`

**Hints:**
- A `TaskDecorator` runs `decorate` on the thread that submits the task, and the `Runnable` it
  returns on the thread that runs it
- Boot applies every `TaskDecorator` bean to the executors it builds. Which executors in this
  project does Boot build?
- `spring.task.execution.thread-name-prefix=email-` is set. Look at the thread name of the email
  lines. Why is it not `email-1`? (Boot's `TaskExecutionAutoConfiguration` has a property for this.)

**Inspect:**
1. `./demo`. Which part still has no id, and why can no `TaskDecorator` fix it?
2. `MdcTaskDecorator` puts the worker's own MDC back after the task. What would
   `AsyncContextIT.poolThreadsForget` catch if it did not?
3. A virtual thread is never reused. Does it still need the decorator? Why?
4. `CompletableFuture.supplyAsync(supplier)` without an executor: which thread runs it, and does the
   decorator apply?

---

## Task 4: Follow the Request into the Payment Service (25 min)

**Story:** *The payment service's lines are still anonymous, and nobody can see where the time goes
inside one request. Switch tracing back on, trace every request, and make the trace and the request
id cross the HTTP call. A span started on another thread must stay in the request's trace. Change
`application.properties`, `PaymentClient` and `ExecutorsConfig`.*

**Acceptance Criteria** (`./check 4`)
- [ ] The payment service receives a W3C `traceparent` header
      — `TracingIT.traceparentReachesThePaymentService`
- [ ] Its lines carry the same trace id as the order service's lines
      — `TracingIT.bothServicesLogTheSameTraceId`
- [ ] It receives the request's `X-Request-Id` — `TracingIT.requestIdReachesThePaymentService`
- [ ] 10 orders, 10 traces recorded — `TracingIT.everyRequestIsTraced`
- [ ] The server span of `POST /api/orders` has the client span to the payment service as its child
      — `TracingIT.oneTraceTree`
- [ ] The `@Async` email span is in the request's trace — `TracingIT.asyncWorkStaysInTheTrace`
- [ ] `./demo` prints `RESULT: OK`, and so does `./demo --scenario trace`

**Hints:**
- `management.tracing.export.enabled`, `management.tracing.sampling.probability`. What is the
  default probability?
- `RestClient.builder()` and the `RestClient.Builder` bean Boot gives you are not the same thing
- Spring has a `TaskDecorator` that uses Micrometer's context-propagation library. Boot 4 does not
  define it for you
- `request.getHeaders().set(...)` in a `requestInterceptor`

**Inspect:**
1. `./demo --scenario trace`. Take the `traceparent` apart: version, trace id, parent span id,
   flags. Which span is the "parent span id"?
2. `./inspect` and `./inspect --request-id req-012`. Compare the two trace trees. Why does the email
   span start after the server span has ended?
3. Why are `user.id` and `order.id` fine on a span? (Task 6 comes back to this.)
4. Before your last change in this task, the email span had a trace id of its own, although
   `MdcTaskDecorator` had copied the request's trace id to the email thread. What did it not copy?
5. With a sampling probability of 0.1 in production, which requests have a trace? Which still have
   a trace id in their log lines?

---

## Task 5: Log Lines a Machine Can Read (10 min)

**Story:** *The logs go to Elasticsearch. Today a stack trace arrives as 67 separate "log lines",
and finding all errors of one order means a regular expression. Switch the console to JSON.*

**Acceptance Criteria** (`./check 5`)
- [ ] Every console line of an order is one JSON object — `StructuredLoggingIT.everyLineIsJson`
- [ ] The line of a failed order has `traceId`, `requestId` and `orderId` as fields
      — `StructuredLoggingIT.theFailureHasItsFields`
- [ ] A stack trace stays inside its line — `StructuredLoggingIT.theStackTraceIsInsideTheLine`
- [ ] `./demo --scenario json` prints `RESULT: JSON`

**Hints:**
- Run `./demo --scenario json` before you change anything
- Boot 3.4 and later can write JSON logs without any extra library. Three formats are built in

**Inspect:**
1. `./demo --scenario json`, before and after. Count the lines. Which line had the request id
   before, and which lines did not?
2. Where did the MDC values end up in the JSON? Did you have to list them?
3. What is `logging.pattern.correlation` doing now?
4. Name two queries that are easy on the JSON and painful on the text.

---

## Task 6: Count Failures Without Exploding the Metrics (20 min)

**Story:** *The operations team wants a dashboard and an alert: failed orders per minute. Someone
tagged the counter with the user and the order "so we can see who is affected". The metrics bill
tripled and the dashboard takes 40 seconds to load. Fix `OrderMetrics`, and add a safety net in
`MetricsConfig`.*

**Acceptance Criteria** (`./check 6`)
- [ ] 1,000 failed orders from 1,000 users make at most 2 time series of `orders.failed`
      — `OrderMetricsTest.boundedSeries`
- [ ] Failures are still counted per endpoint and reason — `OrderMetricsTest.stillCountedPerEndpointAndReason`
      (already passing: keep it that way)
- [ ] 20 refused orders through HTTP: 1 time series, counting 20 — `OrderMetricsIT.oneSeriesInTheApplication`
- [ ] The registry keeps at most 10 values of `reason` on `orders.failed`
      — `MeterFilterGuardIT.aGuardAgainstUnboundedTags`
- [ ] `./demo --scenario metrics` prints `RESULT: OK`
- [ ] `./check` prints 29 passes and no failures

**Hints:**
- Run `./demo --scenario metrics` first. Every distinct combination of tag values is a time series
- The user and the order are not lost: where are they already?
- `MeterFilter.maximumAllowableTags`. Boot applies every `MeterFilter` bean to its registry

**Inspect:**
1. `./demo --scenario metrics`, before and after. How many time series per refused order before?
2. `./inspect`. Which meters have the most series now? Are their tags bounded?
3. `http.server.requests` has a `uri` tag. For an endpoint like `GET /api/orders/{id}`, Spring puts
   the template in it, not `/api/orders/42`. Why?
4. What happens to a counter when the filter denies it? Is that a good failure mode?

---

## Task 7: Logs, Metrics and Traces (15 min)

**Story:** *"A request failed in production. How do you find out what happened?" Collect the
evidence, then answer it.*

**Steps:**
1. `./demo` in `start/`, then in your `start/` (or in `solution/`). Read the two `RESULT` lines.
2. `./inspect` in both. For each section, say which task changed it.
3. For each `RESULT` line in `start/`, name the line of code or the property that caused it.
4. Three questions from an incident. Which of logs, metrics and traces answers each first?
   "Are orders failing more than usual?", "Why did req-037 fail?", "Which call makes checkout slow?"
5. The alert fires at 03:00. Walk through the next ten minutes: which tool, which query, in order.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain the difference between a request id and a trace id, and when you want both
- [ ] You can say what each of logs, metrics and traces is good at, and what it costs
- [ ] You can explain cardinality and give an example of a good and a bad tag
- [ ] You can describe the path from an alert to the log lines of one failed request

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is a correlation id? (An id that every log line of one request carries, on every thread and
  in every service, so you can filter the logs down to that request. It comes from the caller, a
  gateway for example, in a header such as `X-Request-Id`, or is generated at the edge. It goes back
  to the caller in the response, so a customer or another team can quote it.)
- What is the MDC? (Mapped Diagnostic Context: a per-thread `Map<String, String>` in SLF4J, backed by
  a `ThreadLocal`. Values you put in it are printed with every log line on that thread, by the log
  pattern (`%X{requestId}`) or as fields in JSON logs.)
- Why remove the value in `finally`? (Tomcat reuses threads. Without it, the next request on the same
  thread logs with the previous request's id, which is worse than no id: it sends you to the wrong
  request. `finally` also covers the request that throws.)
- Why does `@Async` lose the id? (The MDC is a `ThreadLocal`, and the task runs on another thread.
  A `TaskDecorator` copies the MDC from the submitting thread into the task, and restores the
  worker's own afterwards. Boot applies `TaskDecorator` beans to the executors it builds, but not to
  `Executors.newFixedThreadPool(...)` or a hand-made virtual-thread executor.)
- What is the catch with defining your own executor beans in Boot? (Boot backs off: it no longer
  creates `applicationTaskExecutor`, and `@Async` quietly falls back to a `SimpleAsyncTaskExecutor`
  with no decorator and no thread name prefix. `spring.task.execution.mode=force` makes Boot create
  it anyway.)
- Is copying the MDC enough when you have tracing? (No. It copies the trace id into the log lines,
  but not the current span. A span started on the other thread becomes the root of a new trace.
  `ContextPropagatingTaskDecorator` copies the observation through Micrometer's context-propagation
  library. In this project both run, chained by Boot.)
- How does a trace cross from one service to another? (The client adds a W3C `traceparent` header:
  `00-<trace id>-<parent span id>-<flags>`. The server reads it and continues the same trace. In
  Spring that works when the call goes through an instrumented client: the `RestClient.Builder`,
  `RestTemplateBuilder` or `WebClient.Builder` bean that Boot configures, not `RestClient.builder()`.)
- What is sampling? (Recording only a share of the traces to keep the cost down. Boot's default is
  0.1. The decision is made at the first service and travels in the `traceparent` flags, so a trace
  is complete or absent, never half. Unsampled requests still have a trace id in their log lines.)
- Request id or trace id? (A trace id comes free with tracing, is in every span, and crosses
  services by itself. A request id is yours: you can accept it from a gateway, return it to a
  customer, and it works even where tracing is off. Many teams log both, or return the trace id in a
  response header and use it as the correlation id.)
- Why JSON logs? (One event is one line, including its stack trace. Every MDC value is a field: a log
  tool can filter `requestId: "req-037" AND log.level: ERROR` without a regular expression, and
  nothing breaks when someone changes the wording of a message. Boot 3.4+ does it with one property:
  `logging.structured.format.console=ecs`, `logstash` or `gelf`.)
- What is metric cardinality? (The number of distinct time series a metric has: one per combination
  of tag values. `endpoint` x `reason` is a handful. Add `userId` and it is one per user. Every series
  costs memory in the application and storage, indexing and money in the backend. Prometheus and
  most hosted backends slow down or bill heavily long before they fall over.)
- Where does high-cardinality data go, then? (In logs and on spans. A span is one request, so
  `user.id` or `order.id` on it costs nothing extra. Micrometer's Observation API makes the split
  explicit: `lowCardinalityKeyValue` becomes a metric tag and a span tag, `highCardinalityKeyValue`
  only a span tag.)
- What does `MeterFilter.maximumAllowableTags` do? (After a set number of distinct values for one tag
  of one meter, it applies another filter to new values, usually `deny()`. It is a safety net, not a
  design: data is dropped silently once it trips, so you still need bounded tags.)
- Logs, metrics or traces? (Metrics to know that something is wrong and how much: cheap, aggregated,
  good for alerts and dashboards. Traces to see where one request went and where its time went.
  Logs for the details of what happened, filtered by request id or trace id. The usual path is an
  alert from a metric, a slow or failed trace, then the logs of that trace.)

## Tips for Interviewers

- Ask the opening question before showing any code. A junior says "I look at the logs". Ask "which
  lines?", then run `./demo` and let them try.
- In Task 2, watch for `MDC.clear()` in `finally`. It passes, and it also wipes values other code
  put in the MDC, such as the trace id and span id that tracing manages. Ask what else lives there,
  and who owns it.
- In Task 3, most candidates write the decorator and stop. Ask them to run `./check 3` and read the
  thread name of the email line. Few know that their own `Executor` bean switched off Boot's.
- In Task 4, ask why the trace id was already in the MDC on the request thread in `start/`, while
  nothing reached the payment service. It separates "I added a dependency" from "I know how it works".
- Ask what happens to a trace when one service in the middle uses a hand-made HTTP client. (The
  trace breaks there: the next service starts a new one.)
- In Task 6, ask the candidate to estimate the number of time series for `orders.failed` with
  `userId` in a shop with a million customers, then what the backend does with that.
- For senior candidates: ask how they would make the request id reach a Kafka consumer, and a
  scheduled job that has no request at all.
