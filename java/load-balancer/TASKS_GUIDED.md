# Guided Tasks — Load Balancer

The same five tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why.

Every piece of code here ends up as the code on the `solutions/load-balancer` branch. A few
methods start simpler and get replaced in a later task, the way they would in a real interview:
each such step says so. The "break it on purpose" changes are the only exception: you undo each
one straight away. Type the code rather than paste it if you can: the point is to understand
each line well enough to explain it while you write it. Budget **about an hour and a half** for all
five tasks. In the real interview you get 30 minutes, so the second time, do it without the guide.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/load-balancer
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the project is wired up. The other is the disabled starter test for Task 1.

**Where things go.** Production code goes in `src/main/java/com/amigoscode/lb/`. Tests go in
`src/test/java/com/amigoscode/lb/`. When a step says "add to the class", paste the code inside the
class, before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the
end: one per test class, then a total.

---

## Task 1: Register (15 min)

**The idea:** a fixed number of places. `register` says yes or no, and never throws for "full" or
"already there": those are normal answers, not errors. Bad input (`null`, a capacity of 0) is a
programming error, so that throws.

### Step 1: the class

Replace the whole of `LoadBalancer.java` with:

```java
package com.amigoscode.lb;

import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/** Story 1 starts here. Add a strategy abstraction in story 4, not before. */
public final class LoadBalancer {

    private final int capacity;
    private final Set<String> addresses = new LinkedHashSet<>();

    public LoadBalancer(int capacity) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
    }

    public boolean register(String address) {
        Objects.requireNonNull(address, "address");
        if (addresses.size() >= capacity) {
            return false;
        }
        return addresses.add(address); // false when already present
    }

    public boolean unregister(String address) {
        throw new UnsupportedOperationException("story 2");
    }

    public String get() {
        throw new UnsupportedOperationException("story 3");
    }

    public int size() {
        return addresses.size();
    }
}
```

Four decisions to say out loud while you type:

- **An address is a `String`.** You could model it (`record Address(String host, int port)`), but
  nothing in the stories needs host or port on their own. Say that you would add the type the
  moment one does.
- **A `Set`, because addresses are unique.** `add` returns `false` when the element is already
  there, so the duplicate check is free. **`LinkedHashSet`** rather than `HashSet` because it also
  remembers the order you added things. Task 4 needs that order; you will see a test fail without it.
- **Check the capacity first, then `add`.** A full balancer says `false` even for an address it
  already has. Both answers are `false`, so the order does not change the result.
- **`size()`** is not in the skeleton. You need it to test "duplicates do not change the size".
  Adding a small method so the behaviour can be tested is normal: say why you add it.

### Step 2: the tests

Replace the whole of `LoadBalancerTest.java` with:

```java
package com.amigoscode.lb;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LoadBalancerTest {

    @Nested
    class Story1Register {

        @ParameterizedTest
        @ValueSource(ints = {0, -1})
        void capacityMustBePositive(int capacity) {
            assertThatThrownBy(() -> new LoadBalancer(capacity)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void registersUpToCapacity() {
            LoadBalancer lb = new LoadBalancer(2);
            assertThat(lb.register("10.0.0.1")).isTrue();
            assertThat(lb.register("10.0.0.2")).isTrue();
            assertThat(lb.register("10.0.0.3")).isFalse();
            assertThat(lb.size()).isEqualTo(2);
        }

        @Test
        void rejectsDuplicates() {
            LoadBalancer lb = new LoadBalancer(10);
            assertThat(lb.register("10.0.0.1")).isTrue();
            assertThat(lb.register("10.0.0.1")).isFalse();
            assertThat(lb.size()).isEqualTo(1);
        }

        @Test
        void rejectsNull() {
            assertThatThrownBy(() -> new LoadBalancer(10).register(null)).isInstanceOf(NullPointerException.class);
        }
    }
}
```

The imports cover every later task too, so you will not need to touch them again (Java does not
mind unused imports). The starter test `projectIsWiredUp` is gone: real tests replace it.

`@ParameterizedTest` with `@ValueSource(ints = {0, -1})` runs the same test once per value: the
boundary (0) and a negative. That is 2 tests from one method.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.710 s -- in com.amigoscode.lb.LoadBalancerTest$Story1Register
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.725 s -- in com.amigoscode.lb.LoadBalancerTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

5 tests: `capacityMustBePositive` twice, plus three more.

### Break it on purpose (2 min)

What does the `Set` really buy you? In `LoadBalancer.java`, change the field to a list:

```java
    private final java.util.List<String> addresses = new java.util.ArrayList<>();
```

```bash
./mvnw test
```

```
[ERROR] com.amigoscode.lb.LoadBalancerTest$Story1Register.rejectsDuplicates -- Time elapsed: 0.117 s <<< FAILURE!
Expecting value to be false but was true
...
[ERROR] Tests run: 5, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

A `List` happily holds the same address twice, so `add` returns `true` and the duplicate gets in.
Put the `LinkedHashSet` line back and run the tests again: 5 green.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.173 s -- in com.amigoscode.lb.Task1RegisterCheck
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Expected outcomes ("full", "already there") are return values. Programming errors throw.
- A `Set` gives uniqueness in O(1). Be ready for the follow-up: how does it know? (See
  [The Questions, Answered](#the-questions-answered).)

---

## Task 2: Unregister (5 min)

**The idea:** the mirror of `register`. `Set.remove` already returns whether the element was there.

### Step 1: the method

In `LoadBalancer.java`, replace the `unregister` stub with:

```java
    public boolean unregister(String address) {
        return addresses.remove(address);
    }
```

### Step 2: the tests

Add to `LoadBalancerTest`, below the `Story1Register` class (leave one empty line between them):

```java
    @Nested
    class Story2Unregister {

        @Test
        void unregisterReportsWhetherItWasPresent() {
            LoadBalancer lb = new LoadBalancer(10);
            assertThat(lb.unregister("10.0.0.1")).isFalse();
            lb.register("10.0.0.1");
            assertThat(lb.unregister("10.0.0.1")).isTrue();
            assertThat(lb.unregister("10.0.0.1")).isFalse();
        }

        @Test
        void unregisterFreesCapacity() {
            LoadBalancer lb = new LoadBalancer(1);
            lb.register("10.0.0.1");
            lb.unregister("10.0.0.1");
            assertThat(lb.register("10.0.0.2")).isTrue();
        }
    }
```

`unregisterReportsWhetherItWasPresent` checks three moments: before it is there, the first
remove, and a second remove of the same address.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.130 s -- in com.amigoscode.lb.LoadBalancerTest$Story2Unregister
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.589 s -- in com.amigoscode.lb.LoadBalancerTest$Story1Register
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.814 s -- in com.amigoscode.lb.LoadBalancerTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.052 s -- in com.amigoscode.lb.Task2UnregisterCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Removing frees a place. That sounds obvious, but a balancer that kept its own counter and forgot
  to lower it would stay full for ever. The second test guards that.
- `unregister(null)` returns `false`: a `LinkedHashSet` allows asking about `null`, and nothing
  called `null` was ever registered. If the interviewer asks, both "return false" and "throw like
  `register` does" are defensible. Pick one and say why.

---

## Task 3: Get (15 min)

**The idea:** pick one of the registered addresses at random. With none, throw a specific exception
so the caller can tell "nothing to call" from a bug.

This first `get()` picks at random inside `LoadBalancer`. Task 4 moves that line into its own class.

### Step 1: the exception

Create `NoInstancesException.java`:

```java
package com.amigoscode.lb;

public class NoInstancesException extends RuntimeException {
    public NoInstancesException() {
        super("no instances registered");
    }
}
```

A `RuntimeException`, so callers are not forced to catch it. Its name says exactly what went wrong.

### Step 2: imports

At the top of `LoadBalancer.java`, change the imports to:

```java
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;
```

### Step 3: the method

Replace the `get` stub with:

```java
    public String get() {
        if (addresses.isEmpty()) {
            throw new NoInstancesException();
        }
        List<String> snapshot = List.copyOf(addresses);
        return snapshot.get(ThreadLocalRandom.current().nextInt(snapshot.size()));
    }
```

- A `Set` has no "element number 2", so copy it into a `List` and pick an index.
- **`ThreadLocalRandom`**, not a shared `new Random()`. A shared `Random` is thread-safe, but every
  thread fights over its one seed. `ThreadLocalRandom.current()` gives each thread its own. It
  matters in Task 5.
- `nextInt(n)` returns 0 to n − 1, each equally likely.

### Step 4: the tests

Add to `LoadBalancerTest`, below `Story2Unregister`:

```java
    @Nested
    class Story3Get {

        @Test
        void throwsWhenNothingIsRegistered() {
            assertThatThrownBy(() -> new LoadBalancer(10).get()).isInstanceOf(NoInstancesException.class);
        }

        @Test
        void returnsOnlyRegisteredAddresses() {
            LoadBalancer lb = new LoadBalancer(10);
            List<String> registered = List.of("a", "b", "c");
            registered.forEach(lb::register);
            for (int i = 0; i < 100; i++) assertThat(lb.get()).isIn(registered);
        }

        /** The one-argument constructor picks at random. */
        @Test
        void randomEventuallyReturnsEveryAddress() {
            LoadBalancer lb = new LoadBalancer(10);
            lb.register("a"); lb.register("b"); lb.register("c");
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < 1_000; i++) seen.add(lb.get());
            assertThat(seen).containsExactlyInAnyOrder("a", "b", "c");
        }

        /** "Equal probability?" Each of 3 addresses should get about 10,000 of 30,000 calls. */
        @Test
        void randomPicksEachAddressAboutEqually() {
            LoadBalancer lb = new LoadBalancer(10);
            lb.register("a"); lb.register("b"); lb.register("c");
            Map<String, Integer> counts = new HashMap<>();
            for (int i = 0; i < 30_000; i++) counts.merge(lb.get(), 1, Integer::sum);
            assertThat(counts.values()).allSatisfy(n -> assertThat(n).isBetween(9_000, 11_000));
        }
    }
```

- `returnsOnlyRegisteredAddresses`: 100 calls, every answer must be one of the three.
- `randomEventuallyReturnsEveryAddress`: in 1,000 calls each address shows up at least once.
- `randomPicksEachAddressAboutEqually`: this is the interviewer's "equal probability?" as a test.
  30,000 calls over 3 addresses is 10,000 each on average. Real randomness moves that by about 80
  either way, so the 9,000 to 11,000 window is wide enough never to fail by bad luck, and narrow
  enough to catch a real bias.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.288 s -- in com.amigoscode.lb.LoadBalancerTest$Story3Get
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.027 s -- in com.amigoscode.lb.LoadBalancerTest$Story2Unregister
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.340 s -- in com.amigoscode.lb.LoadBalancerTest$Story1Register
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.780 s -- in com.amigoscode.lb.LoadBalancerTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Break it on purpose (3 min)

Make a biased pick: the last address gets twice the share of the others. Replace the `return` line
in `get()` with:

```java
        return snapshot.get(Math.min(ThreadLocalRandom.current().nextInt(snapshot.size() + 1), snapshot.size() - 1));
```

```bash
./mvnw test
```

```
[ERROR] com.amigoscode.lb.LoadBalancerTest$Story3Get.randomPicksEachAddressAboutEqually -- Time elapsed: 0.235 s <<< FAILURE!
java.lang.AssertionError: 

Expecting all elements of:
  [7439, 7552, 15009]
to satisfy given requirements, but these elements did not:

7439
error: java.lang.AssertionError: 
Expecting actual:
  7439
to be between:
  [9000, 11000]
...
[ERROR] Tests run: 11, Failures: 1, Errors: 0, Skipped: 0
```

About 7,500, 7,500 and 15,000. `randomEventuallyReturnsEveryAddress` still passed: every address
did come back. "Eventually returns each one" and "returns each one equally" are different claims,
and only the second test checks the one the interviewer asked about. Put the original `return` line
back.

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.114 s -- in com.amigoscode.lb.Task3GetCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- An empty balancer throws its own exception, not a `NullPointerException` or an index error.
- Test randomness with counts and a wide margin, never with an exact sequence.

---

## Task 4: Strategy (25 min)

**The idea:** "how do we pick?" becomes an object you pass in. That is the **strategy pattern**:
`LoadBalancer` keeps the addresses, a `SelectionStrategy` picks one. Random stays the default, and
round robin is a second implementation.

### Step 1: the interface

Create `SelectionStrategy.java`:

```java
package com.amigoscode.lb;

import java.util.List;

/** Story 4. Given the current addresses (never empty), pick one. */
public interface SelectionStrategy {
    String select(List<String> addresses);
}
```

It gets a `List`, never the balancer's own `Set`. The strategy cannot change the addresses, and it
gets them in registration order with an index.

### Step 2: random, moved out of `LoadBalancer`

Create `RandomSelection.java`:

```java
package com.amigoscode.lb;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

public final class RandomSelection implements SelectionStrategy {
    @Override
    public String select(List<String> addresses) {
        return addresses.get(ThreadLocalRandom.current().nextInt(addresses.size()));
    }
}
```

The same line as in Task 3, in its own class.

### Step 3: round robin

Create `RoundRobinSelection.java`:

```java
package com.amigoscode.lb;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Cycles through the addresses in order. The counter is atomic so it is safe even if the
 * strategy were called outside the balancer's lock; floorMod keeps it correct after the int
 * wraps around, which it will after two billion requests.
 */
public final class RoundRobinSelection implements SelectionStrategy {

    private final AtomicInteger next;

    public RoundRobinSelection() {
        this(0);
    }

    /** Package-private so a test can start next to Integer.MAX_VALUE and watch the wrap. */
    RoundRobinSelection(int start) {
        this.next = new AtomicInteger(start);
    }

    @Override
    public String select(List<String> addresses) {
        int index = Math.floorMod(next.getAndIncrement(), addresses.size());
        return addresses.get(index);
    }
}
```

- `next` counts calls: 0, 1, 2, 3, ... Call number `n` gets address `n mod size`. With `a, b, c`
  that is `a, b, c, a, b, c, ...`
- The count is taken fresh against **today's** list size on every call. If an address leaves, the
  next call simply uses the smaller list. Nothing to reset.
- **Why `Math.floorMod` and not `%`?** After `Integer.MAX_VALUE` (2,147,483,647) calls, `int`
  wraps round to a negative number. In Java, `-2147483648 % 3` is `-2`: a negative index.
  `floorMod` always returns 0 to size − 1. At 10,000 requests a second, that is less than three days.
- **Why `AtomicInteger`?** Task 5 explains, and breaks it.
- The second constructor is package-private (no `public`). Only a test in the same package can use
  it, to start the count just below `Integer.MAX_VALUE` instead of making 2 billion calls.

### Step 4: plug it into `LoadBalancer`

In `LoadBalancer.java`, three edits.

Change the imports to these (the `ThreadLocalRandom` import goes: `LoadBalancer` no longer picks):

```java
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
```

Replace the fields and the constructor with:

```java
    private final int capacity;
    private final SelectionStrategy strategy;
    private final Set<String> addresses = new LinkedHashSet<>();

    public LoadBalancer(int capacity) {
        this(capacity, new RandomSelection());
    }

    public LoadBalancer(int capacity, SelectionStrategy strategy) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.strategy = Objects.requireNonNull(strategy, "strategy");
    }
```

Replace `get()` with:

```java
    public String get() {
        if (addresses.isEmpty()) {
            throw new NoInstancesException();
        }
        return strategy.select(List.copyOf(addresses));
    }
```

The one-argument constructor keeps working and still picks at random, so the Task 3 tests pass
without a change. That is how you know the refactor did not change behaviour.

### Step 5: the tests

Add to `LoadBalancerTest`, below `Story3Get`:

```java
    @Nested
    class Story4Strategy {

        @Test
        void roundRobinCyclesInRegistrationOrderAndWraps() {
            LoadBalancer lb = new LoadBalancer(10, new RoundRobinSelection());
            lb.register("a"); lb.register("b"); lb.register("c");
            assertThat(List.of(lb.get(), lb.get(), lb.get(), lb.get(), lb.get()))
                .containsExactly("a", "b", "c", "a", "b");
        }

        @Test
        void roundRobinAdaptsWhenAnAddressLeaves() {
            LoadBalancer lb = new LoadBalancer(10, new RoundRobinSelection());
            lb.register("a"); lb.register("b"); lb.register("c");
            lb.get(); // a
            lb.unregister("b");
            assertThat(List.of(lb.get(), lb.get(), lb.get())).containsExactly("c", "a", "c");
        }

        /** a, b, c also come out of a HashSet in that order. These do not: only a LinkedHashSet passes. */
        @Test
        void roundRobinFollowsRegistrationOrderNotHashOrder() {
            LoadBalancer lb = new LoadBalancer(10, new RoundRobinSelection());
            lb.register("10.0.0.3"); lb.register("10.0.0.1"); lb.register("10.0.0.2");
            assertThat(List.of(lb.get(), lb.get(), lb.get()))
                .containsExactly("10.0.0.3", "10.0.0.1", "10.0.0.2");
        }

        /** After Integer.MAX_VALUE the counter goes negative. With % instead of floorMod, the index would be -2. */
        @Test
        void roundRobinKeepsWorkingWhenTheCounterWraps() {
            RoundRobinSelection roundRobin = new RoundRobinSelection(Integer.MAX_VALUE - 2);
            List<String> addresses = List.of("a", "b", "c");
            for (int i = 0; i < 6; i++) assertThat(roundRobin.select(addresses)).isIn(addresses);
        }

        @Test
        void strategyIsRequired() {
            assertThatThrownBy(() -> new LoadBalancer(10, null)).isInstanceOf(NullPointerException.class);
        }
    }
```

- `roundRobinAdaptsWhenAnAddressLeaves`: after `a`, the counter is at 1. `b` leaves, the list is
  `[a, c]`, so the calls are 1 mod 2 = `c`, 2 mod 2 = `a`, 3 mod 2 = `c`.
- `roundRobinFollowsRegistrationOrderNotHashOrder` exists because the first test cannot tell a
  `LinkedHashSet` from a `HashSet` (see below).
- `roundRobinKeepsWorkingWhenTheCounterWraps` tests the strategy on its own, with no balancer.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.401 s -- in com.amigoscode.lb.LoadBalancerTest$Story4Strategy
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.071 s -- in com.amigoscode.lb.LoadBalancerTest$Story3Get
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.003 s -- in com.amigoscode.lb.LoadBalancerTest$Story2Unregister
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.244 s -- in com.amigoscode.lb.LoadBalancerTest$Story1Register
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.844 s -- in com.amigoscode.lb.LoadBalancerTest
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

16 tests.

### Break it on purpose (5 min)

**1. Use a `HashSet`.** In `LoadBalancer.java`, change the `addresses` field to:

```java
    private final Set<String> addresses = new java.util.HashSet<>();
```

```bash
./mvnw test
```

```
[ERROR] com.amigoscode.lb.LoadBalancerTest$Story4Strategy.roundRobinFollowsRegistrationOrderNotHashOrder -- Time elapsed: 0.039 s <<< FAILURE!
org.opentest4j.AssertionFailedError: 

Expecting actual:
  ["10.0.0.3", "10.0.0.2", "10.0.0.1"]
to contain exactly (and in same order):
  ["10.0.0.3", "10.0.0.1", "10.0.0.2"]
but there were differences at these indexes:
  - element at index 1: expected "10.0.0.1" but was "10.0.0.2"
  - element at index 2: expected "10.0.0.2" but was "10.0.0.1"
...
[ERROR] Tests run: 16, Failures: 1, Errors: 0, Skipped: 0
```

Only one test fails, and it is not `roundRobinCyclesInRegistrationOrderAndWraps`. The strings
`"a"`, `"b"`, `"c"` have hash codes 97, 98, 99, so a `HashSet` happens to keep them in order. Real
addresses land in buckets by hash, not by when you added them. A test that passes by luck proves
nothing: pick test data that would expose the bug. Put `LinkedHashSet` back.

**2. Use `%`.** In `RoundRobinSelection.java`, change the index line to:

```java
        int index = next.getAndIncrement() % addresses.size();
```

```bash
./mvnw test
```

```
[ERROR] com.amigoscode.lb.LoadBalancerTest$Story4Strategy.roundRobinKeepsWorkingWhenTheCounterWraps -- Time elapsed: 0.005 s <<< ERROR!
java.lang.ArrayIndexOutOfBoundsException: Index -2 out of bounds for length 3
...
[ERROR] Tests run: 16, Failures: 0, Errors: 1, Skipped: 0
```

There is the negative index. Put `Math.floorMod` back.

With `floorMod`, the six calls around the wrap return `c, a, b, b, c, a` (we printed them). `b` gets
one extra turn, once every 4 billion calls, because 2^32 is not a multiple of 3. Nobody will
notice. An `IndexOutOfBoundsException` in production, everyone notices.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.062 s -- in com.amigoscode.lb.Task4StrategyCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- The strategy pattern: one interface, two classes, chosen by whoever builds the balancer.
- `LinkedHashSet` = `HashSet` + insertion order. That is what round robin needs.
- Counters wrap. `Math.floorMod` keeps an index in range when they do.

---

## Task 5: Many Threads (25 min)

**The idea:** a `LinkedHashSet` is not thread-safe. Two threads changing it at the same time can
corrupt it, and "is there room?" then "add" can let two threads into the last place. Write the tests
first and watch them fail, then fix it.

### Step 1: the tests

Create `LoadBalancerConcurrencyTest.java`:

```java
package com.amigoscode.lb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/** Story 5. */
class LoadBalancerConcurrencyTest {

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void hammeringRegisterUnregisterAndGetNeverThrowsOrCorrupts() throws Exception {
        LoadBalancer lb = new LoadBalancer(8, new RoundRobinSelection());
        ExecutorService pool = Executors.newFixedThreadPool(10);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 10; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 5_000; i++) {
                    String address = "10.0.0." + ThreadLocalRandom.current().nextInt(12);
                    lb.register(address);
                    try {
                        assertThat(lb.get()).startsWith("10.0.0.");
                    } catch (NoInstancesException raceWithAnotherThreadsUnregister) {
                        // acceptable: the set was momentarily empty
                    }
                    lb.unregister(address);
                }
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get(); // rethrows ConcurrentModificationException etc.
        pool.shutdown();
        assertThat(lb.size()).isBetween(0, 8);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void roundRobinStaysFairUnderConcurrentGets() throws Exception {
        LoadBalancer lb = new LoadBalancer(3, new RoundRobinSelection());
        lb.register("a"); lb.register("b"); lb.register("c");

        ConcurrentHashMap<String, AtomicInteger> counts = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 6; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 1_000; i++) {
                    counts.computeIfAbsent(lb.get(), k -> new AtomicInteger()).incrementAndGet();
                }
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();

        assertThat(counts.get("a").get()).isEqualTo(2_000);
        assertThat(counts.get("b").get()).isEqualTo(2_000);
        assertThat(counts.get("c").get()).isEqualTo(2_000);
    }

    /**
     * "Is it full?" then "add" is a check-then-act. If two threads both see 0 of 1, both add, and
     * the balancer holds 2. Each round, 4 threads race for the one free place: exactly 1 may win.
     * The window is tiny, so the race is repeated 10,000 times.
     */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void concurrentRegistrationsNeverExceedCapacity() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        for (int round = 0; round < 10_000; round++) {
            LoadBalancer lb = new LoadBalancer(1);
            CountDownLatch start = new CountDownLatch(1);
            List<Future<Boolean>> tasks = new ArrayList<>();
            for (int t = 0; t < 4; t++) {
                String address = "10.0.0." + t;
                tasks.add(pool.submit(() -> {
                    start.await();
                    return lb.register(address);
                }));
            }
            start.countDown();
            int accepted = 0;
            for (Future<Boolean> task : tasks) if (task.get()) accepted++;

            assertThat(accepted).as("round %d", round).isEqualTo(1);
            assertThat(lb.size()).as("round %d", round).isEqualTo(1);
        }
        pool.shutdown();
    }

    /**
     * The strategy is public, so it can be used without the balancer's lock. Its counter must be
     * atomic on its own: with a plain int++, threads overwrite each other's increments.
     */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void roundRobinStrategyIsFairWithoutTheBalancersLock() throws Exception {
        RoundRobinSelection roundRobin = new RoundRobinSelection();
        List<String> addresses = List.of("a", "b", "c");

        ConcurrentHashMap<String, AtomicInteger> counts = new ConcurrentHashMap<>();
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 6; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 10_000; i++) {
                    counts.computeIfAbsent(roundRobin.select(addresses), k -> new AtomicInteger()).incrementAndGet();
                }
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();

        assertThat(counts.get("a").get()).isEqualTo(20_000);
        assertThat(counts.get("b").get()).isEqualTo(20_000);
        assertThat(counts.get("c").get()).isEqualTo(20_000);
    }
}
```

Four tests:

- `hammeringRegisterUnregisterAndGetNeverThrowsOrCorrupts`: 10 threads, 5,000 rounds each of
  register, get, unregister on 12 addresses. `task.get()` rethrows anything a thread threw, so a
  crash in any thread fails the test. A `NoInstancesException` is allowed: another thread can empty
  the balancer between this thread's `register` and its `get`.
- `roundRobinStaysFairUnderConcurrentGets`: 6 threads, 6,000 `get()`s over 3 addresses. Round robin
  must give exactly 2,000 each.
- `concurrentRegistrationsNeverExceedCapacity`: 4 threads race for 1 free place, 10,000 times. A
  `CountDownLatch` holds them at the start line so they really do arrive together. Exactly 1 may win.
- `roundRobinStrategyIsFairWithoutTheBalancersLock`: the strategy is a public class, so someone can
  use it on its own. It must be fair without help.

### Step 2: run them against the Task 4 code

```bash
./mvnw test
```

```
[ERROR] Tests run: 4, Failures: 1, Errors: 1, Skipped: 0, Time elapsed: 0.214 s <<< FAILURE! -- in com.amigoscode.lb.LoadBalancerConcurrencyTest
[ERROR] com.amigoscode.lb.LoadBalancerConcurrencyTest.concurrentRegistrationsNeverExceedCapacity -- Time elapsed: 0.179 s <<< FAILURE!
org.opentest4j.AssertionFailedError: 
[round 49] 
expected: 1
 but was: 2
...
[ERROR] com.amigoscode.lb.LoadBalancerConcurrencyTest.hammeringRegisterUnregisterAndGetNeverThrowsOrCorrupts -- Time elapsed: 0.005 s <<< ERROR!
java.util.concurrent.ExecutionException: java.lang.NullPointerException
...
Caused by: java.lang.NullPointerException
	at java.base/java.util.Objects.requireNonNull(Objects.java:220)
	at java.base/java.util.ImmutableCollections$List12.<init>(ImmutableCollections.java:591)
	at java.base/java.util.List.of(List.java:1168)
	at java.base/java.util.ImmutableCollections.listCopy(ImmutableCollections.java:191)
	at java.base/java.util.List.copyOf(List.java:1191)
	at com.amigoscode.lb.LoadBalancer.get(LoadBalancer.java:43)
...
[ERROR] Tests run: 20, Failures: 1, Errors: 1, Skipped: 0
```

We ran it three times. Every run failed these same two tests. The round was 49, then 166, then 293.

**The capacity test.** Two threads both asked "is `size()` below 1?", both heard "yes, it is 0",
and both added. The balancer now holds 2 addresses with a capacity of 1. This is a
**check-then-act** race: the check and the act are two steps, and another thread can run between
them.

**The hammering test.** Inside `get()`, `List.copyOf` read the set while another thread was changing
it. It found a slot that should have held an address and got `null`. On other runs of the same code
we saw `NegativeArraySizeException: -1` and `ArrayIndexOutOfBoundsException` instead. Corrupted
data structures fail in a different way every time.

**The two that passed.** `roundRobinStaysFairUnderConcurrentGets` only calls `get()`, so nobody
changes the set, and the counter is an `AtomicInteger`. `roundRobinStrategyIsFairWithoutTheBalancersLock`
passes for the same reason. Step 4 shows what it catches.

### Step 3: the fix

Replace the whole of `LoadBalancer.java` with:

```java
package com.amigoscode.lb;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Holds up to {@code capacity} unique addresses and hands one out per {@link #get()}.
 *
 * <p>LinkedHashSet gives O(1) duplicate checks (hash to a bucket, then equals inside the
 * bucket) and keeps registration order, which round robin needs. The critical sections are a
 * few operations on a small set, so {@code synchronized} is the right tool: simple, and
 * contention is negligible. A read-heavy variant would use a ReadWriteLock or
 * CopyOnWriteArraySet so that {@code get()} never blocks.
 */
public final class LoadBalancer {

    private final int capacity;
    private final SelectionStrategy strategy;
    private final Set<String> addresses = new LinkedHashSet<>(); // guarded by this

    public LoadBalancer(int capacity) {
        this(capacity, new RandomSelection());
    }

    public LoadBalancer(int capacity, SelectionStrategy strategy) {
        if (capacity <= 0) {
            throw new IllegalArgumentException("capacity must be positive");
        }
        this.capacity = capacity;
        this.strategy = Objects.requireNonNull(strategy, "strategy");
    }

    public synchronized boolean register(String address) {
        Objects.requireNonNull(address, "address");
        if (addresses.size() >= capacity) {
            return false;
        }
        return addresses.add(address); // false when already present
    }

    public synchronized boolean unregister(String address) {
        return addresses.remove(address);
    }

    public synchronized String get() {
        if (addresses.isEmpty()) {
            throw new NoInstancesException();
        }
        return strategy.select(List.copyOf(addresses));
    }

    public synchronized int size() {
        return addresses.size();
    }
}
```

The only code change is `synchronized` on all four methods that touch `addresses`. Now only one
thread at a time runs any of them on the same balancer, so "check the size, then add" happens as one
step. The new comment at the top is the answer to "why `synchronized`?", written down. (The
`// guarded by this` note tells the next reader which lock protects the set.)

`size()` is `synchronized` too. Without it, a thread might read a stale size: the lock is also what
makes one thread's changes visible to the next.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.124 s -- in com.amigoscode.lb.LoadBalancerTest$Story4Strategy
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.030 s -- in com.amigoscode.lb.LoadBalancerTest$Story3Get
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.002 s -- in com.amigoscode.lb.LoadBalancerTest$Story2Unregister
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.472 s -- in com.amigoscode.lb.LoadBalancerTest$Story1Register
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.644 s -- in com.amigoscode.lb.LoadBalancerTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.227 s -- in com.amigoscode.lb.LoadBalancerConcurrencyTest
[INFO] Tests run: 20, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

20 tests. We ran it three times on this code: green every time. Your project now matches the
`solutions/load-balancer` branch.

### Break it on purpose (3 min)

`AtomicInteger` is atomic **one call at a time**. In `RoundRobinSelection.java`, change the index
line to read and then write in two calls:

```java
        int index = Math.floorMod(next.getAndSet(next.get() + 1), addresses.size());
```

```bash
./mvnw test
```

```
[ERROR] com.amigoscode.lb.LoadBalancerConcurrencyTest.roundRobinStrategyIsFairWithoutTheBalancersLock -- Time elapsed: 0.034 s <<< FAILURE!
org.opentest4j.AssertionFailedError: 

expected: 20000
 but was: 19944
...
[ERROR] Tests run: 20, Failures: 1, Errors: 0, Skipped: 0
```

Three runs, three failures. Two threads both read 5 with `get()`, and both write 6. One increment is
lost, so one index is handed out twice and the counts drift apart. That is the same check-then-act
race as `register`, inside an "atomic" class. `getAndIncrement()`
reads and writes in one step, so nothing can come between. Put it back.

Notice that `roundRobinStaysFairUnderConcurrentGets` still passed: inside the balancer, the
`synchronized` `get()` protects the counter anyway. The `AtomicInteger` is what keeps the strategy
correct when it is used without that lock.

### Why `synchronized`, and when not

- Each locked section is a few operations on a small set. Threads wait for the lock for nanoseconds.
  `synchronized` is the simplest correct tool, and simple is what this round is scoring.
- **`ReadWriteLock`**: when `get()` calls vastly outnumber changes and you want many readers at once.
  More code, and easy to get wrong.
- **`CopyOnWriteArraySet`**: every change copies the whole array, reads take no lock at all. Good
  for a list of servers that changes once a minute and is read thousands of times a second. It
  keeps insertion order too. But its `size()` check and `add` are still two steps, so the capacity
  check would still need a lock.
- **`ConcurrentHashMap.newKeySet()`**: no `ConcurrentModificationException`, but no order (round
  robin breaks) and still a check-then-act on capacity.

### Check it

```bash
./mvnw test -Dcheck=5
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.531 s -- in com.amigoscode.lb.Task5ManyThreadsCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- `synchronized` on every method that touches the shared set. The check and the act happen under
  the same lock.
- Concurrency bugs show up as different errors on different runs. A test that hammers from many
  threads, rethrows their exceptions and repeats the race many times makes them show up reliably.
- An `AtomicInteger` only helps if you use its single-step methods.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). Say the answers out loud
until they come without notes.

**What is the time complexity of your duplicate check? How does `HashSet.contains` work?**
O(1) on average. A `HashSet` is a `HashMap` underneath: an array of **buckets**. `contains(x)` calls
`x.hashCode()`, turns it into a bucket index, and then calls `equals` only on the few elements in
that bucket. With a good `hashCode` most buckets hold zero or one element. If many elements share one bucket,
Java 8+ turns that bucket into a small tree once it is big enough, so even the bad case stays
close to O(log n).
Do not say "it compares memory addresses": `String.hashCode` is computed from the characters.

**What do `equals` and `hashCode` have to do with each other?**
If two objects are `equals`, they must have the same `hashCode`. Otherwise they land in different
buckets, `contains` looks in the wrong one, and the set holds two "equal" elements. The reverse is
not required: different objects may share a hash code (a collision); `equals` sorts them out inside
the bucket. Override both or neither. A `record` does both for you, which is one reason to model an
address as a record if you model it at all.

**Why `LinkedHashSet` and not `HashSet` or `ArrayList`?**
`ArrayList` allows duplicates and its `contains` is O(n): Task 1's "break it". `HashSet` is unique
and O(1) but iterates in bucket order, so round robin would not follow registration order: Task 4's
"break it". `LinkedHashSet` is a `HashSet` that also keeps a linked list of entries in insertion
order. Unique, O(1), and ordered.

**When is `synchronized` not enough?**
- When the state spans more than one JVM. Three balancer instances behind a DNS name each have their
  own lock; you would need a shared store (Redis, a database, a service registry like Consul or
  Eureka).
- When different methods use different locks, or code touches the set outside the lock. Every
  access must take the same lock.
- When a caller combines two calls: `if (lb.size() < 10) lb.register(x)` is a check-then-act again,
  even though each method is `synchronized`. The operation must be one method under one lock.
- When it is too slow: many readers wait for each other for no reason. That is when you reach for a
  `ReadWriteLock` or `CopyOnWriteArraySet`.
- With virtual threads on Java 21 to 23, blocking inside `synchronized` pinned the carrier thread.
  Java 24 fixed that. Here nothing blocks inside the lock, so it never mattered.

---

## Going Further

- [Thread safety](../concepts/junior-mid/06-thread-safety/): lost updates, `ConcurrentHashMap` and
  locks inside Spring beans, with a demo that counts what goes missing
- [equals and hashCode](../concepts/junior-mid/15-equals-and-hashcode/): look inside the hash table,
  and what happens when a key's hash code changes after you add it
- [Virtual threads](../concepts/junior-mid/18-virtual-threads/): what still pins a virtual thread,
  measured on your own JVM
