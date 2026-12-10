# Guided Tasks — Rate Limiter

The same four tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/rate-limiter` branch, in the order you build
it. Type it rather than paste it if you can: the point is to understand each line well enough to
explain it in an interview. Budget **about an hour and a half** for all four tasks and the questions.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/rate-limiter
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the project compiles. The other is the disabled starter test for Task 1.

**Where things go.** Production code goes in `src/main/java/com/amigoscode/ratelimit/`: you will
finish `RateLimiter.java` and add `TokenBucket.java`. Tests go in
`src/test/java/com/amigoscode/ratelimit/`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total.

**The design in one paragraph.** Each client has a bucket of tokens. A call takes one token; no
token, no entry. Tokens drip back in at a fixed rate, up to the bucket size. So a client can burst
up to the bucket size, and after that gets the refill rate on average. `RateLimiter` keeps one
`TokenBucket` per client id in a map. `TokenBucket` holds the token count and does the maths.

---

## Task 1: Fixed Budget (20 min)

**The idea:** a new client starts with a full bucket of N tokens. Each call takes one. When the
bucket is empty, every call is refused. No refill yet: that is Task 2.

### Step 1: the bucket

Create `src/main/java/com/amigoscode/ratelimit/TokenBucket.java`:

```java
package com.amigoscode.ratelimit;

/**
 * One client's bucket. Refill is computed lazily from the elapsed time, so there is no
 * background thread and nothing to schedule: the bucket is only ever touched by tryAcquire.
 * Mutable state is guarded by the bucket's own monitor, so clients never contend with each
 * other, only with themselves.
 */
final class TokenBucket {

    private final int capacity;
    private final double refillPerNano;
    private double tokens;        // guarded by this
    private long lastRefillNanos; // guarded by this

    TokenBucket(int capacity, double refillPerSecond, long nowNanos) {
        this.capacity = capacity;
        this.refillPerNano = refillPerSecond / 1_000_000_000.0;
        this.tokens = capacity;   // a new client starts with a full bucket
        this.lastRefillNanos = nowNanos;
    }

    synchronized boolean tryAcquire(long nowNanos) {
        if (tokens >= 1.0) {
            tokens -= 1.0;
            return true;
        }
        return false;
    }
}
```

- `tokens` is a `double`, not an `int`. In Task 2 time adds a fraction of a token at a time (0.8 of a
  token after 0.4 seconds at 2 per second), so the count must hold fractions.
- `refillPerNano` and `lastRefillNanos` are not used yet. Task 2 uses them. Your IDE will say so;
  ignore it for now.
- The class and its constructor are package-private (no `public`). Only `RateLimiter` uses it.
- `synchronized` is there from the start. Task 4 shows what happens without it.

### Step 2: the limiter

Replace the whole of `RateLimiter.java` with:

```java
package com.amigoscode.ratelimit;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Token-bucket rate limiter, one bucket per client.
 *
 * <p>Time comes from an injected {@link Clock}, so tests move it with a fake instead of
 * sleeping. Buckets are created with {@code computeIfAbsent}, so two first-time calls for the
 * same client cannot create two buckets. The follow-up question is what happens to this map
 * with millions of clients: evict idle buckets (a scheduled sweep or an LRU), or move the
 * bucket into Redis with a TTL so every instance of the service shares it.
 */
public final class RateLimiter {

    private final int bucketSize;
    private final double refillPerSecond;
    private final Clock clock;
    private final Map<String, TokenBucket> buckets = new ConcurrentHashMap<>();

    public RateLimiter(int bucketSize, double refillPerSecond, Clock clock) {
        if (bucketSize <= 0) throw new IllegalArgumentException("bucket size must be positive");
        // NaN < 0 is false, so a plain "< 0" check would let NaN through, and NaN tokens never refill.
        if (!Double.isFinite(refillPerSecond) || refillPerSecond < 0) {
            throw new IllegalArgumentException("refill rate must be a finite number, zero or more");
        }
        this.bucketSize = bucketSize;
        this.refillPerSecond = refillPerSecond;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public boolean tryAcquire(String clientId) {
        if (clientId == null || clientId.isBlank()) throw new IllegalArgumentException("client id must not be blank");
        long now = nanos(clock.instant());
        TokenBucket bucket = buckets.computeIfAbsent(clientId, id -> new TokenBucket(bucketSize, refillPerSecond, now));
        return bucket.tryAcquire(now);
    }

    private static long nanos(Instant instant) {
        return instant.getEpochSecond() * 1_000_000_000L + instant.getNano();
    }
}
```

Four things to notice:

- **Bad configuration fails in the constructor**, not on the first call. A bucket size of 0 would
  refuse everyone for ever; a negative rate would take tokens away.
- **`Double.isFinite`**. A `double` can be `NaN` ("not a number", for example `0.0 / 0.0`), and
  every comparison with `NaN` is `false`. So `NaN < 0` is `false`, and a plain `refillPerSecond < 0`
  check lets `NaN` in. You will see that below.
- **Time comes from the `Clock`**, never from `System.currentTimeMillis()`. In a test you pass a
  clock you control. `nanos` turns the clock's `Instant` into one `long` count of nanoseconds, so the
  bucket only has to subtract two numbers.
- **The map is a `ConcurrentHashMap` and the bucket is made with `computeIfAbsent`.** Many threads
  will call `tryAcquire` at once, and the first call for a client must create exactly one bucket.
  Task 4 proves it.

### Step 3: a clock the test can move

Tasks 2 to 4 need to move time forward without sleeping. Write the clock now, so every test uses the
same one.

Create `src/test/java/com/amigoscode/ratelimit/MutableClock.java`:

```java
package com.amigoscode.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock the test moves by hand. This is why the limiter takes a Clock. */
final class MutableClock extends Clock {

    private volatile Instant now;

    MutableClock(Instant start) {
        this.now = start;
    }

    void advance(Duration by) {
        now = now.plus(by);
    }

    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return now; }
}
```

`Clock` is an abstract class in `java.time`. It asks for three methods; `instant()` is the one that
matters. `advance` moves time by any amount, even backwards (a negative `Duration`). `now` is
`volatile` so that a change made by the test thread is seen by every other thread.

### Step 4: the tests

Replace the whole of `RateLimiterTest.java` with:

```java
package com.amigoscode.ratelimit;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimiterTest {

    MutableClock clock;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-09-19T10:00:00Z"));
    }

    @Nested
    class Story1FixedBudget {

        @Test
        void allowsUpToBucketSizeThenRejects() {
            RateLimiter limiter = new RateLimiter(3, 0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isFalse();
            assertThat(limiter.tryAcquire("alice")).isFalse();
        }

        @Test
        void rejectsBadConfiguration() {
            assertThatThrownBy(() -> new RateLimiter(0, 1, clock)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RateLimiter(-1, 1, clock)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RateLimiter(1, -1, clock)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RateLimiter(1, 1, null)).isInstanceOf(NullPointerException.class);
        }

        /** NaN < 0 is false, so a plain "rate < 0" check lets NaN in, and then nothing ever refills. */
        @Test
        void rejectsARefillRateThatIsNotAFiniteNumber() {
            assertThatThrownBy(() -> new RateLimiter(1, Double.NaN, clock)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RateLimiter(1, Double.POSITIVE_INFINITY, clock)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void rejectsAMissingOrBlankClientId() {
            RateLimiter limiter = new RateLimiter(1, 1, clock);
            assertThatThrownBy(() -> limiter.tryAcquire(null)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> limiter.tryAcquire("")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> limiter.tryAcquire(" ")).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
```

Every test gets a new `clock` (`@BeforeEach`), set to the same fixed moment, even the tests inside
the nested classes.
The tests are grouped by story with `@Nested` classes; Tasks 2 and 3 add one class each.

`allowsUpToBucketSizeThenRejects` uses a refill rate of `0`: nothing ever comes back, so after three
successes every call fails. (The starter test used a rate of 1.0 with a frozen clock. That works too,
but a rate of 0 says what it means.)

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.222 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story1FixedBudget
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.231 s -- in com.amigoscode.ratelimit.RateLimiterTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

4 tests, all in `Story1FixedBudget`. (The `0` line is the outer `RateLimiterTest` class itself: its
tests are all in the nested classes.)

### Break it on purpose

In the constructor, change

```java
        if (!Double.isFinite(refillPerSecond) || refillPerSecond < 0) {
```

to the check most people write first:

```java
        if (refillPerSecond < 0) {
```

Run `./mvnw test`:

```
[ERROR] Failures:
[ERROR]   RateLimiterTest$Story1FixedBudget.rejectsARefillRateThatIsNotAFiniteNumber:46
Expecting code to raise a throwable.
[ERROR] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0
```

(Trimmed: Maven also prints stack traces and more `[ERROR]` lines. These are the ones that matter.
The `:46` is the line number in the test file.)

`new RateLimiter(1, Double.NaN, clock)` was accepted. That limiter would give a client its first
bucket and then never refill it: `tokens + NaN` is `NaN`, and `NaN >= 1.0` is `false` for ever. No
exception, no log line, just a client who is refused every call.

Put `!Double.isFinite(refillPerSecond) || ` back. (It also refuses an infinite rate, which is almost
always a division by zero in someone's config code.)

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.054 s -- in com.amigoscode.ratelimit.Task1FixedBudgetCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Check the configuration once, in the constructor, so a bad value fails loudly at startup.
- With `double`s, `x < 0` is not the same as "x is a valid number". Use `Double.isFinite`.

---

## Task 2: Refill Over Time (30 min)

**The idea:** do not run a background thread that adds tokens every second. Instead, each time a
client calls, work out how much time has passed since the last call, and add that many tokens in one
go. This is called a **lazy refill**. A client that never calls again costs no work at all.

### Step 1: the refill

Add this method to `TokenBucket`, below `tryAcquire`:

```java
    private void refill(long nowNanos) {
        long elapsed = nowNanos - lastRefillNanos;
        if (elapsed <= 0) return;                       // clock did not move (or moved back)
        tokens = Math.min(capacity, tokens + elapsed * refillPerNano);
        lastRefillNanos = nowNanos;
    }
```

Then make it the first line of `tryAcquire`:

```java
        refill(nowNanos);
```

- `elapsed * refillPerNano` is the number of tokens earned since the last refill. At 2 tokens per
  second, 0.4 seconds earns 0.8 of a token.
- `Math.min(capacity, ...)` caps the bucket. A client that was quiet for an hour does not get
  360,000 tokens; it gets a full bucket.
- `lastRefillNanos = nowNanos` marks this time as counted, so the same time is never paid twice.
- `if (elapsed <= 0) return;` handles a clock that did not move, or **moved backwards**. Real clocks
  do go back: NTP corrects a server's time, or someone changes it by hand. When that happens, add
  nothing, take nothing, and do not move `lastRefillNanos` back.

### Step 2: the tests

Add this class inside `RateLimiterTest`, after the closing `}` of `Story1FixedBudget`:

```java
    @Nested
    class Story2Refill {

        @Test
        void refillsAtTheConfiguredRate() {
            RateLimiter limiter = new RateLimiter(2, 1.0, clock); // 1 token per second
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isFalse();

            clock.advance(Duration.ofSeconds(1));
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isFalse();
        }

        @Test
        void fractionalTimeGivesFractionalTokens() {
            RateLimiter limiter = new RateLimiter(2, 2.0, clock); // 2 per second
            limiter.tryAcquire("alice"); limiter.tryAcquire("alice");

            clock.advance(Duration.ofMillis(400));               // 0.8 token: not enough
            assertThat(limiter.tryAcquire("alice")).isFalse();
            clock.advance(Duration.ofMillis(100));               // now 1.0
            assertThat(limiter.tryAcquire("alice")).isTrue();
        }

        /** Ten refills of 0.1 token add up to 0.9999999999999999 in a double, not 1.0. */
        @Test
        void callingOftenDoesNotDelayTheRefill() {
            RateLimiter limiter = new RateLimiter(1, 1.0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();
            for (int i = 1; i <= 9; i++) {
                clock.advance(Duration.ofMillis(100));
                assertThat(limiter.tryAcquire("alice")).as("after %d ms", i * 100).isFalse();
            }
            clock.advance(Duration.ofMillis(100));               // one full second since the first call
            assertThat(limiter.tryAcquire("alice")).isTrue();
        }

        @Test
        void neverRefillsBeyondCapacity() {
            RateLimiter limiter = new RateLimiter(3, 100.0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();    // the bucket exists from now on
            clock.advance(Duration.ofHours(1));                   // 360,000 tokens' worth of time
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isFalse();
        }

        @Test
        void newClientStartsWithAFullBucket() {
            RateLimiter limiter = new RateLimiter(2, 0.0, clock);
            clock.advance(Duration.ofDays(1));
            assertThat(limiter.tryAcquire("late")).isTrue();
            assertThat(limiter.tryAcquire("late")).isTrue();
            assertThat(limiter.tryAcquire("late")).isFalse();
        }

        @Test
        void clockGoingBackwardsDoesNotMintTokens() {
            RateLimiter limiter = new RateLimiter(1, 1.0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();
            clock.advance(Duration.ofSeconds(-5));
            assertThat(limiter.tryAcquire("alice")).isFalse();
        }

        @Test
        void clockGoingBackwardsDoesNotTakeTokensAway() {
            RateLimiter limiter = new RateLimiter(2, 1.0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();    // one token left
            clock.advance(Duration.ofSeconds(-5));
            assertThat(limiter.tryAcquire("alice")).isTrue();    // still there
            assertThat(limiter.tryAcquire("alice")).isFalse();
        }

        @Test
        void timeIsNotCountedTwiceAfterTheClockGoesBack() {
            RateLimiter limiter = new RateLimiter(1, 1.0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();
            clock.advance(Duration.ofSeconds(-5));
            assertThat(limiter.tryAcquire("alice")).isFalse();
            clock.advance(Duration.ofSeconds(5));                // back where it was: no new time has passed
            assertThat(limiter.tryAcquire("alice")).isFalse();
            clock.advance(Duration.ofSeconds(1));                // one real second later
            assertThat(limiter.tryAcquire("alice")).isTrue();
        }
    }
```

Read them in pairs with the acceptance criteria:

- `refillsAtTheConfiguredRate`: one second at 1 per second is exactly one more call.
- `fractionalTimeGivesFractionalTokens`: 0.8 of a token is not enough; 1.0 is.
- `callingOftenDoesNotDelayTheRefill`: the same second, cut into ten slices of 100 ms, with a call
  after each slice.
- `neverRefillsBeyondCapacity`: note the first call **before** the hour passes. It creates the
  bucket. Without it, the bucket would be created after the hour, full, and the test would pass
  even with no `Math.min` at all, because nothing would ever be refilled.
- `newClientStartsWithAFullBucket`: a rate of 0, so the two tokens can only come from the start.
- The last three: a clock that goes back must not add tokens, must not take tokens away, and must
  not let the same seconds be counted twice when it comes forward again.

### Run it

```bash
./mvnw test
```

```
[ERROR] Failures:
[ERROR]   RateLimiterTest$Story2Refill.callingOftenDoesNotDelayTheRefill:95
Expecting value to be true but was false
[ERROR] Tests run: 12, Failures: 1, Errors: 0, Skipped: 0
```

One test fails. The client called every 100 ms for a whole second and was still refused. Look at
the arithmetic in `jshell` (it comes with the JDK):

```
jshell> double tokens = 0
tokens ==> 0.0

jshell> for (int i = 0; i < 10; i++) tokens += 0.1

jshell> tokens
tokens ==> 0.9999999999999999
```

A `double` is stored in binary, and 0.1 has no exact binary form, just like 1/3 has no exact decimal
form. Ten slices of 0.1 add up to a hair under 1, so `tokens >= 1.0` is `false`. The token arrives
one call late, at 1.1 seconds. Before this test existed, this bug was in the solution, and every
other test passed: they all move time in one jump.

### Step 3: allow for the rounding

Add this constant at the top of `TokenBucket`, above `private final int capacity;`:

```java
    /**
     * A double cannot hold 0.1 exactly: ten refills of 0.1 token add up to 0.9999999999999999.
     * Without this tolerance, a client that calls every 100 ms at 1 token per second would get
     * its token one call late. One billionth of a token is far above that rounding error and far
     * below anything a client could notice.
     */
    private static final double EPSILON = 1e-9;
```

And in `tryAcquire`, change the `if` to:

```java
        if (tokens >= 1.0 - EPSILON) {
```

The rounding error here is about 0.0000000000000001 of a token. A tolerance of 0.000000001 covers it
with room to spare, and a client cannot notice one billionth of a token.

Why not keep `tokens` as a whole number instead? Because the refill really is fractional: at 2
tokens per second, 0.4 seconds is 0.8 of a token, and Task 2 says that must count. The other cure is
to count in whole units of time (nanoseconds) instead of tokens; that is how some libraries do it.
For an interview, a `double` plus a tolerance, explained out loud, is fine. Money is different:
never use a `double` for money (see the link at the end).

### Run it again

```bash
./mvnw test
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.348 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story2Refill
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.012 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story1FixedBudget
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.436 s -- in com.amigoscode.ratelimit.RateLimiterTest
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

12 tests: 4 in `Story1FixedBudget`, 8 in `Story2Refill`.

### Break it on purpose

1. In `refill`, delete the line `if (elapsed <= 0) return;` and run the tests:

```
[ERROR] Failures:
[ERROR]   RateLimiterTest$Story2Refill.clockGoingBackwardsDoesNotTakeTokensAway:131
Expecting value to be true but was false
[ERROR] Tests run: 12, Failures: 1, Errors: 0, Skipped: 0
```

The clock went back 5 seconds, so `elapsed` was -5 seconds, and the refill **subtracted** 5 tokens.
The client had one token left and lost it. Put the line back.

2. Change `Math.min(capacity, tokens + elapsed * refillPerNano)` to just
   `tokens + elapsed * refillPerNano` and run the tests:

```
[ERROR] Failures:
[ERROR]   RateLimiterTest$Story2Refill.neverRefillsBeyondCapacity:106
Expecting value to be false but was true
[ERROR] Tests run: 12, Failures: 1, Errors: 0, Skipped: 0
```

After an hour the client could make 360,000 calls in a row. Put `Math.min` back.

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.058 s -- in com.amigoscode.ratelimit.Task2RefillCheck
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Inject a `Clock`. A test can then move an hour forward in no time, or go back 5 seconds, which a
  real clock will not do for you on demand.
- Refill lazily, from the elapsed time, inside the call. No timer thread, no scheduler.
- Cap at the bucket size, and ignore time going backwards.
- `double` arithmetic is not exact. Ask "what if this is called often?" and test it.

---

## Task 3: Per-Client Isolation (5 min)

No new production code: one bucket per client id is already how the map works. You are adding the
test that proves it.

### Step 1: the test

Add this class inside `RateLimiterTest`, after the closing `}` of `Story2Refill`:

```java
    @Nested
    class Story3Isolation {

        @Test
        void clientsDoNotShareABucket() {
            RateLimiter limiter = new RateLimiter(1, 0, clock);
            assertThat(limiter.tryAcquire("alice")).isTrue();
            assertThat(limiter.tryAcquire("alice")).isFalse();
            assertThat(limiter.tryAcquire("bob")).isTrue();
        }
    }
```

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.085 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story3Isolation
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.011 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story2Refill
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.059 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story1FixedBudget
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.252 s -- in com.amigoscode.ratelimit.RateLimiterTest
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

13 tests.

### Break it on purpose

In `RateLimiter.tryAcquire`, change `buckets.computeIfAbsent(clientId,` to
`buckets.computeIfAbsent("everyone",`. Now every client shares one bucket:

```
[ERROR] Failures:
[ERROR]   RateLimiterTest$Story3Isolation.clientsDoNotShareABucket:156
Expecting value to be true but was false
[ERROR] Tests run: 13, Failures: 1, Errors: 0, Skipped: 0
```

Alice used the only token, so Bob was refused. Every other test passes, because every other test
only uses `alice`. Put `clientId` back.

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.052 s -- in com.amigoscode.ratelimit.Task3IsolationCheck
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- The client id is the map key. Each client has its own bucket and its own refill.
- One noisy client can then only use up its own budget, never anyone else's.

---

## Task 4: Many Threads (25 min)

**The idea:** in a web server, many request threads call `tryAcquire` at the same moment. Two
things must still hold: a bucket never gives out more tokens than it has, and the first calls for a
new client create exactly one bucket.

Two pieces of the code you already wrote make that true:

- **`synchronized` on `TokenBucket.tryAcquire`.** `tokens -= 1.0` looks like one step but it is
  three: read `tokens`, subtract, write it back. Two threads can both read 5, both write 4, and two
  calls get in for the price of one token. `synchronized` lets one thread at a time into a given
  bucket. The lock is the bucket itself, so Alice's calls never wait for Bob's.
- **`computeIfAbsent` on a `ConcurrentHashMap`.** "Look it up, and if it is missing, create it and
  put it in" is also several steps. `computeIfAbsent` does them as one: for a given key, only one
  thread runs the function, and the others wait and get the same bucket.

### Step 1: the tests

Create `src/test/java/com/amigoscode/ratelimit/RateLimiterConcurrencyTest.java`:

```java
package com.amigoscode.ratelimit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;

/** Story 4. */
class RateLimiterConcurrencyTest {

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void exactlyBucketSizeCallsSucceedUnderContention() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(50, 0, frozen);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 1_000; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return limiter.tryAcquire("alice");
            }));
        }
        start.countDown();
        long allowed = 0;
        for (Future<Boolean> r : results) if (r.get()) allowed++;
        pool.shutdown();

        assertThat(allowed).isEqualTo(50);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void firstCallsForANewClientCreateOneBucket() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(1, 0, frozen);

        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Boolean>> results = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            results.add(pool.submit(() -> { start.await(); return limiter.tryAcquire("fresh"); }));
        }
        start.countDown();
        long allowed = 0;
        for (Future<Boolean> r : results) if (r.get()) allowed++;
        pool.shutdown();

        assertThat(allowed).isEqualTo(1); // two buckets would have allowed two
    }

    /*
     * The two tests above follow the story, but a race needs two threads inside the same few
     * nanoseconds, so they catch a missing lock only now and then. The two below give the race
     * far more chances: every thread calls in a tight loop, all at once.
     */

    /** 200,000 calls for 100,000 tokens. A lost "tokens -= 1" would let more than 100,000 in. */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void hammeringOneBigBucketAdmitsExactlyItsSize() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(100_000, 0, frozen);

        long allowed = countAllowedOnEightThreads(() -> {
            long mine = 0;
            for (int i = 0; i < 25_000; i++) if (limiter.tryAcquire("alice")) mine++;
            return mine;
        });

        assertThat(allowed).isEqualTo(100_000);
    }

    /** 10,000 new clients, each called by 8 threads at once. Each must get exactly one bucket. */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void manyNewClientsAtOnceGetOneBucketEach() throws Exception {
        Clock frozen = Clock.fixed(Instant.parse("2026-09-19T10:00:00Z"), ZoneOffset.UTC);
        RateLimiter limiter = new RateLimiter(1, 0, frozen);

        long allowed = countAllowedOnEightThreads(() -> {
            long mine = 0;
            for (int i = 0; i < 10_000; i++) if (limiter.tryAcquire("client-" + i)) mine++;
            return mine;
        });

        assertThat(allowed).isEqualTo(10_000); // a client with two buckets is let in twice
    }

    /** Starts eight copies of the task at the same moment and adds up what they return. */
    private static long countAllowedOnEightThreads(Callable<Long> task) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Long>> results = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            results.add(pool.submit(() -> { start.await(); return task.call(); }));
        }
        start.countDown();
        long allowed = 0;
        for (Future<Long> r : results) allowed += r.get();
        pool.shutdown();
        return allowed;
    }
}
```

- The `CountDownLatch` holds every thread at `start.await()` until all of them are ready, then
  `countDown()` lets them go together. Without it, the first thread could finish before the last
  one starts, and nothing would happen at the same time.
- The clock is frozen and the refill rate is 0, so no token can appear during the test. The only
  right answers are exactly 50, exactly 1, exactly 100,000 and exactly 10,000.
- The first two tests are the acceptance criteria, word for word. The last two exist because the
  first two are not enough. You will see why below.
- `@Timeout` fails the test instead of hanging the build if a thread gets stuck.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.160 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story3Isolation
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.066 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story2Refill
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.048 s -- in com.amigoscode.ratelimit.RateLimiterTest$Story1FixedBudget
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.304 s -- in com.amigoscode.ratelimit.RateLimiterTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.220 s -- in com.amigoscode.ratelimit.RateLimiterConcurrencyTest
[INFO] Tests run: 17, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

17 tests, the same count as the solution branch. You have built the whole solution.

### Break it on purpose

1. In `TokenBucket`, remove the word `synchronized` from `tryAcquire`. Run `./mvnw test` three times.
   It failed every time, with different numbers. Our first run:

```
[ERROR] Failures:
[ERROR]   RateLimiterConcurrencyTest.exactlyBucketSizeCallsSucceedUnderContention:43
expected: 50L
 but was: 51L
[ERROR]   RateLimiterConcurrencyTest.hammeringOneBigBucketAdmitsExactlyItsSize:85
expected: 100000L
 but was: 200000L
[ERROR] Tests run: 17, Failures: 2, Errors: 0, Skipped: 0
```

In our three runs the big bucket let in 200,000, 140,595 and 200,000 calls for 100,000 tokens.
200,000 is every single call: each thread behaved as if it had the bucket to itself. Without
`synchronized`, Java does not promise that one thread ever sees another thread's writes, and here it
did not.

Now look at the first test. It failed in this run, with 51. But it is not reliable: in 16 runs
without `synchronized` on our machine, the 1,000-call test failed once and the 8-new-callers test
never failed. A race needs two threads inside the same few nanoseconds. In the 1,000-call test only
the first 50 calls can win a token, so the race gets very few chances. The tight-loop tests give it
hundreds of thousands, and they failed in every run. **A concurrency test that passes proves little
until you have seen it fail without the fix.** Put `synchronized` back.

2. In `RateLimiter.tryAcquire`, replace the `computeIfAbsent` line with the version most people
   write first:

```java
        TokenBucket bucket = buckets.get(clientId);
        if (bucket == null) {
            bucket = new TokenBucket(bucketSize, refillPerSecond, now);
            buckets.put(clientId, bucket);
        }
```

Run `./mvnw test` three times. Our three runs:

```
Run 1:
[ERROR]   RateLimiterConcurrencyTest.hammeringOneBigBucketAdmitsExactlyItsSize:85
expected: 100000L
 but was: 100003L
[ERROR]   RateLimiterConcurrencyTest.manyNewClientsAtOnceGetOneBucketEach:101
expected: 10000L
 but was: 10593L

Run 2:
[ERROR]   RateLimiterConcurrencyTest.manyNewClientsAtOnceGetOneBucketEach:101
expected: 10000L
 but was: 10172L

Run 3:
[ERROR]   RateLimiterConcurrencyTest.firstCallsForANewClientCreateOneBucket:63
expected: 1L
 but was: 2L
[ERROR]   RateLimiterConcurrencyTest.manyNewClientsAtOnceGetOneBucketEach:101
expected: 10000L
 but was: 10088L
```

Two threads both see `null`, both create a bucket, and both put theirs in. The second `put`
replaces the first bucket, but the thread holding the first one has already taken a token from it.
So a new client gets a second full bucket. The map is a `ConcurrentHashMap`, and it still went
wrong: a thread-safe map does not make *your* two steps into one. Put the `computeIfAbsent` line
back.

(If you also change `ConcurrentHashMap` to `HashMap`, the tight-loop tests usually fail with a
`ConcurrentModificationException`: `HashMap.computeIfAbsent` notices that another thread changed
the map while it was working.)

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.124 s -- in com.amigoscode.ratelimit.Task4ManyThreadsCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Check-then-act (`if (tokens >= 1) tokens--`, `if (get == null) put`) is a race unless the check
  and the act happen as one step.
- Lock per bucket, not per limiter: clients never wait for each other.
- `ConcurrentHashMap` makes each single call safe. Use `computeIfAbsent` (or `merge`, `compute`)
  for "get or create".
- Prove a concurrency test by breaking the code and watching it fail, more than once.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). Say the answers out loud
until they come without notes.

**Token bucket vs sliding window vs fixed window: what does each get wrong?**
A **fixed window** counts calls per clock minute (or second) and resets the count when the minute
changes. It is one counter, so it is cheap, but at the edge of a window a client can make N calls at
0:59 and N more at 1:00: twice the limit in one second. A **sliding window log** stores the time of
every call and counts the ones in the last minute. It is exact, but it stores one entry per call per
client. A **sliding window counter** weighs the previous window's count by how much of it still
overlaps, plus the current count. It is cheap and smooths the edge, but it is an estimate: it assumes
the previous window's calls were spread evenly. A **token bucket** (this project) stores two numbers
per client and allows a burst up to the bucket size, then the refill rate on average. Its "weakness"
is that burst: after a quiet spell, a client can send N calls at once, so the service behind it must
cope with N at once. Choose N with that in mind. (A **leaky bucket** queues calls and lets them out
at a constant rate, when the service behind it cannot take bursts at all.)

**Where does the limiter live in a microservice architecture, and how does it work across many
instances?**
Usually at the edge, in the API gateway (Spring Cloud Gateway, Nginx, Envoy, a cloud API gateway),
so bad traffic is stopped before it reaches any service. A service can also limit its own expensive
endpoints. The map in this project lives in one JVM: with 5 instances behind a load balancer, each
has its own buckets, and a client gets up to 5 times the limit. Moving the state to **Redis** shares
it. For a fixed window: `INCR` a key such as `rate:alice:10:00`, and set `EXPIRE` when the count is 1,
so old windows delete themselves. For a token bucket: a **Lua script** that reads the tokens and
the last refill time, refills, takes a token and writes them back. Redis runs a script as one step, so
this is the same check-then-act protection that `synchronized` gives here, across every instance.
Take the time from Redis (`TIME`), not from each instance, so clocks that disagree do not matter.
Decide what happens when Redis is down: let calls through (fail open) or refuse them (fail closed).
Answer a refused call with HTTP **429 Too Many Requests** and a `Retry-After` header.

**What happens to memory with millions of clients?**
Every client id that ever called stays in the map for ever, with its key and its bucket, and nothing
removes it. That is a slow memory leak. The fix uses a property of the token bucket: once a client
has been quiet for `bucketSize / refillPerSecond` seconds, its bucket is full again, which is exactly
what a new client gets. So a bucket idle that long can be deleted, and nobody can tell. Do it with
a scheduled sweep, or use a cache with expiry (Caffeine's `expireAfterAccess`) instead of a plain
map. In Redis, the same idea is a TTL on the key. With very many clients, the Redis version also
moves the memory out of your service.

---

## Going Further

- [Thread safety](../concepts/junior-mid/06-thread-safety/): `count++`, `HashMap` vs
  `ConcurrentHashMap`, `computeIfAbsent` and locks, inside Spring beans
- [Money as double](../concepts/junior-mid/13-money-as-double/): the same `0.1` rounding, where it
  costs real cents, and how `BigDecimal` fixes it
- [Caching with Redis](../concepts/junior-mid/12-caching-with-redis/): Redis keys with a TTL, the
  building block of a shared rate limiter
