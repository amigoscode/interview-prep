# Interview Tasks — Timeouts, Retries and Circuit Breakers

> **In `start/`, `./check` FAILS on purpose: 7 of 29 checks pass.** Tasks 2 to 6 turn the other 22
> green. Task 1 and Task 7 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order: each one builds on the one before. Every fix ends with an inspection: a green
test tells you the fix works, the inspection tells you **why**, and the why is what an interviewer
asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change
`server.tomcat.threads.max`, `FakeProvider` or anything in `demo/` and `threads/`.

---

## Task 1: See It Break — No Timeouts (15 min)

**Story:** *At 14:02 the provider stopped answering. Not errors: silence. By 14:03 the checkout
service had stopped answering too, the load balancer's health checks failed, and it took the
instance out. The provider broke, and we went down with it. Reproduce it before you change
anything.*

**Steps:**
1. `./demo`. How many requests were answered while the provider hung? What did
   `/actuator/health` do? `/api/catalogue` needs nothing from the provider: did it answer?
2. Read the thread dump in the output. How many Tomcat threads are there, what state are they in,
   and what are they waiting for?
3. `./demo --requests 5`. Fewer requests than Tomcat has threads. What changes, and why is this
   still not safe?
4. `./inspect`. Look at SETTINGS: what are the connect and read timeouts? Look at THREADS: what
   does `RUNNABLE` mean for a thread that is waiting for the network?
5. Open `PricingClient` and `application.properties`. Where would a timeout be set? What is the
   default?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the cause)
- [ ] You can explain why a slow provider takes down endpoints that never call it
- [ ] You can say what Spring Boot's default connect and read timeouts are
- [ ] You can explain why a thread dump shows the stuck threads as `RUNNABLE`
- [ ] `NoTimeoutTest` and `ThreadPoolIT` pass

**Hints:**
- `/actuator/health` is an HTTP endpoint like any other. Which threads serve it?
- `HttpClientSettings.defaults()` in Spring Boot 4

---

## Task 2: Timeouts, and a Clear 503 or 504 (20 min)

**Story:** *Never wait for ever. A call to the provider must give up after a sensible time, and our
caller must be told clearly what happened: not a 500, which says the checkout service has a bug.*

**Acceptance Criteria** (`./check 2`)
- [ ] The provider stops answering: `PricingClient.price` fails with a `ProviderTimeoutException`
      — `TimeoutIT.theClientGivesUp`
- [ ] The provider stops answering: `GET /api/prices/sku-1` answers **504** with code
      `PROVIDER_TIMEOUT` — `TimeoutIT.aHungProviderIsA504`
- [ ] The provider answers 503: `GET /api/prices/sku-1` answers **503** with code
      `PROVIDER_UNAVAILABLE` — `TimeoutIT.aFailingProviderIsA503`
- [ ] The provider hangs and 20 customers ask at once: all 20 get a 503 or 504, and
      `/actuator/health` still answers 200 — `TimeoutIT.theServiceStaysUp`
- [ ] `./demo` prints `RESULT: OK`

**Hints:**
- Spring Boot 4 configures the `RestClient.Builder` it gives you from `spring.http.clients.*`.
  Careful: the Boot 3 names (`spring.http.client.*`, no "s") are only marked deprecated, and on
  Boot 4.0.2 they do nothing at all. Check with `./inspect`
- Two timeouts, two jobs: opening the connection, and waiting for the answer. Hundreds of
  milliseconds, not seconds
- `ProviderErrors.translate(...)` is already written. A provider 4xx is our bad request: 502
- Do the timeout first and run `./demo`. Read the RESULT line before you write the mapping

**Then inspect** (no tests: you answer)
1. `./demo` again. Where did the 10 stuck threads go? What does the provider say about the calls it
   is still holding?
2. `./inspect`: compare SETTINGS and THREADS with Task 1.
3. Why 504 for a timeout and 503 for a 5xx? Why not pass the provider's status straight through?

---

## Task 3: Retries That Do Not Make It Worse (30 min)

**Story:** *Someone added retries "for resilience". Three times, in three places. The payment
provider had a bad minute, and the provider's on-call engineer is asking why one checkout sent them
27 requests, why a declined card was sent 27 times, and why a customer was charged twice.*

**Steps first:** `./demo --scenario retry-storm`, `./demo --scenario declined` and
`./demo --scenario double-charge`. Then find the three retry layers. `./inspect` shows two of them.

**Acceptance Criteria** (`./check 3`)
- [ ] The payment provider answers 500: one checkout sends exactly **3** payment calls, not 27
      — `RetryIT.threeCallsNotTwentySeven`
- [ ] A declined card (402) is sent exactly once — `RetryIT.aFourHundredIsNotRetried`
- [ ] The provider takes the payment, then answers 503: the customer is charged exactly once
      — `RetryIT.chargedOnce`
- [ ] Every payment call carries an `Idempotency-Key`, and the retry carries the same one
      — `RetryIT.theRetryCarriesTheSameKey`
- [ ] A price lookup (a GET) that gets 503 twice is tried a third time and answers 200
      — `RetryIT.anIdempotentGetIsRetried`
- [ ] `PricingClient.price` and `PaymentClient.charge` use Spring's `@Retryable`: only
      `ProviderTimeoutException` and `ProviderUnavailableException`, at most 3 attempts, a delay
      that grows, and jitter — `RetryPolicyTest.retriesBackOffWithJitter`
- [ ] Task 2 is still green

**Hints:**
- Retries multiply. Keep one layer: the one closest to the call, which knows whether the call is
  safe to repeat
- `@Retryable` and `@EnableResilientMethods` are in Spring Framework 7
  (`org.springframework.resilience.annotation`). Look at `includes`, `maxRetries`, `delay`,
  `multiplier` and `jitter`. `maxRetries` does not count the first attempt
- The provider honours an `Idempotency-Key` header: a repeat gets the payment it already took
- Where must the key be created so that every attempt sends the same one?

**Then inspect**
1. Run the three demos again. Read the `+ms` column of the provider's log: what are the gaps between
   attempts, and why are they not exactly 50 and 100 ms?
2. `./demo`. A hung provider now costs a price lookup how long, worst case? Count it.
3. Why is a timeout on a GET safe to retry, and a timeout on a POST without a key not?

---

## Task 4: A Circuit Breaker (25 min)

**Story:** *The pricing provider was down for 10 minutes. We sent it every request anyway, three
times each, while it was trying to restart. Stop calling a provider that is clearly down, and find
out by yourself when it is back.*

**Steps first:** `./demo --scenario outage`. How many calls did the provider get for 50 requests?

**Acceptance Criteria** (`./check 4`)
- [ ] The provider answers 500: after 5 failed calls the breaker opens, and 10 requests send exactly
      5 calls — `CircuitBreakerIT.opensAfterFiveFailures`
- [ ] While it is open, requests fail fast with **503** `CIRCUIT_OPEN` and the provider receives no
      call at all — `CircuitBreakerIT.failsFastWhileOpen`
- [ ] Half-open, provider recovered: 2 trial calls succeed and it closes
      — `CircuitBreakerIT.closesWhenTheTrialCallsSucceed`
- [ ] Half-open, provider still failing: it opens again — `CircuitBreakerIT.opensAgainWhenTheTrialCallsFail`
- [ ] A 4xx does not open it, and is not retried: 10 requests, 10 calls, every one a 502
      — `CircuitBreakerIT.aFourHundredDoesNotOpenIt`
- [ ] The breakers `pricing` and `payments`: count-based window of 5 calls, at least 5 calls,
      opens at 50% failed, stays open 5 s, 2 trial calls — `CircuitBreakerIT.configuration`
- [ ] `./demo --scenario outage` prints `RESULT: OPEN` and then `RESULT: CLOSED again`

**Hints:**
- `resilience4j-spring-boot4` is already in the pom: the `CircuitBreakerRegistry` bean exists and is
  configured from `resilience4j.circuitbreaker.*` properties
- Wrap the call with `breaker.executeSupplier(...)`. Should the breaker sit inside the retry or
  outside it? What should a retry do when the breaker is open?
- `record-exceptions` and `ignore-exceptions`: which failures say something about the provider's
  health?

**Then inspect**
1. `./inspect`: read CIRCUIT BREAKER. Explain failure rate, buffered calls and not permitted calls.
2. In the outage demo, request 2 made 2 calls, not 3. Why?
3. What happens to a request that arrives while the breaker is half-open and both trial calls are
   already in flight?

---

## Task 5: A Bulkhead — Limit the Calls That Can Wait (20 min)

**Story:** *The provider is not down, it is slow: 10 seconds per answer. Timeouts that long are
real (some providers need them), and they do not save you. Make sure a slow provider can only ever
hold a few of our threads.*

**Steps first:** `./demo --scenario bulkhead` (it raises the read timeout to 10 s for that run).

**Acceptance Criteria** (`./check 5`)
- [ ] The provider is slow and 12 customers ask at once: exactly 4 calls wait on the provider, the
      other 8 are answered **503** `PROVIDER_BUSY` straight away — `BulkheadIT.onlyFourWait`
- [ ] While those 4 wait, `/actuator/health` and `/api/catalogue` answer 200
      — `BulkheadIT.theRestKeepsWorking`
- [ ] Once the provider answers, the permits come back — `BulkheadIT.thePermitsComeBack`
      (already passing: keep it that way)
- [ ] `./demo --scenario bulkhead` prints `RESULT: OK`

**Hints:**
- Spring Framework 7 has `@ConcurrencyLimit`. Add `@ConcurrencyLimit(4)` first and run the demo.
  Read the thread dump. Then look at the annotation's `policy`
- What exception does a rejected call throw? What should our caller be told?
- Do the same for `PaymentClient.charge`: the payment provider is a separate compartment

**Then inspect**
1. With the first version (`@ConcurrencyLimit(4)` alone), what were the 6 other threads doing?
2. `./inspect`: SETTINGS. Which runs first, the concurrency limit or the retry? What does that mean
   for how long a permit is held?
3. Why is "raise `server.tomcat.threads.max` to 500" not a fix?

---

## Task 6: Fallbacks, and What Never to Fake (20 min)

**Story:** *Product says: "When the provider is down, show the last price we know, it is better than
an error page." Finance says: "We found 40 orders marked PAID last night that were never paid."
Both are about fallbacks. One is fine, one is a disaster.*

**Steps first:** `./demo --scenario fallback`, and `./demo --scenario declined` again.

**Acceptance Criteria** (`./check 6`)
- [ ] The provider fails after a price was seen: `GET /api/prices/sku-1` answers 200 with that
      price and `"source":"cache"` — `FallbackIT.lastKnownPrice`
- [ ] The provider fails and the price was never seen: 503, no invented price
      — `FallbackIT.noInventedPrice`
- [ ] The payment provider fails: the checkout answers **503** `PAYMENT_NOT_CONFIRMED`, no order is
      marked PAID, no payment taken — `FallbackIT.neverPretendThePaymentWorked`
- [ ] A declined card answers **402** `PAYMENT_DECLINED` and no order is marked PAID
      — `FallbackIT.aDeclinedCardIsADeclinedCard`
- [ ] `./check` prints 29 of 29

**Hints:**
- `LastKnownPrices` already remembers every price. Which failures should fall back to it, and
  which should not (think of a 404)?
- `PaymentNotConfirmedException` and `PaymentDeclinedException` exist. Which of them is retryable
  by the customer, and with what?
- Should the checkout charge the cached price?

**Then inspect**
1. Run both demos again. What does the customer see now in each case?
2. A payment call timed out. Did the customer pay? What would you do with that order in a real
   system?

---

## Task 7: Timeout Budgets, Deadlines, and the Whole Picture (15 min)

**Story:** *The mobile app gives up after 2 seconds. The API gateway in front of us gives up after
3 seconds and retries once. Do our settings make sense with theirs?*

**Steps:**
1. Work out the worst-case time of one `GET /api/prices/sku-1` with your settings: attempts, read
   timeout, backoff, jitter. Then of one checkout (a price and a payment).
2. Compare with the 2-second app. Which of your attempts can never reach a customer?
3. Spring's `@Retryable` has a `timeout` attribute. What would it change here?
4. The gateway retries once on 503 and 504. How many provider calls can one tap in the app cause
   now? With the breaker open?
5. Run every scenario in `start/` and in `solution/` and fill in: provider calls, what the customer
   saw, did health answer.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can compute a worst-case latency from timeouts, attempts and backoff
- [ ] You can explain why timeouts must get shorter as you go down the call chain
- [ ] You can explain deadline propagation, and what it costs to do it
- [ ] You can name the four tools and the one failure each one handles

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- A downstream service gets slow. What happens to your service? (Every request that calls it holds
  a thread while it waits. A thread-per-request server has a fixed pool, so the pool runs out, and
  then everything queues, including endpoints that never call the slow service and the health
  check. A slow dependency is worse than a dead one: a dead one fails fast.)
- What timeouts would you set? (A connect timeout, short, a few hundred milliseconds, because a
  healthy server accepts in milliseconds. A read timeout a little above the dependency's normal
  slowest answer, its p99, not its average. And an overall budget for the whole request, smaller
  than what my caller allows me.)
- What is the default timeout of `RestClient` in Spring Boot? (None. Boot's `HttpClientSettings`
  defaults have no connect and no read timeout, and the JDK clients wait for ever. You set
  `spring.http.clients.connect-timeout` and `read-timeout`, or per client through the builder.)
- What status do you return when a dependency times out? (504 Gateway Timeout. A failing dependency
  is 503. If the dependency rejects our request, it is our bug: 502 or 500, never the dependency's
  4xx passed through, because the caller did nothing wrong.)
- Would you retry? (Only failures that might go away: timeouts, connection errors, 5xx, 429. Never a
  4xx. Only operations that are safe to repeat: a GET, or a POST that carries an idempotency key. A
  small number of attempts, exponential backoff with jitter, and in one layer only.)
- Why jitter? (Many clients failed at the same moment. Without jitter they all retry at the same
  moment too, and hit the recovering service in waves. Jitter spreads them out.)
- What is a retry storm? (Retries at several layers multiply: 3 at the gateway, 3 in the service, 3
  in the client is 27 calls for one user action, sent to a service that is already struggling.
  Retries turn a small outage into a big one.)
- How do you retry a payment safely? (With an idempotency key created once, before the first
  attempt, and sent with every attempt. The provider stores the result per key, so a repeat returns
  the first payment instead of taking another. Without a key, a timeout on a POST means "I do not
  know", and you must not retry.)
- What is a circuit breaker? What are its states? (A wrapper that watches the failures of calls to
  a dependency. CLOSED: calls go through and are counted. When the failure rate over a window
  crosses a threshold it goes OPEN: calls fail at once without being sent, which protects both
  sides. After a wait it goes HALF_OPEN and lets a few trial calls through: if they succeed it
  closes, if not it opens again.)
- Which failures should a circuit breaker count? (The ones that say the dependency is unhealthy:
  timeouts, connection failures, 5xx. Not a 4xx, which means the dependency is up and our request
  was wrong. Otherwise one bad client can open the circuit for everyone.)
- What is a bulkhead? (A limit on how much of your service one dependency can use, named after the
  watertight compartments in a ship. Here: at most 4 calls to the provider at once. The 5th is
  rejected at once instead of taking another thread, so the rest of the service keeps working.)
- `@ConcurrencyLimit` is a bulkhead, isn't it? (Only with `policy = REJECT`. The default is `BLOCK`:
  the extra callers wait, each on its own Tomcat thread, which is the problem you were trying to
  solve. A limit that queues is a throttle, not a bulkhead.)
- What would you show when the payment provider is down? (The truth: the payment is not confirmed,
  try again, with the idempotency key so it cannot be taken twice. Never "payment succeeded". A
  cached or default value is fine for data you display, like a price or a recommendation, and never
  for something that moves money or makes a promise.)
- Should a failing dependency make your health check fail? (Not the liveness check: if every
  instance reports DOWN because the provider is down, the orchestrator restarts all of them, and
  that fixes nothing. Readiness can reflect dependencies, carefully. Resilience4j's health indicator
  is off by default for a reason.)
- What is deadline propagation? (The caller sends how much time is left, for example as a header or
  in gRPC's deadline, and every service down the chain uses what remains instead of its own fixed
  timeout, and does not start an attempt it cannot finish. It saves wasted work. It costs
  agreement across every service, and clock or network delays eat into it, so most teams settle for
  timeouts that shrink as you go down the chain.)
- Virtual threads would fix all of this, wouldn't they? (They make a waiting thread cheap, so the
  pool no longer runs out. They do not make the provider faster, and without timeouts the waiting
  requests pile up in memory instead, holding connections and the customer's patience. You still
  need timeouts and limits. See `../../junior-mid/19-virtual-threads/`.)

## Tips for Interviewers

- Ask "what happens when a downstream service is slow?" before "what is a circuit breaker?". A
  candidate who jumps to the circuit breaker usually cannot explain thread pool exhaustion, and the
  breaker does nothing until enough calls have already failed.
- The best signal in Task 2 is the order: a strong candidate sets the timeouts first, runs it, sees
  the 500s, and only then decides what status to return.
- In Task 3, ask how many calls one user action can cause before they change anything. Counting the
  layers out loud is the skill. Then ask about the payment POST: if they would retry it without an
  idempotency key, stop there.
- In Task 5, watch for "I would raise the thread pool". Ask what happens with a provider that takes
  60 seconds and 1,000 requests a second.
- In Task 6, the silent "payment succeeded" fallback is the real question. A candidate who calls it
  pragmatic has never been on the other end of a reconciliation.
- For staff level, Task 7: timeouts that shrink down the chain, retry budgets, deadline
  propagation, and where each one stops working.
