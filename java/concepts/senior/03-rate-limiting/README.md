# Rate Limiting — Per Key, in Redis, Without the Boundary Burst

> **In `start/`, `./check` FAILS on purpose: 6 of 30 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2 to 6 turn the other 24 green.

A public quotes API hands out API keys. One customer's script goes wrong and sends 500 requests at
once. Every one of them is served, and every other customer waits in line behind them: a 20 ms
quote takes three and a half seconds. This project lets you watch that happen, then build the
limiter a senior engineer is expected to explain in an interview, and watch each of the obvious
versions fail first:

- a counter in memory, which works on one instance and hands out three times the limit on three;
- a counter in Redis with `INCR` then `EXPIRE`, which locks a customer out for good if the process
  dies between the two commands;
- a fixed window, which lets 200 requests through in one second when the limit is 100 a minute;
- a `429` with no `Retry-After`, and a client that retries straight away;
- a limit per IP address that anybody bypasses with a made-up `X-Forwarded-For`;
- a limiter that answers `500` for everything the moment Redis goes away.

It answers the interview questions that separate a senior answer from a junior one:

- "Design a rate limiter for a public API."
- "Why not a counter in a `ConcurrentHashMap`?"
- "Fixed window, sliding window or token bucket: what is the difference, and which would you use?"
- "Why does the Redis version need a Lua script?"
- "What do you send back when a client is over its limit?"
- "Do you limit per IP or per user? Where does the limiter live: gateway or application?"
- "Redis is down. Do you let everyone through or nobody?"

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring MVC), Spring Data Redis (Lettuce), Lua scripts in Redis
- **Redis 8** in Docker
- JUnit 5, AssertJ, Testcontainers, Awaitility

No database: everything the limiter knows lives in Redis.

## What you need

- JDK 25
- Docker, running

You do not need `redis-cli`: the tools below talk to Redis from Java.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Redis on port 6391
./demo                    # key A sends 500 requests at once: how many are served?
./check                   # 6 of 30 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts one or more instances of the real application, all sharing one Redis, sends requests at
them over HTTP the way a load balancer would, and prints who got served. The instances share a
clock that only the demo moves, so "one minute later" takes no time and every run prints the same
times. Every run starts with an empty Redis. Ends with a `RESULT` line.

```
./demo                                          key A floods the API; keys B and C arrive just after
./demo --strategy in-memory --instances 3       the same, with 3 instances behind a load balancer
./demo --scenario crash                         the instance dies between counting and setting the TTL
./demo --scenario boundary                      100 requests at 12:00:59, 100 more at 12:01:00
./demo --scenario retries                       a client that keeps getting 429: does it wait?
./demo --scenario spoof                         no API key, a made-up X-Forwarded-For on every request
./demo --scenario plans                         a free key and a pro key, 150 requests each
./demo --scenario redis-down                    the instance cannot reach Redis
./demo --scenario redis-down --on-redis-failure closed
./demo --requests 1000                          more requests
./demo --help
```

`--strategy` picks the limiter: `none`, `in-memory`, `fixed-window`, `sliding-log` or `token-bucket`.

### `./inspect` — look inside Redis

Lists every limiter key with its type, TTL, size in bytes and value, and warns about any key with
TTL -1 (one Redis will never delete). Shows how many requests each client had served and rejected,
across all instances, and the Lua scripts with the SHA1 that Redis caches them under. Run it after
`./demo`; `./inspect --watch` refreshes every second for a minute.

### `./check` — are the acceptance criteria met?

`./check 3` runs the tests for Task 3 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.** They run against a
real Redis (Testcontainers). Time comes from a test clock that the limiters pass to their Lua
scripts, so no test ever sleeps to reach the next minute, and no test measures time.

## The code

```
start/src/main/java/com/amigoscode/ratelimit/
├── ratelimit/
│   ├── RateLimitFilter.java       runs before every /api/** request: who, which policy, 429. Tasks 5 and 6
│   ├── InMemoryFixedWindow.java   a counter in this JVM. Task 2
│   ├── RedisFixedWindow.java      a counter in Redis. THE BUG IS HERE (Task 3)
│   ├── RedisTokenBucket.java      calls scripts/token-bucket.lua, which you write in Task 4
│   ├── RedisSlidingLog.java       a sorted set per client. Already written, for comparison
│   ├── ClientAddress.java         who is behind a request without an API key. Task 6
│   ├── Plans.java                 API keys, plans and their limits
│   └── RateLimitConfig.java       picks the limiter from ratelimit.strategy; the Clock bean
├── client/
│   └── QuotesClient.java          the client library a customer uses: what it does after a 429. Task 5
├── quote/                         GET /api/quotes/{symbol} and the quote engine (4 workers, 20 ms each)
└── demo/                          the demo and inspect tools. Nothing to change here
start/src/main/resources/scripts/  the Lua scripts Redis runs
```

API keys (dev-only placeholders, in `application.properties`): `key-a` and `key-b` are on the free
plan (100 requests a minute), `key-c` is on the pro plan (1,000). Requests without a key get 10 a
minute per client address.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: one key floods the API | `./check 1` (passes: it documents the problem) |
| 2 | A limit in memory, and why three instances leak it | `./check 2` |
| 3 | A shared limit in Redis: the `INCR`/`EXPIRE` race, and a Lua script | `./check 3` |
| 4 | The boundary burst, and a token bucket | `./check 4` |
| 5 | Answer 429 properly: `Retry-After`, the RateLimit headers, a client that backs off | `./check 5` |
| 6 | What to limit on and where: per key not per IP, plans, fail open or fail closed | `./check 6` |
| 7 | Compare, and decide where the limiter lives | you answer questions |

Each task ends with an inspection: run `./demo` and `./inspect` again and explain what changed.

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 30 of 30.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the problems and the fixes</summary>

**No limit (Task 1).** Nothing stops one key. The quote engine serves requests first come, first
served, so everyone who arrives after a flood waits for all of it.

**In memory (Task 2).** A `ConcurrentHashMap` of windows, updated with `compute()` so the
read-and-update for one key is atomic. Correct on one instance. Behind a load balancer every
instance has its own map: 3 instances, limit 100, 300 served.

**The `INCR`/`EXPIRE` race (Task 3).** `INCR` then, if the count is 1, `EXPIRE` is two commands. If
the process dies between them, the key never gets a TTL and its count never resets: the client is
locked out for good (`TTL -1`). Fix: one Lua script does both, and Redis runs a script as one
step. The window also moves into the key name, taken from the application's clock, so even a key
without a TTL could only block one minute.

**The boundary burst (Task 4).** A fixed window resets all at once: 100 requests at 12:00:59 and
100 at 12:01:00 all pass. A token bucket in Lua (capacity 100, refilled at 100 a minute) lets the
same burst through once, then one request every 0.6 s: 101 served. The time is a script argument,
never read inside Redis. A sliding log is exact too, at about 48 bytes per request instead of 96
bytes per client.

**Responding (Task 5).** `429` with `Retry-After`, the IETF draft fields `RateLimit-Policy:
"free";q=100;w=60` and `RateLimit: "free";a=0;w=1` (draft-ietf-httpapi-ratelimit-headers-12, still
an Internet-Draft), and an `application/problem+json` body of type `quota-exceeded`. The client
waits `Retry-After`, uses exponential backoff with full jitter when there is none, and stops after
3 attempts.

**Who and where (Task 6).** Limit per API key. Without one, per client address, and
`X-Forwarded-For` only from your own proxy, read from the right. The limit comes from the key's
plan. When Redis is down, decide: fail open (serve without a limit) or fail closed (`503` with
`Retry-After`), never an accidental `500`.

| | Fixed window | Sliding log | Token bucket |
|---|---|---|---|
| Redis state per client | one counter | one entry per request in the window | two numbers |
| Memory per client, limit 100 | 61 bytes | 4,853 bytes | 96 bytes |
| Worst case in one second | 2 x the limit | the limit | the capacity, then the refill rate |
| Bursts | the whole limit, twice at the boundary | the whole limit | up to the capacity, on purpose |
| Use it when | a rough cap is enough | the limit must be exact and is small | almost always: a burst allowance and a steady rate |

</details>
