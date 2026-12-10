# Interview Tasks — Order API

Sequential user stories, one at a time. Budget **45 minutes**.

Stuck, or short on time? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) gives you the
code, the tests, the expected output and the explanation, step by step. Guided, the five tasks take
about two hours.

Done with a task? `./mvnw test -Dcheck=1` (or `2` to `5`, or `all`) runs the official checks for it:
the worked solution's tests, kept in `checks/`. Write your own tests first; the checks are there to
catch what yours missed. Where a task says "choose", the checks expect the solution's choice: see
[What the checks expect](#what-the-checks-expect) at the end.

---

## Task 1: Create and Read an Order (10 min) (reported at Delivery Hero, 2023)

Reported for a Senior Software Engineer II interview in Berlin as "Implement 2 REST APIs".

**Story:** *`POST /orders` creates an order for a customer at a restaurant, with items (name,
quantity, priceCents). `GET /orders/{id}` returns it.*

**Acceptance Criteria:**
- `POST /orders` returns `201 Created`, a `Location` header pointing at `/orders/{id}`, and the
  order: `id`, `status` `CREATED`, the items and `totalCents`
- `totalCents` is computed by the server (sum of quantity x priceCents); a total sent by the
  client is ignored
- `GET /orders/{id}` returns the order, or `404` for an unknown id
- Money is an integer number of cents, never a `double`

**Hints:**
- `ServletUriComponentsBuilder.fromCurrentRequestUri().path("/{id}")` builds the `Location`
- A `ConcurrentHashMap<UUID, Order>` behind a small repository class is enough

---

## Task 2: List, Update, Cancel (12 min) (reported at Delivery Hero, 2023)

Reported for an engineering manager round as "implement a CRUD API".

**Story:** *A customer lists their orders, page by page. While an order is still `CREATED` they can
change its items or cancel it.*

**Acceptance Criteria:**
- `GET /orders?customerId=...&page=0&size=20` returns only that customer's orders, with `page`,
  `size`, `totalElements` and `totalPages`; a page past the end is empty, not an error
- `PUT /orders/{id}` replaces the items and recomputes the total
- Cancel with either `DELETE /orders/{id}` or `POST /orders/{id}/cancel`: choose one and justify it
- Paging: `page` from 0, `size` from 1 to 100 (both ends allowed), newest first. Orders created in
  the same instant still come back in a fixed order (break the tie by id), so pages never overlap
- Status codes: `400` for a missing or blank `customerId` or bad paging, `404` for an unknown order,
  `409` when updating an order that is no longer `CREATED`
- Decide (and say) what cancelling an already cancelled order returns
- An update racing a cancel never changes a cancelled order. Prove it with two threads and a start
  gate

**Hints:**
- A cancelled order still exists (the customer, support and the restaurant need it), which is an
  argument for `POST .../cancel` over `DELETE`
- An update racing a cancel must not change a cancelled order: `ConcurrentHashMap.computeIfPresent`
  applies a change atomically

---

## Task 3: Validation and Error Bodies (8 min) (predicted)

Predicted from Delivery Hero job ads and their Reliability Manifesto: clients get clear, consistent
errors.

**Story:** *Reject bad input with Bean Validation, and return every error as an RFC 9457
`ProblemDetail` (`application/problem+json`) from one `@RestControllerAdvice`.*

**Acceptance Criteria:**
- `customerId`, `restaurantId` and item `name` are not blank; `items` is not empty
- `quantity` is 1 to 50 (both ends allowed); `priceCents` is positive and at most 1,000,000
  (10,000.00), so no valid order can overflow the total; missing numbers are errors, not zeros
- A `null` item in the list is a `400`, not a `500`
- A fraction where a whole number is expected (`"quantity": 1.5`, `"priceCents": 9.99`) is a `400`,
  not silently rounded down
- A `400` body names every invalid field in one response (for example `items[0].quantity`)
- `404`, `409`, malformed JSON and a non-UUID id are all `ProblemDetail` bodies too
- The same rules apply to `PUT`

**Hints:**
- `@Valid` on the `@RequestBody`, `List<@Valid OrderItemRequest>` for nested items
- Extending `ResponseEntityExceptionHandler` turns Spring's own 400s into `ProblemDetail` for free
- Once a handler has constraints on plain parameters (`@Min` on `page`), Spring validates the whole
  method and raises `HandlerMethodValidationException` instead of `MethodArgumentNotValidException`

---

## Task 4: Idempotent Retries (10 min) (predicted)

Predicted: idempotency is one of Delivery Hero's reliability rules.

**Story:** *The mobile app times out on `POST /orders` and retries. Support an `Idempotency-Key`
header so a retry never creates a second order.*

**Acceptance Criteria:**
- Same key and same body returns the original order (same `id`). Choose `201` or `200` and justify
- Same key with a different body returns `422` (or `409`: choose)
- No key behaves as before; different keys create different orders
- Keys are scoped to the customer: two customers who pick the same key each get their own order
- A key is 1 to 255 characters; an empty or longer key is a `400`
- A replay after the order was cancelled returns the cancelled order, never a new one
- Two simultaneous requests with the same key create exactly one order. Prove it with a test:
  `ExecutorService` plus a `CountDownLatch` start gate

**Hints:**
- `get` then `put` on a map is a race; `ConcurrentHashMap.computeIfAbsent` runs the creation once
  per key
- Scope the key to the customer, so two customers who pick the same key do not collide
- Replaying the original response (`201`, same `Location`) means the client needs no special case

---

## Task 5: Rate Limit a Noisy Customer (5 min) (reported at Delivery Hero, 2023)

Reported as a follow-up question: "What would you do if a customer repeatedly sends 500 requests to
the same API in production?"

**Story:** *Limit `POST /orders` per customer. Over the limit, return `429 Too Many Requests` with a
`Retry-After` header.*

**Acceptance Criteria:**
- A burst up to the bucket size succeeds, the next call is `429` with `Retry-After` in whole seconds
  (rounded up) and a `ProblemDetail` body
- After waiting, calls succeed again; one customer never uses up another's budget
- Rejected requests create no order; reads are not limited
- Under contention, exactly `capacity` calls succeed: many threads on one bucket never share a token
- A clock that goes backwards (and then forwards again) never creates tokens
- Tests move an injected `Clock`, never `Thread.sleep`

**Hints:**
- An in-memory token bucket per customer, refilled lazily from `Clock.instant()`
- For the full exercise (fractional refill, backwards clocks, contention), see `java/rate-limiter`

---

## What the checks expect

Most checks talk to the API over HTTP, on the paths the skeleton's controller already maps. A few
call the classes the skeleton declares: `OrderService` (taken from Spring, so its constructor is up
to you), `Placement` and `RateLimiter`. Beyond the acceptance criteria, they expect:

- **Everywhere:** you take time from the injected `Clock` bean (the checks swap in their own), and
  the rate limit reads `orders.rate-limit.capacity` and `orders.rate-limit.refill-per-second` (the
  checks set them).
- **Task 1:** the order JSON has `id`, `customerId`, `restaurantId`, `items`, `status`, `totalCents`
  and `createdAt` (the clock's time, as an ISO-8601 string). `OrderService.place(request)` throws
  (any exception) when the total does not fit in a `long`, instead of wrapping round. Changing the
  list you passed in, or the list you got back, does not change the stored order.
- **Task 2:** cancel is `POST /orders/{id}/cancel`, `200` with the order. Cancelling again is `200`
  with the same order, unchanged. `PUT /orders/{id}` answers `200` with the order. Orders created in
  the same instant are sorted by id, as UUIDs or as text.
- **Task 3:** every error body is `application/problem+json` with `status` and `title`; a `404` has
  the request path as `instance`. A `400` for invalid input has an `errors` object with one entry per
  invalid field, keyed by its path: `customerId`, `items`, `items[0]`, `items[0].quantity`. A bad
  query parameter or header is keyed by its parameter name: `size`, `idempotencyKey`.
- **Task 4:** a replay answers `201` with the original order and the same `Location`. The same key
  with a different body is `422`. `OrderService.place(request, key)` returns `replayed` `false` the
  first time and `true` after, and throws (any exception) for a different body.
- **Task 5:** the limit is per `customerId`. `RateLimiter.Decision.retryAfter` is the exact wait (2
  seconds for an empty bucket at 0.5 per second), and `Retry-After` rounds it up. `new RateLimiter`
  throws `IllegalArgumentException` for a capacity or refill rate of 0 or less, and
  `NullPointerException` for a `null` clock.

---

## Questions to Ask Afterwards

- How does rate limiting work across many instances? (Redis with a Lua script or `INCR` plus TTL,
  or at the API gateway before the service)
- Where are idempotency keys stored in production, and for how long? (Redis or a DB table with a
  unique constraint, TTL around 24 hours; what happens to a request still in flight?)
- `PUT` vs `PATCH` for changing the items: which did you use and why?
- How would you secure this API? (JWT from the identity provider; authorization so a customer can
  only see and change their own orders, which also means `customerId` comes from the token, not the
  query string)
- What is CORS, and when would this API need it? (reported question)
- What would you log and measure? (orders created, 4xx and 5xx by endpoint, 429s per customer,
  idempotent replays, latency percentiles; never log payment data)
- After an order is placed it must reach payment and the restaurant. How? (saga across services,
  transactional outbox so the event is published exactly when the order is committed)

## Tips for Interviewers

- Ask for the status code before they write each endpoint. `200` for a create, or `500` for an
  unknown id, is worth a follow-up question.
- If the total is taken from the request, ask what a malicious client would send.
- A candidate who reaches for `synchronized` on the whole service for Task 4 has a correct answer;
  ask what it does to throughput across unrelated customers, then point at `computeIfAbsent`.
- Should an idempotent replay spend a rate-limit token? There is no single right answer; the
  signal is whether they notice the question.
- If the candidate writes `Thread.sleep` in the rate-limit test, ask how long the suite will take
  with fifty such tests. The injected clock is the expected answer.
