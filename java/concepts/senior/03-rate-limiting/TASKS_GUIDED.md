# Guided Tasks — Rate Limiting

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Waiting times in milliseconds and TTLs will differ on your machine. The counts, the clock times
(12:00:59 and so on: the demo's own clock) and the `RESULT` line should match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See It Break — One Key Floods the API

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: flood | strategy: none | instances: 1 | limit: 100 per minute (free plan)
Key A sends 500 requests at once. Keys B and C send 5 each, 50 ms later.
The quote engine has 4 workers and takes 20 ms per quote.

  Client  Plan  Sent  Served (200)  Rejected (429)  Other  Slowest
  ------  ----  ----  ------------  --------------  -----  -------
  key A   free   500           500               0      0  3458 ms
  key B   free     5             5               0      0  3393 ms
  key C   pro      5             5               0      0  3429 ms

RESULT: UNLIMITED. key A: 500 of 500 served. Keys B and C waited up to 3429 ms behind it for a 20 ms quote.
```

Key A is on the free plan, "100 requests a minute", and got 500. Keys B and C did nothing wrong and
waited three and a half seconds for a quote that takes 20 ms.

### Why everybody waits

Open `quote/QuoteEngine.java`. Every request needs one of 4 workers, handed out first come, first
served (a fair `Semaphore`). Key A's 500 requests arrived first, so they are all in the queue ahead
of B and C: 500 x 20 ms / 4 workers = 2.5 seconds of work before B's turn, plus overhead. The
engine stands for whatever your API's capacity really is: a connection pool, a pricing service, a
search cluster. It is shared, and one client took all of it.

More instances would not fix this: a script that sends 500 requests can send 5,000.

### Look at Redis

```bash
./inspect
```

```
LIMITER KEYS (ttl -1 = Redis will never delete the key)
  none. (The in-memory limiter and "none" keep nothing in Redis.)
REQUESTS PER CLIENT (all instances together, since the last ./demo)
  client  served (200)  rejected (429)  served, Redis down  refused, Redis down
  ------  ------------  --------------  ------------------  -------------------
  key-a   500           0               0                   0
  key-b   5             0               0                   0
  key-c   5             0               0                   0
```

`RateLimitFilter` runs before every `/api/**` request. It works out who is calling and asks a
`RateLimiter`. `ratelimit.strategy=none` in `application.properties` makes that `NoLimit`, which
says yes to everything. The per-client counts are written by `RequestStats`, so `./inspect` can show
them for all instances together.

### Check

`./check 1` prints 2 of 2. These pass on purpose. One of them holds the quote engine, lets key A's
150 requests queue up, sends one request from key B and then lets go: B is served 151st.

---

## Task 2: A Limit in Memory, and Why It Leaks

**The idea:** count each key's requests in the current minute, in a map, and reject the ones over
the limit.

### Step 1: write the in-memory fixed window

In `ratelimit/InMemoryFixedWindow.java`, add two members above the `clock` field (and import
`java.util.concurrent.ConcurrentHashMap`):

```java
private record Window(long start, int count) {
}

private final ConcurrentHashMap<String, Window> windows = new ConcurrentHashMap<>();
```

and replace `tryAcquire` with:

```java
    @Override
    public Decision tryAcquire(String subject, Policy policy) {
        long windowMillis = policy.window().toMillis();
        long now = clock.millis();
        long start = now - Math.floorMod(now, windowMillis);

        // compute() runs the whole read-and-update for one key atomically: two threads cannot both
        // read count 99 and both write 100.
        Window window = windows.compute(subject, (key, old) ->
                old == null || old.start() != start ? new Window(start, 1) : new Window(start, old.count() + 1));

        long reset = Decision.ceilSeconds(start + windowMillis - now);
        if (window.count() > policy.limit()) {
            return Decision.rejected(reset, reset);
        }
        return Decision.allowed(policy.limit() - window.count(), reset);
    }
```

Three details:

- **The window comes from the `Clock` bean**, never from `System.currentTimeMillis()`. 12:00:37 is
  in the window that starts at 12:00:00. The tests and the demo move that clock instead of waiting
  a minute.
- **`compute()`, not `get()` then `put()`.** Two request threads doing `get` (99), `+ 1`, `put`
  (100) at the same moment both pass. That is the lost update from
  [`07-thread-safety`](../../junior-mid/07-thread-safety/). `compute()` locks the one entry while it
  runs.
- Rejected requests are counted too. That is fine: they are over the limit either way.

### Check

```bash
./check 2                 # 4 of 4 pass
./demo --strategy in-memory
```

```
  key A   free   500           100             400      0   773 ms
  key B   free     5             5               0      0   825 ms
  key C   pro      5             5               0      0   797 ms

RESULT: OK. limit 100, 1 instance served 100, 400 got 429. Keys B and C: 10 of 10 served, slowest 825 ms.
```

### Inspect: three instances

Production does not run one instance.

```bash
./demo --strategy in-memory --instances 3
```

```
  key A   free   500           300             200      0   723 ms

Key A served per instance: instance 1: 100, instance 2: 100, instance 3: 100

RESULT: LEAKY. limit 100, 3 instances served 300 of key A's 500 requests: each instance counted on its own.
```

The demo really starts three Spring Boot applications, each with its own map, and spreads key A's
requests over them. Each instance saw a third of the traffic and allowed 100 of it. `./inspect`
shows no limiter keys at all: the counts live in three JVMs, and nobody can see them together.

The real limit is the limit times the number of instances, and it changes whenever the autoscaler
adds one. A local limiter is a cheap first line of defence, not the limit you sell to customers.

---

## Task 3: A Shared Limit in Redis, Made Atomic

### Before: the limit is shared

```bash
./demo --strategy fixed-window --instances 3
```

```
Key A served per instance: instance 1: 40, instance 2: 26, instance 3: 34

RESULT: OK. limit 100, 3 instances served 100, 400 got 429. Keys B and C: 10 of 10 served, slowest 451 ms.
```

`RedisFixedWindow` keeps the counter in Redis, so all three instances count together. `INCR` is
atomic: two instances incrementing at the same moment get 41 and 42, never 41 twice. This is the
version most tutorials show. `./check 3` agrees: 1 of 4 pass.

### Before: the crash

```bash
./demo --scenario crash
```

```
  12:00:00  request 1          <- 500 (the instance crashed right after counting it)
  12:00:00  requests 2 to 101  <- 99 x 200, 1 x 429

  Limiter keys in Redis:
    ratelimit:fixed:key-a                    count 101   TTL -1 (never expires)

  12:01:00  one minute later, request 102  <- 429

RESULT: LOCKED OUT. ratelimit:fixed:key-a has no TTL (TTL -1): its count never resets, so key A gets 429 from now on, a minute later or a year later.
```

```bash
./inspect
```

```
LIMITER KEYS (ttl -1 = Redis will never delete the key)
  key                    type    ttl       bytes  value
  ---------------------  ------  --------  -----  ---------
  ratelimit:fixed:key-a  string  -1 NEVER  40     count 102

WARNING: 1 limiter key(s) without a TTL: ratelimit:fixed:key-a
         Redis will never delete them. A counter that never resets locks its client out for good.
```

### What just happened

Read `RedisFixedWindow.tryAcquire`:

```java
long count = redis.opsForValue().increment(key);   // INCR ratelimit:fixed:key-a
faults.afterCount(key);                            // <- the demo "crashes" here
if (count == 1) {
    redis.expire(key, policy.window());            // EXPIRE ratelimit:fixed:key-a 60
}
```

Two commands, and only the request that created the key sets the TTL. The demo's crash hook throws
right after the first `INCR`, where a deploy, an out-of-memory kill or a dropped connection could
stop a real instance. Count 1, no TTL, and every later request sees a count above 1, so nobody ever
sets it. `TTL -1` means "no expiry": the counter climbs past 100 and stays there. Moving the clock
changes nothing: this code never asks it, only a TTL could have reset the window.

Another client running in between is harmless here (it gets 2 and leaves the `EXPIRE` to the
first). The danger is the first never getting there, and a timeout on the `EXPIRE` is the same as a
crash: you cannot know whether it arrived.

### Step 1: one Lua script

Create `src/main/resources/scripts/fixed-window.lua`:

```lua
-- Fixed window counter, in one atomic step.
--
-- KEYS[1]  the counter for one subject and one window, e.g. ratelimit:fixed:key-a:1767268800
-- ARGV[1]  the window length in seconds
--
-- Returns the count after this request.
--
-- Redis runs a script as one command: nothing else runs in between, and if the client dies the
-- script still runs to the end. So the counter never exists without a TTL.
local count = redis.call('INCR', KEYS[1])
if count == 1 then
  redis.call('EXPIRE', KEYS[1], ARGV[1])
end
return count
```

### Step 2: call it, with the window in the key

Replace the body of `RedisFixedWindow` (keep the constructor and fields):

```java
static final RedisScript<Long> SCRIPT = RedisScript.of(new ClassPathResource("scripts/fixed-window.lua"), Long.class);

@Override
public Decision tryAcquire(String subject, Policy policy) {
    long windowMillis = policy.window().toMillis();
    long now = clock.millis();
    long start = now - Math.floorMod(now, windowMillis);
    // The window comes from the application's clock and is part of the key. Every instance
    // agrees on which minute it is, and the next minute is a new key whatever happens to this one.
    String key = "ratelimit:fixed:" + subject + ":" + (start / 1000);

    // INCR and EXPIRE in one script: Redis runs it as one step, so there is no moment where the
    // counter exists without a TTL.
    long count = redis.execute(SCRIPT, List.of(key), String.valueOf(policy.window().toSeconds()));
    faults.afterCount(key);

    long reset = Decision.ceilSeconds(start + windowMillis - now);
    if (count > policy.limit()) {
        return Decision.rejected(reset, reset);
    }
    return Decision.allowed(policy.limit() - count, reset);
}
```

Imports: `java.util.List`, `org.springframework.core.io.ClassPathResource` and
`org.springframework.data.redis.core.script.RedisScript`.

Two protections, on purpose:

- **Atomic.** `INCR` and `EXPIRE` happen in one script. The crash hook now runs after both.
- **The window is in the key**, worked out from the application's clock: `ratelimit:fixed:key-a:1767268800`
  is the minute that starts at 12:00:00 on 1 January 2026. The TTL is now only clean-up. Even a key
  that somehow lost its TTL could block one minute, not for ever, because 12:01 is a new key.

### After

```bash
./check 3                 # 4 of 4 pass
./demo --scenario crash
```

```
  12:00:00  request 1          <- 500 (the instance crashed right after counting it)
  12:00:00  requests 2 to 101  <- 99 x 200, 1 x 429

  Limiter keys in Redis:
    ratelimit:fixed:key-a:1767268800         count 101   TTL 59 s

  12:01:00  one minute later, request 102  <- 200

RESULT: OK. Every limiter key has a TTL, and a minute later key A is served again.
```

The crashed request still counts (the script ran to the end before the "crash"). That is the right
side to err on.

### Inspect: the script cache

`./inspect` now shows the key with a TTL, and the script:

```
LUA SCRIPTS (src/main/resources/scripts, called with EVALSHA)
  script            sha1                                      in the Redis script cache
  ----------------  ----------------------------------------  ----------------------------------
  fixed-window.lua  342d4c941811e508f2794dab90992f0a497f1cf2  yes
```

Redis names every script by the SHA1 of its text. Spring sends `EVALSHA 342d4c...` with the key and
the argument; only if Redis answers `NOSCRIPT` does it send the whole script once with `EVAL`. With
`redis-cli MONITOR` you would see exactly that, followed by the commands the script ran, marked
`lua`:

```
"EVALSHA" "342d4c941811e508f2794dab90992f0a497f1cf2" "1" "ratelimit:fixed:key-a:1767268800" "60"
"EVAL" "-- Fixed window counter, in one atomic step.\n--\n-- KEYS[1]  the counter for ...
[0 lua] "INCR" "ratelimit:fixed:key-a:1767268800"
[0 lua] "EXPIRE" "ratelimit:fixed:key-a:1767268800" "60"
```

### Other ways to make it atomic

- `MULTI`, `INCR key`, `EXPIRE key 60 NX`, `EXEC`. `NX` (Redis 7 and later) sets the TTL only if the
  key has none, so every request can send it. A transaction cannot look at the `INCR` result before
  deciding what to do next, which is fine here and not enough for a token bucket.
- `SET key 0 EX 60 NX`, then `INCR key`. A crash in between leaves a key at 0 with a TTL. But if the
  key expires between the two commands, `INCR` creates a new key without one. Rare, not impossible.
- A script has no gaps at all. The price: Redis is single-threaded, so a script must be short.

---

## Task 4: The Boundary Burst, and a Token Bucket

### Before

```bash
./demo --scenario boundary
```

```
  12:00:59  100 requests  <- 100 x 200
  12:01:00  100 requests  <- 100 x 200

  Redis: ratelimit:fixed:key-a:1767268800         string     61 bytes
  Redis: ratelimit:fixed:key-a:1767268860         string     61 bytes
  Redis memory used by key A's limiter: 122 bytes

RESULT: BURST. limit 100 per minute, 200 served between 12:00:59 and 12:01:00.
```

```
          window 12:00:00 - 12:00:59          window 12:01:00 - 12:01:59
 |--------------------------------------xxx|xxx--------------------------------------|
                                        100 100
```

Each window is within its limit. Together they let 200 requests through in one second. A fixed
window resets all at once, so a client that knows where the boundary is gets twice the limit. Your
backend sized for "100 a minute" gets 200 in a second.

### The token bucket

Every client has a bucket that holds up to 100 tokens (the **capacity**: the biggest burst you
allow). Tokens drip back in at 100 per minute (the **refill rate**: the steady limit). A request
takes a token. No token, 429. You never store a timer: you store how many tokens there were and
when, and work out the rest from the time that has passed.

### Step 1: write the script

Replace `src/main/resources/scripts/token-bucket.lua` with:

```lua
-- KEYS[1] the bucket (a hash: tokens, ts). ARGV: capacity, ms to refill it completely, now in ms.
-- Returns {allowed (1 or 0), whole tokens left, ms until the next whole token drips in}.
local capacity = tonumber(ARGV[1])
local refill_ms = tonumber(ARGV[2])
local now = tonumber(ARGV[3])
local bucket = redis.call('HMGET', KEYS[1], 'tokens', 'ts')
local tokens = tonumber(bucket[1])
local ts = tonumber(bucket[2])
if tokens == nil then
  -- A new client starts with a full bucket.
  tokens = capacity
  ts = now
end
-- Add the tokens that dripped in since last time, but never more than the capacity.
if now > ts then
  tokens = math.min(capacity, tokens + (now - ts) * capacity / refill_ms)
  ts = now
end
local allowed = 0
if tokens >= 1 then
  tokens = tokens - 1
  allowed = 1
end
redis.call('HSET', KEYS[1], 'tokens', tostring(tokens), 'ts', tostring(ts))
-- An untouched bucket is full again after refill_ms: then it can simply be deleted.
redis.call('PEXPIRE', KEYS[1], refill_ms)
local whole = math.floor(tokens)
local next_token = 0
if tokens < capacity then
  next_token = math.ceil((whole + 1 - tokens) * refill_ms / capacity)
end
return {allowed, whole, next_token}
```

`RedisTokenBucket` already calls it with the capacity (the plan's limit), the refill time (the
window, 60,000 ms) and `clock.millis()`. Nothing to change in Java.

Why this has to be one script: read the bucket, work out the tokens, take one, write it back. As
separate commands, three instances could all read "1 token" and all take it.

### Step 2: make it the default

In `application.properties`, replace `ratelimit.strategy=none` and the Task 4 comment above it with
`ratelimit.strategy=token-bucket`.

### After

```bash
./check 4                 # 6 of 6 pass
./demo --scenario boundary --strategy token-bucket
```

```
  12:00:59  100 requests  <- 100 x 200
  12:01:00  100 requests  <- 1 x 200, 99 x 429

  Redis: ratelimit:bucket:key-a                   hash       96 bytes

RESULT: OK. limit 100 per minute, 101 served between 12:00:59 and 12:01:00.
```

The full bucket allowed the burst of 100, once. One second later 1.67 tokens had dripped back: one
request. The test called "Fixed window ... documents the burst" passes too: it pins down the
problem you just fixed. And `./demo` now uses the token bucket:

```
RESULT: OK. limit 100, 1 instance served 100, 400 got 429. Keys B and C: 10 of 10 served, slowest 1077 ms.
```

### Inspect: what the bucket holds

```bash
./inspect
```

```
  key                     type  ttl   bytes  value
  ----------------------  ----  ----  -----  --------------------------------------
  ratelimit:bucket:key-a  hash  57 s  96     tokens 0.667, last refill 12:01:00.000
```

0.667 tokens: 1.667 dripped in during the second, the one served request took 1. The bucket keeps
the fraction, so nothing is lost between calls.

**The time is an argument.** The script never asks Redis what time it is. That is why the tests can
move the clock, and why the demo can print 12:00:59. In production you could call
`redis.call('TIME')` inside the script instead, so that every instance uses Redis's one clock and a
server whose clock is two seconds off cannot give its clients two seconds of extra tokens. The cost
is that time can then only be tested by waiting. Either is defensible; know which one you chose.

### Compare: the sliding log

`RedisSlidingLog` was already in the project: a sorted set per client with one entry per served
request, scored by its time.

```bash
./demo --scenario boundary --strategy sliding-log
```

```
  12:01:00  100 requests  <- 100 x 429

  Redis: ratelimit:log:key-a                      zset     4853 bytes
  Redis memory used by key A's limiter: 4853 bytes

RESULT: OK. limit 100 per minute, 100 served between 12:00:59 and 12:01:00.
```

Exact: never more than 100 in any 60 seconds. And 4,853 bytes for one client against 96 for the
bucket, about 48 bytes per request in the window. The pro plan (1,000 a minute) costs about 48 KB
per client. A **sliding counter** (this window's count plus last window's count weighted by how
much of it still overlaps) is the cheap middle way: two counters, close to exact.

---

## Task 5: Answer 429 Properly, and Back Off

### Before

```bash
./demo --scenario retries
```

```
  A 429, as the client sees it:
    HTTP 429
    Retry-After: (missing)
    RateLimit-Policy: (missing)
    RateLimit: (missing)
    Content-Type: text/plain;charset=ISO-8859-1
    Too many requests

  12:00:00  call  1  requests sent 10  waited   0.0 s  <- 429
  ...
  12:00:00  call 10  requests sent 10  waited   0.0 s  <- 429

RESULT: RETRY STORM. 10 calls sent 100 requests in the same instant: 0 served, 100 got 429.
```

The server says "too many" and not when to come back. The client library retries straight away, 10
times. A client that is over its limit now sends ten times as much, and every rejected request
still costs the server a Redis call. Multiply by every customer whose script hit the limit at the
same time.

### Step 1: what the server sends

In `RateLimitFilter`, add a constant under `CLIENT`:

```java
static final String QUOTA_EXCEEDED = "https://iana.org/assignments/http-problem-types#quota-exceeded";
```

Then replace the `if (!decision.allowed()) { ... }` block with:

```java
// Task 5: tell every client where it stands, in the fields of the IETF RateLimit draft.
if (decision.remaining() >= 0) {
    long window = policy.window().toSeconds();
    response.setHeader("RateLimit-Policy", "\"" + policy.name() + "\";q=" + policy.limit() + ";w=" + window);
    response.setHeader("RateLimit", "\"" + policy.name() + "\";a=" + decision.remaining()
            + ";w=" + Math.max(1, decision.windowSeconds()));
}

if (!decision.allowed()) {
    stats.record(client, "rejected");
    // Task 5: 429, when to come back, and a body a program can read.
    response.setHeader("Retry-After", String.valueOf(decision.retryAfterSeconds()));
    problem(response, 429, QUOTA_EXCEEDED,
            "Request cannot be satisfied as assigned quota has been exceeded",
            "The " + policy.name() + " plan allows " + policy.limit() + " requests per "
                    + policy.window().toSeconds() + " seconds. Retry after "
                    + decision.retryAfterSeconds() + " seconds.",
            ",\"violated-policies\":[\"" + policy.name() + "\"]");
    return;
}
```

- **`Retry-After`** (RFC 9110): seconds until a request can succeed. For the token bucket, the
  time until the next token, rounded up.
- **`RateLimit-Policy` and `RateLimit`** come from the IETF draft
  [draft-ietf-httpapi-ratelimit-headers](https://datatracker.ietf.org/doc/draft-ietf-httpapi-ratelimit-headers/),
  version 12 (November 2026). **It is still an Internet-Draft**, so names can change.
  `RateLimit-Policy` is the quota (`q`) per window (`w`, seconds); `RateLimit` is what is available
  now (`a`) and the seconds within which no more than that can be used (`w`). Earlier drafts used
  `r` and `t`; many APIs still send the never-standardised `X-RateLimit-Limit`/`-Remaining`/`-Reset`.
- **The body** is `application/problem+json` (RFC 9457) with the draft's `quota-exceeded` problem
  type and `violated-policies`, so a program can tell "over quota" from any other 429.

The headers go on every response, so a well-behaved client can slow down before it hits the wall.

### Step 2: a client that waits

In `client/QuotesClient.java`, replace `MAX_ATTEMPTS = 10` with:

```java
public static final int MAX_ATTEMPTS = 3;
static final Duration BASE_BACKOFF = Duration.ofMillis(500);   // doubles on every attempt
static final Duration MAX_WAIT = Duration.ofSeconds(30);       // never wait longer for one retry
```

and replace the `quote` method with:

```java
public Result quote(String symbol) {
    for (int attempt = 1; ; attempt++) {
        Transport.Response response = transport.get("/api/quotes/" + symbol);
        if (!retryable(response.status()) || attempt == MAX_ATTEMPTS) {
            return new Result(response.status(), response.body(), attempt);
        }
        // Task 5: wait before trying again. The server's Retry-After first; if it sent none,
        // exponential backoff with full jitter, so clients that failed together do not all come
        // back at the same moment.
        Optional<Duration> serverSaid = retryAfter(response);
        Duration wait = serverSaid.isPresent() ? serverSaid.get() : backoff(attempt);
        if (wait.compareTo(MAX_WAIT) > 0) {
            return new Result(response.status(), response.body(), attempt);
        }
        sleeper.sleep(wait);
    }
}

/** 429 and 503 mean "not now". A 400 or a 401 will fail again, however often you send it. */
private static boolean retryable(int status) {
    return status == 429 || status == 503;
}

private static Optional<Duration> retryAfter(Transport.Response response) {
    try {
        return Optional.ofNullable(response.retryAfter())
                .map(String::strip)
                .map(Long::parseLong)
                .map(Duration::ofSeconds);
    } catch (NumberFormatException e) {
        // Retry-After can also be an HTTP date. This server never sends one: fall back to backoff.
        return Optional.empty();
    }
}

/** Full jitter: a random wait between 0 and 500 ms, 1 s, 2 s, ... for attempt 1, 2, 3, ... */
private Duration backoff(int attempt) {
    long ceiling = BASE_BACKOFF.toMillis() << (attempt - 1);
    return Duration.ofMillis((long) (ceiling * random.getAsDouble()));
}
```

Import `java.util.Optional`. The `Sleeper` is how the client waits: in real use it sleeps, in the
tests it writes the wait down, and in the demo it moves the clock.

**Why jitter?** A thousand clients that all got a 429 at 12:00:00 with `Retry-After: 1` all come
back at 12:00:01: another spike. When the server gives no `Retry-After`, a random wait between 0
and the backoff ceiling spreads them out. The draft warns about the same thing for `Retry-After`
itself, and a server can add a little jitter to the value it sends. The retry rules from
[`02-timeouts-retries-circuit-breakers`](../02-timeouts-retries-circuit-breakers/) apply here too.

### After

```bash
./check 5                 # 6 of 6 pass
./demo --scenario retries
```

```
  A 429, as the client sees it:
    HTTP 429
    Retry-After: 1
    RateLimit-Policy: "free";q=100;w=60
    RateLimit: "free";a=0;w=1
    Content-Type: application/problem+json;charset=UTF-8
    {"type":"https://iana.org/assignments/http-problem-types#quota-exceeded","title":"Request cannot be satisfied ...

  12:00:01  call  1  requests sent  2  waited   1.0 s  <- 200
  12:00:02  call  2  requests sent  2  waited   1.0 s  <- 200
  12:00:02  call  3  requests sent  1  waited   0.0 s  <- 200
  ...
  12:00:07  call 10  requests sent  2  waited   1.0 s  <- 200

RESULT: OK. 10 calls sent 17 requests and waited 7.0 s in total, as Retry-After asked: 10 served, 7 got 429.
```

17 requests instead of 100, and all 10 calls succeeded. Some calls needed no wait at all: after a
one-second wait 1.67 tokens had dripped in, so the next call found one left over.

---

## Task 6: What to Limit On, and Where

### Before

```bash
./demo --scenario spoof
./demo --scenario plans
./demo --scenario redis-down
```

```
RESULT: BYPASSED. limit 10 per address, 30 of 30 served: each made-up X-Forwarded-For got its own allowance.

  key C   pro    1000   150           100              50  "free";q=100;w=60
RESULT: WRONG PLAN. key C is on the pro plan (1000 per minute) but got 100 of 150.

RESULT: BROKEN. Redis is down and 20 of 20 requests got 500: nobody decided what should happen, so the limiter took the API down with it.
```

Three separate mistakes.

### Step 1: who is the client?

`ClientAddress.of` returns the first value of `X-Forwarded-For` whenever there is one: plain text
the client sends. Each made-up address got a fresh allowance of 10.

`request.getRemoteAddr()` is whoever opened the TCP connection; it cannot be faked (the reply would
never reach a fake address). Behind your own load balancer that is the load balancer, which appends
the address it saw to `X-Forwarded-For`. In `198.51.100.1, 203.0.113.7` only the **right-most**
value was written by someone you trust. The left-most was written by the client.

Replace the `of` method in `ClientAddress` with:

```java
public String of(HttpServletRequest request) {
    String peer = request.getRemoteAddr();
    String forwardedFor = request.getHeader("X-Forwarded-For");
    if (!trustedProxies.contains(peer) || forwardedFor == null || forwardedFor.isBlank()) {
        return peer;
    }
    String[] hops = forwardedFor.split(",");
    for (int i = hops.length - 1; i >= 0; i--) {
        String hop = hops[i].strip();
        if (!hop.isEmpty() && !trustedProxies.contains(hop)) {
            return hop;
        }
    }
    return peer;
}
```

`ratelimit.trusted-proxies` is empty here: nothing in front of the app is trusted. In Spring Boot
you can also let Tomcat do this (`server.forward-headers-strategy=native` and its internal-proxies
setting); the rule is the same.

Even done right, an address is a poor identity. A whole office behind one NAT shares one address
and one limit. With IPv6 a single customer can have billions of addresses, so per-address limits
are usually applied to a prefix such as a /64. Limit per API key whenever there is one; keep the
per-address limit small, for anonymous traffic only.

### Step 2: the plan

In `RateLimitFilter`, the limit is always the free plan's. Replace

```java
// Written when there was only one plan.
policy = plans.policyFor("free");
```

with

```java
// Task 6: the limit depends on the plan the key is on.
policy = plans.policyFor(plan.get());
```

### Step 3: Redis is down

`limiter.tryAcquire(...)` throws when Redis cannot be reached, and nothing catches it: 500. In
`RateLimitFilter`, import `org.slf4j.Logger`, `org.slf4j.LoggerFactory` and
`org.springframework.dao.DataAccessException`, add a logger under `QUOTA_EXCEEDED`:

```java
private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
```

and replace `Decision decision = limiter.tryAcquire(subject, policy);` with:

```java
Decision decision;
try {
    decision = limiter.tryAcquire(subject, policy);
} catch (DataAccessException e) {
    // Task 6: Redis is down or too slow. Decide on purpose instead of answering 500.
    if (properties.onRedisFailure() == FailureMode.OPEN) {
        log.warn("Rate limiter unavailable, failing open: serving {} without a limit ({})", client, e.getMessage());
        stats.record(client, "failedOpen");
        request.setAttribute(CLIENT, client);
        chain.doFilter(request, response);
    } else {
        log.warn("Rate limiter unavailable, failing closed: refusing {} ({})", client, e.getMessage());
        stats.record(client, "failedClosed");
        response.setHeader("Retry-After", "1");
        problem(response, 503, "about:blank", "Rate limiter unavailable",
                "Requests are refused while the rate limiter cannot be reached. Try again shortly.", "");
    }
    return;
}
```

Spring Data Redis turns Lettuce's errors into `DataAccessException`s: a refused connection, a
connection lost mid-way and a command timeout all arrive as one of its subclasses.

### After

```bash
./check 6                 # 5 of 5 pass
./demo --scenario spoof
./demo --scenario plans
./demo --scenario redis-down
./demo --scenario redis-down --on-redis-failure closed
```

```
RESULT: OK. limit 10 per address, 10 of 30 served, 20 got 429: X-Forwarded-For from a peer that is not your proxy is ignored.

  key C   pro    1000   150           150               0  "pro";q=1000;w=60
RESULT: OK. key A (free): 100 of 150 served. key C (pro): 150 of 150 served.

RESULT: FAIL-OPEN. Redis is down: 20 of 20 served, without any limit. The API stays up and is unprotected.

  First answer: HTTP 503, Retry-After: 1  {"type":"about:blank","title":"Rate limiter unavailable","status":503,"detail":"Requests a...
RESULT: FAIL-CLOSED. Redis is down: 20 of 20 got 503 with Retry-After. The API is protected and down.
```

`./check` should now print 30 passes and no failures.

### Inspect: open or closed?

Neither is correct in general. Both are better than an accidental 500, because someone chose.

- **Fail open** for this read-only quotes API: an hour without limits costs capacity, not money.
  Alert on the `failedOpen` count that `./inspect` shows.
- **Fail closed** where abuse is the danger: login (password guessing), SMS or email (cost), payments.
- **A local fallback**: while Redis is down, each instance limits in memory at the limit divided by
  the number of instances. Roughly right.

The demo points the instance at a port where nothing listens, which is what it sees when the Redis
container is stopped. A Redis that is **slow** is worse: try `docker pause rate-limiting-redis`
and call the API. Every request now waits for `spring.data.redis.timeout` (2 s in
`application.properties`) before it fails open, and `RequestStats` waits again: about 4 seconds
for a quote. Give the limiter a short timeout of its own. `docker unpause rate-limiting-redis`
afterwards.

---

## Task 7: Compare, and Decide Where the Limiter Lives

### Step 1 and 2: the numbers

| | in-memory | fixed-window | sliding-log | token-bucket |
|---|---|---|---|---|
| 3 instances, limit 100: served | 300 | 100 | 100 | 100 |
| 12:00:59 + 12:01:00: served | 200 | 200 | 100 | 101 |
| Redis memory per client | none | 61 bytes per window | 4,853 bytes | 96 bytes |
| Survives a crash mid-request | n/a | after Task 3 | yes (one script) | yes (one script) |

### Step 3: limited, and still slow

```bash
./demo --requests 2000
```

Key A gets 100, and keys B and C still wait behind those 100 for about a second. A rate limit caps
how much each client takes; it does not reserve capacity for anyone. If 100 requests a minute per
key is more than the engine can absorb when many keys burst together, you also need a concurrency
limit (a bulkhead, per client or per plan), load shedding, or more capacity.

### Step 4: where the limiter lives

| Where | Knows | Good for |
|---|---|---|
| CDN, load balancer, gateway | IP, path, maybe an API key | Cheap per-IP limits against floods; stops traffic before it costs you anything |
| API gateway that understands keys | key, plan | Per-key quotas for many services in one place |
| The application | user, tenant, plan, the cost of each endpoint | Business limits: "10 exports an hour", "1 password reset a minute" |

Most systems use more than one: a coarse per-IP limit at the edge, per-key or per-plan limits in a
gateway or the application, all backed by a shared store.

### How to say it in an interview

> "I would limit per API key, not per IP, because IPs are shared behind NATs and cheap to rotate,
> and I would only trust X-Forwarded-For from my own proxy. The state goes in Redis so every
> instance shares it; an in-memory counter gives you the limit times the number of instances. The
> check is one Lua script, because a read-decide-write over several commands can be interrupted:
> INCR then EXPIRE leaves a counter without a TTL if the process dies in between, and that client
> is locked out for good. I would use a token bucket: a capacity for bursts and a refill rate for
> the steady limit, so there is no double burst at a window boundary like with a fixed window, and
> only two numbers per client instead of a log. Over the limit, I answer 429 with Retry-After and
> the RateLimit headers from the IETF draft, and the client backs off with jitter. And I decide up
> front what happens when Redis is down: fail open for a read API, fail closed for something like
> login."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
