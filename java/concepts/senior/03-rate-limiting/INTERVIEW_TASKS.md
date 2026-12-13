# Interview Tasks — Rate Limiting

> **In `start/`, `./check` FAILS on purpose: 6 of 30 checks pass.** Tasks 2 to 6 turn the other 24
> green. Task 1 documents the problem and Task 7 is an inspection task: you run things, look, and
> answer questions.

Do the tasks in order. Every fix ends with an inspection: a green test tells you the fix works, the
inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Nothing in `demo/` needs to
change. Keep `NoLimit` as it is: it is the baseline you compare against.

---

## Task 1: See It Break — One Key Floods the API (10 min)

**Story:** *A public quotes API. Customers call `GET /api/quotes/{symbol}` with an API key. At
09:00 a customer's script goes wrong and sends 500 requests at once. Support gets tickets from
everybody else: "quotes take seconds". Reproduce it before you change anything.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many of key A's requests were served? How long did
   keys B and C wait for a quote that takes 20 ms?
2. Read `QuoteEngine`. Why do B and C wait, when they sent only 5 requests each?
3. `./inspect`. What is in Redis? Which client got how much?
4. Read `RateLimitFilter` and `RateLimitConfig`. Which limiter runs right now?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the problem)
- [ ] You can say what "fair" would mean here, and why first come, first served is not it
- [ ] You can explain why adding instances is not the answer
- [ ] `NoLimitIT` passes: 150 of 150 served, and key B's one request is served 151st

**Hints:**
- The engine has 4 workers. Count how many requests are ahead of key B in the queue

---

## Task 2: A Limit in Memory, and Why It Leaks (20 min)

**Story:** *"Just count requests per key and reject the ones over 100 a minute." Write the
simplest limiter that works: a counter in memory. Fix `InMemoryFixedWindow`.*

**Acceptance Criteria** (`./check 2`)
- [ ] 150 requests at once from one key, one instance: exactly 100 served, 50 rejected
- [ ] When the clock reaches the next minute, the key gets a fresh 100
- [ ] Keys are counted separately
- [ ] 3 instances, limit 100: 300 served (this documents why it is not enough)
- [ ] `./demo --strategy in-memory` prints `RESULT: OK`

**Then inspect:**
1. `./demo --strategy in-memory --instances 3`. What does the `RESULT` line say? How many did each
   instance serve?
2. `./inspect`. Are there any limiter keys in Redis? Why not?
3. Your production app runs 6 instances and autoscales to 20. What is the real limit?

**Hints:**
- The window is the clock's minute: 12:00:00 to 12:00:59. Work out its start from `clock.millis()`
- `ConcurrentHashMap.get` then `put` is a check-then-act race. One method does the whole update
  for one key atomically

---

## Task 3: A Shared Limit in Redis, Made Atomic (25 min)

**Story:** *The limit has to be shared, so the counter moves to Redis. `RedisFixedWindow` already
does that, the way most tutorials do. It works on 3 instances. Then a deploy kills an instance at
the wrong moment, and one customer is locked out for good. Fix `RedisFixedWindow`.*

**Before you change anything:**
1. `./demo --strategy fixed-window --instances 3`. Is the limit shared now?
2. `./demo --scenario crash`, then `./inspect`. What is the TTL of key A's counter? What does
   `-1` mean? When will key A be served again?
3. Read `RedisFixedWindow.tryAcquire`. Between which two lines did the "crash" happen?

**Acceptance Criteria** (`./check 3`)
- [ ] 3 instances sharing one Redis: 450 requests at once, exactly 100 served (already passing)
- [ ] A crash right after counting still leaves the counter with a TTL
- [ ] After that crash, key A is over its limit for the rest of the minute, then served again in the
      next one
- [ ] The fixed window is one Lua script in `src/main/resources/scripts/fixed-window.lua`, and
      Redis has it in its script cache after the first request
- [ ] `./demo --scenario crash` prints `RESULT: OK`

**Then inspect:**
1. `./demo --scenario crash` and `./inspect` again. What is the key called now, and what is its TTL?
2. Find the SHA1 of `fixed-window.lua` in `./inspect`. Who calculated it, and what does the
   application send to Redis on every request instead of the script?
3. Why does putting the window in the key name protect you even if a TTL were lost?

**Hints:**
- Redis runs a Lua script as one command: nothing else runs in the middle, and the client dying
  does not stop it half way
- Spring Data Redis: `RedisScript.of(new ClassPathResource(...), Long.class)` and
  `redis.execute(script, keys, args...)`
- The key can include the start of the window, in seconds, worked out from the application's clock

---

## Task 4: The Boundary Burst, and a Token Bucket (30 min)

**Story:** *The limit is "100 per minute". A customer sends 100 requests at 12:00:59 and 100 at
12:01:00. Your fixed window serves all 200, in one second. Write a token bucket in Lua: a bucket of
100 tokens, refilled at 100 a minute. Fix `scripts/token-bucket.lua`, then make it the default.*

**Before you change anything:**
1. `./demo --scenario boundary`. How many were served, and in how long?
2. Draw the two windows on a time line and mark the 200 requests.

**Acceptance Criteria** (`./check 4`)
- [ ] Fixed window: 100 at 12:00:59 and 100 at 12:01:00 all pass (documents the burst; it passes
      once Task 3 is done)
- [ ] Token bucket: a full bucket allows a burst of 100 at once, then rejects
- [ ] Token bucket: 100 at 12:00:59, then at 12:01:00 only 1 more passes
- [ ] Token bucket: 30 seconds after emptying it, 50 tokens are back
- [ ] Token bucket: an hour of silence fills the bucket to 100, never more
- [ ] Token bucket, 3 instances: 450 at once, exactly 100 served, and the next one says to retry in
      1 second
- [ ] `ratelimit.strategy=token-bucket` in `application.properties`, and `./demo` prints `RESULT: OK`

**Then inspect:**
1. `./demo --scenario boundary --strategy token-bucket`, then `./inspect`. What does the bucket
   hold? Why is `tokens` not a whole number?
2. `./demo --scenario boundary --strategy sliding-log`. Compare the bytes per client of the three
   strategies. What does the pro plan (1,000 a minute) cost with a sliding log?
3. Where does the script get the time from? What would change if it called `redis.call('TIME')`?

**Hints:**
- Store two fields in a hash: the tokens left (a fraction is fine) and when you last worked them out
- On every call: add `elapsed * capacity / refill time`, cap at the capacity, then take one if there
  is one
- Return what the caller needs: allowed, whole tokens left, milliseconds until the next token

---

## Task 5: Answer 429 Properly, and Back Off (25 min)

**Story:** *Customers complain: "we get 429 and no idea when to come back". Their client library
retries straight away, so a customer who is over the limit sends ten times as many requests. Fix
the response in `RateLimitFilter`, then fix `QuotesClient`.*

**Before you change anything:**
1. `./demo --scenario retries`. What headers does the 429 carry? How many requests did 10 calls
   send?

**Acceptance Criteria** (`./check 5`)
- [ ] Over the limit: `429` with `Retry-After` in seconds; after waiting that long, the next request
      is served
- [ ] Every response carries `RateLimit-Policy: "free";q=100;w=60` and `RateLimit: "free";a=<left>;w=<s>`
- [ ] The 429 body is `application/problem+json` with type
      `https://iana.org/assignments/http-problem-types#quota-exceeded` and `violated-policies`
- [ ] Client: on a 429 it waits `Retry-After` before trying again
- [ ] Client: it stops after 3 requests
- [ ] Client: a 503 without `Retry-After` is retried with exponential backoff and full jitter
- [ ] `./demo --scenario retries` prints `RESULT: OK`

**Then inspect:**
1. `./demo --scenario retries` again. How many requests did 10 calls send now? What did the client
   do between them?
2. The RateLimit header fields come from an IETF draft. Which version, and what do `q`, `a` and `w`
   mean?
3. A thousand clients all got a 429 with `Retry-After: 1` at the same moment. What happens one
   second later? What does jitter change?

**Hints:**
- The limiter already returns everything you need in `Decision`
- Write the 429 body by hand with the `problem(...)` helper the filter already has
- Full jitter: a random wait between 0 and `500 ms * 2^(attempt-1)`

---

## Task 6: What to Limit On, and Where (25 min)

**Story:** *Three tickets in one week. Someone without an API key gets unlimited quotes by sending a
different `X-Forwarded-For` on every request. A pro customer paying for 1,000 a minute gets 100.
And Redis was restarted for an upgrade, and for 30 seconds every request answered 500. Fix
`ClientAddress` and `RateLimitFilter`.*

**Before you change anything:**
1. `./demo --scenario spoof`. What does the limiter use as the client's address?
2. `./demo --scenario plans`. What does `RateLimit-Policy` say for key C?
3. `./demo --scenario redis-down`. What does the client get?

**Acceptance Criteria** (`./check 6`)
- [ ] No API key: 10 per client address, and a made-up `X-Forwarded-For` does not buy a new
      allowance
- [ ] Behind your own proxy, `X-Forwarded-For` is read from the right
- [ ] A pro key gets 1,000 a minute, a free key 100
- [ ] Redis down and `ratelimit.on-redis-failure=open`: the request is served, not a 500
- [ ] Redis down and `ratelimit.on-redis-failure=closed`: 503 with `Retry-After`, not a 500
- [ ] `./demo --scenario spoof` and `./demo --scenario plans` print `RESULT: OK`

**Then inspect:**
1. `./demo --scenario redis-down` and `./demo --scenario redis-down --on-redis-failure closed`.
   Which would you pick for the quotes API? For a login endpoint? For a payment API?
2. With the Redis container paused (`docker pause rate-limiting-redis`), how long does each request
   take before it fails open? What setting decides that? (`docker unpause rate-limiting-redis`
   afterwards.)
3. Many customers sit behind one office NAT. What happens to them under a per-IP limit? And with
   IPv6, where one customer may have billions of addresses?

**Hints:**
- `request.getRemoteAddr()` is the peer that opened the connection: it cannot be faked. The header can
- Spring Data Redis turns connection failures and timeouts into a `DataAccessException`

---

## Task 7: Compare, and Decide Where the Limiter Lives (15 min)

**Story:** *"Design a rate limiter for our API" is the interview question. Collect the numbers, then
answer it.*

**Steps:**
1. Run `./demo --scenario boundary` with `--strategy fixed-window`, `sliding-log` and
   `token-bucket`. Write down served and bytes for each.
2. Run `./demo --instances 3` with `--strategy in-memory` and `--strategy token-bucket`.
3. `./demo --requests 2000`. Key A is limited, and yet keys B and C still wait. Why? What would
   fix that?
4. Decide where each limit belongs: at the gateway (or load balancer, or CDN), or in the
   application. Per IP, per API key, per user, per endpoint, per tenant.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can compare the three algorithms on accuracy, memory and burst
- [ ] You can explain why the Redis version needs a script, and what the script must not do
- [ ] You can say what a limited client receives, and what a well-behaved client does with it
- [ ] You can say where you would put each limit, and what happens when the limiter's store is down

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- Design a rate limiter for a public API. (Identify the caller by API key, not IP. Look up the key's
  plan. Keep the state in a shared store such as Redis, so every instance sees the same count. Use a
  token bucket in one Lua script: capacity for bursts, a refill rate for the steady limit. Answer
  429 with `Retry-After` and the RateLimit headers. Decide in advance what happens when Redis is
  down. Put a coarse per-IP limit at the gateway as well, to absorb floods before they reach the
  application.)
- Why not a `ConcurrentHashMap`? (It is per JVM. With N instances behind a load balancer each one
  hands out the full limit, so the real limit is N times the limit, and it changes every time you
  scale. Fine for a single instance or as a local first line of defence, not as the real limit.)
- Why does the Redis version need Lua? (A limiter reads, decides and writes. As separate commands,
  another client can run in between, or the process can die in between. `INCR` then `EXPIRE` leaves
  a counter without a TTL when the process dies after the first: the client is locked out for good.
  A Lua script runs as one command: atomic, and it cannot be half done. `MULTI`/`EXEC` with
  `EXPIRE ... NX` also works for the simple counter, but a transaction cannot branch on a value it
  has just read, so the token bucket needs a script.)
- What must a Lua script for this not do? (Run for long: Redis is single-threaded, so a slow script
  stops every other client. Touch keys it was not given in `KEYS`, which breaks Redis Cluster. And
  it should not decide the time itself unless every caller agrees on that clock.)
- Fixed window, sliding window, token bucket? (Fixed window: one counter per window, cheap, but it
  resets all at once, so up to twice the limit passes around a boundary. Sliding log: one entry per
  request, exact, memory grows with the limit. Sliding counter: two fixed windows weighted by
  overlap, cheap and close to exact. Token bucket: a burst up to the capacity, then a steady rate,
  two numbers per client. Leaky bucket: a queue drained at a fixed rate, smooths traffic but adds
  waiting.)
- What does a limited client get? (`429 Too Many Requests` with `Retry-After` in seconds. The IETF
  draft fields `RateLimit-Policy` and `RateLimit` on every response, so clients can slow down before
  they hit the wall. A machine-readable body, for example `application/problem+json` of type
  `quota-exceeded`. Draft 12 of draft-ietf-httpapi-ratelimit-headers names the fields; it is still
  an Internet-Draft, so the names could change, and many APIs still send the older
  `X-RateLimit-Limit`, `X-RateLimit-Remaining` and `X-RateLimit-Reset`.)
- 429 or 503? (429: this client sent too many. 503: the service cannot serve anyone right now, for
  example when the limiter itself is down and you fail closed.)
- What should a client do after a 429? (Wait `Retry-After`. Without one, exponential backoff with
  jitter, a cap on the wait and a cap on attempts. Retrying straight away turns one over-limit
  client into ten times the traffic, and every rejected request still costs the server a lookup.)
- Per IP or per user? (Per API key or user wherever you can. IPs are shared, behind office and
  mobile NATs, and cheap to rotate, especially with IPv6. Use IP only for anonymous traffic, read
  from the connection or from your own proxy's `X-Forwarded-For`, from the right.)
- Gateway or application? (Both, for different things. The gateway or CDN is cheap and stops floods
  before they cost you anything, but it knows little: IPs, maybe a key. The application knows the
  user, the plan and the cost of the endpoint. Many teams do coarse per-IP limits at the edge and
  per-key or per-plan limits in the application, or in a gateway that understands keys.)
- Redis is down: fail open or fail closed? (A choice, made in advance and written down. Fail open
  keeps the API up and unprotected: right for a read-only API where availability matters most. Fail
  closed protects the backend and turns a Redis outage into an API outage: right where abuse is
  dangerous, such as login or payment endpoints. Some teams fall back to a local in-memory limit of
  limit / instances. Either way, a short timeout on the limiter call, and an alert.)
- Does a rate limit protect the backend? (Only partly. It caps each client. It does not reserve
  capacity, so a hundred clients each under their limit can still overload the backend. You also
  need concurrency limits, load shedding and autoscaling.)

## Tips for Interviewers

- The most common weak answer is "use a counter with a TTL in Redis". Ask: "two commands or one?
  What happens if the process dies between them?" Then ask what `TTL -1` means.
- Ask the candidate to predict `./demo --strategy in-memory --instances 3` before running it.
  A strong candidate says 300 without hesitating.
- In Task 4, a candidate who calls `redis.call('TIME')` inside the script is not wrong. Ask them what
  that buys (one clock for every instance) and what it costs (tests cannot move time).
- Ask how the client should behave after a 429. Watch for "retry three times" with no wait: that is
  the retry storm from Task 5.
- For senior candidates, Task 6 step 1 is the real question: "Redis is down. Who decides what
  happens, and what would you choose for this API?" There is no right answer, only a decided one.
