# Guided Tasks — Order Tracking

The same five tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/order-tracking` branch, in the order you build
it. Two methods start simpler in Task 1 and are replaced later (`Order.apply` in Task 2,
`OrderTracker.apply` in Task 4); the guide tells you when. Type it rather than paste it if you can: the point is to understand each line well enough to
explain it in an interview. Budget **about two hours** for all five tasks. In the real interview the
same five tasks get 45 minutes, so the second time through, try it without the guide.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/order-tracking
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 0.179 s -- in com.amigoscode.orders.OrderTrackerTest
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the project is wired up. The other is the disabled starter test for Task 1.

**Where things go.** All production code goes in `src/main/java/com/amigoscode/orders/`. All tests go
in `src/test/java/com/amigoscode/orders/`. When a step says "add to the class", paste the code inside
the class, before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total.

**The design in one picture.**

```
OrderTracker                       one per consumer
 ├─ orders: Map<orderId, Order>    one Order per order id, created once
 │    Order                        state, last sequence, eventIds seen. Its own lock.
 ├─ RecentOrders                   orders per restaurant in the last hour (Task 4)
 └─ DeliveryTimes                  the last N delivery times (Task 4)
```

`OrderTracker` is the public class. `Order`, `RecentOrders` and `DeliveryTimes` are small helpers
that only this package can see.

---

## Task 1: Order State Machine (25 min)

**The idea:** an order moves forward one step at a time. The rules live on the enum, so the table of
legal moves is in one place. A move the rules do not allow is not an exception: it is a result,
`Rejected`, that the consumer can log or count. Broken input (a null event, a blank id) is an
exception, because that is a bug in whoever sent it.

### Step 1: the rules, on the enum

Replace the whole of `OrderState.java` with:

```java
package com.amigoscode.orders;

import java.util.EnumSet;
import java.util.Set;

/**
 * The life of one order: RECEIVED, ACCEPTED, PICKED_UP, DELIVERED, with CANCELLED allowed only
 * before the rider has the food.
 */
public enum OrderState {
    RECEIVED, ACCEPTED, PICKED_UP, DELIVERED, CANCELLED;

    /** The states one legal step away. Terminal states have none. */
    public Set<OrderState> next() {
        return switch (this) {
            case RECEIVED -> EnumSet.of(ACCEPTED, CANCELLED);
            case ACCEPTED -> EnumSet.of(PICKED_UP, CANCELLED);
            case PICKED_UP -> EnumSet.of(DELIVERED);
            case DELIVERED, CANCELLED -> EnumSet.noneOf(OrderState.class);
        };
    }

    public boolean canTransitionTo(OrderState target) {
        return next().contains(target);
    }
}
```

- `next()` is the table: for each state, the states one legal step away. `DELIVERED` and
  `CANCELLED` have none, so nothing can leave them.
- `canTransitionTo` reads the table. A state is never in its own `next()`, so "to itself" is
  rejected too.

### Step 2: reject broken input at the door

Replace the whole of `OrderDetails.java` with:

```java
package com.amigoscode.orders;

import java.time.Instant;
import java.util.Objects;

/** The order header every event carries, so any event can be the first one we see. */
public record OrderDetails(String restaurantId, String zoneId, Instant placedAt, Instant promisedBy) {

    public OrderDetails {
        requireText(restaurantId, "restaurantId");
        requireText(zoneId, "zoneId");
        Objects.requireNonNull(placedAt, "placedAt");
        Objects.requireNonNull(promisedBy, "promisedBy");
        if (promisedBy.isBefore(placedAt)) {
            throw new IllegalArgumentException("promisedBy must not be before placedAt");
        }
    }

    static void requireText(String value, String name) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
    }
}
```

Replace the whole of `OrderEvent.java` with:

```java
package com.amigoscode.orders;

import java.time.Instant;
import java.util.Objects;

/**
 * One message from the order stream. {@code sequence} is assigned per order by the producer
 * (1, 2, 3, ...); {@code eventId} is unique per message and repeats only on redelivery.
 */
public record OrderEvent(String eventId, String orderId, long sequence, OrderState state,
                         Instant occurredAt, OrderDetails order) {

    public OrderEvent {
        OrderDetails.requireText(eventId, "eventId");
        OrderDetails.requireText(orderId, "orderId");
        if (sequence < 1) throw new IllegalArgumentException("sequence must be positive");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(occurredAt, "occurredAt");
        Objects.requireNonNull(order, "order");
    }
}
```

A record's *compact constructor* (the block with no parameter list) runs before the fields are set.
Throwing there means a broken event can never exist. Every later piece of code can trust that the
ids are not blank, the sequence is 1 or more and the promise is not before the order was placed.

A promise exactly at the placement time is allowed: `isBefore` is false for equal instants.

### Step 3: one order

Create `Order.java`:

```java
package com.amigoscode.orders;

import java.time.Instant;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;

/**
 * Mutable state of one order. Every method is synchronized on the order itself, so events for
 * different orders never contend, and events for the same order are applied one at a time.
 */
final class Order {

    private final OrderDetails details;
    private OrderState state;          // null until the first event is applied

    Order(OrderDetails details) {
        this.details = details;
    }

    OrderDetails details() {
        return details;
    }

    synchronized ApplyResult apply(OrderEvent event) {
        if (state != null && !state.canTransitionTo(event.state())) {
            return new ApplyResult.Rejected(state, event.state());
        }
        state = event.state();
        return new ApplyResult.Applied(state);
    }

    synchronized Optional<OrderState> state() {
        return Optional.ofNullable(state);
    }
}
```

- `state` is `null` until the first event arrives. The first event is always applied: there is
  nothing to compare it with.
- Every method that touches the fields is `synchronized`. That is the per-order lock Task 5 relies
  on. Leave it in now; Task 5 shows what happens without it.
- The imports cover later tasks too, so you will not need to touch them again. (Java compiles
  unused imports without complaint.)

### Step 4: the tracker

Replace the whole of `OrderTracker.java` with:

```java
package com.amigoscode.orders;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Consumes a stream of order events: at-least-once, possibly out of order, from many threads.
 *
 * <ul>
 *   <li>Duplicates (same eventId) are ignored.</li>
 *   <li>A sequence not newer than the current one is ignored as stale.</li>
 *   <li>A gap is accepted if the new state is reachable (accept-the-latest). The producer
 *       assigns sequences, so the newest event is the truth; the missing one will arrive later
 *       and be dropped as stale. No buffer means nothing to bound or time out.</li>
 * </ul>
 *
 * Thread safety: one lock per order (the {@link Order} monitor), created once with
 * {@code computeIfAbsent}. The two aggregates guard themselves.
 */
public final class OrderTracker {

    static final int DEFAULT_AVERAGE_OVER = 100;

    private final Clock clock;
    private final Map<String, Order> orders = new ConcurrentHashMap<>();

    public OrderTracker(Clock clock) {
        this(clock, DEFAULT_AVERAGE_OVER);
    }

    public OrderTracker(Clock clock, int averageOverLastN) {
        if (averageOverLastN <= 0) throw new IllegalArgumentException("averageOverLastN must be positive");
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    // ---- Story 1 and 2 ----

    public ApplyResult apply(OrderEvent event) {
        Objects.requireNonNull(event, "event");
        Order order = orders.computeIfAbsent(event.orderId(), id -> new Order(event.order()));
        return order.apply(event);
    }

    public Optional<OrderState> stateOf(String orderId) {
        Order order = orders.get(orderId);
        return order == null ? Optional.empty() : order.state();
    }

    // ---- Story 3 ----

    public Map<String, Long> lateOrdersPerZone() {
        throw new UnsupportedOperationException("story 3");
    }

    public long lateDeliveriesInLast(Duration window) {
        throw new UnsupportedOperationException("story 3");
    }

    // ---- Story 4 ----

    public List<RestaurantCount> topRestaurants(int k) {
        throw new UnsupportedOperationException("story 4");
    }

    public Optional<Duration> averageDeliveryTime() {
        throw new UnsupportedOperationException("story 4");
    }
}
```

- `orders` is a `ConcurrentHashMap`, and `computeIfAbsent` creates the `Order` the first time an
  order id is seen. It runs the lambda at most once per key, even with many threads. Task 5 needs
  that.
- The Task 3 and Task 4 methods are still stubs. You fill them in later.
- The class comment describes the finished tracker. It will be true by the end of Task 4.

### Step 5: a clock you can move

The tests need a clock they control. Task 3 moves it forward by hand. Create
`src/test/java/com/amigoscode/orders/MutableClock.java`:

```java
package com.amigoscode.orders;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock the test moves by hand. This is why the tracker takes a Clock. */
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

It is the same idea as the rate limiter's clock: a test should never `Thread.sleep` to make time pass.

### Step 6: the tests

Replace the whole of `OrderTrackerTest.java` with:

```java
package com.amigoscode.orders;

import com.amigoscode.orders.ApplyResult.Applied;
import com.amigoscode.orders.ApplyResult.Duplicate;
import com.amigoscode.orders.ApplyResult.Rejected;
import com.amigoscode.orders.ApplyResult.Stale;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiPredicate;

import static com.amigoscode.orders.OrderState.ACCEPTED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.PICKED_UP;
import static com.amigoscode.orders.OrderState.RECEIVED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderTrackerTest {

    static final Instant T0 = Instant.parse("2026-09-19T18:00:00Z");
    static final Duration PROMISE = Duration.ofMinutes(30);

    MutableClock clock;
    OrderTracker tracker;
    AtomicInteger ids = new AtomicInteger();

    @BeforeEach
    void setUp() {
        clock = new MutableClock(T0);
        tracker = new OrderTracker(clock);
    }

    /** An event for an order placed at T0 at restaurant r1 in zone berlin-mitte. */
    OrderEvent event(String orderId, long sequence, OrderState state) {
        return event(orderId, sequence, state, "r1", "berlin-mitte", T0);
    }

    OrderEvent event(String orderId, long sequence, OrderState state, String restaurant, String zone, Instant placedAt) {
        return new OrderEvent("e" + ids.incrementAndGet(), orderId, sequence, state, clock.instant(),
                new OrderDetails(restaurant, zone, placedAt, placedAt.plus(PROMISE)));
    }

    /** Every pair of states the rule allows, as "FROM->TO". */
    static List<String> moves(BiPredicate<OrderState, OrderState> rule) {
        List<String> allowed = new ArrayList<>();
        for (OrderState from : OrderState.values()) {
            for (OrderState to : OrderState.values()) {
                if (rule.test(from, to)) allowed.add(from + "->" + to);
            }
        }
        return allowed;
    }

    @Nested
    class Story1StateMachine {

        @Test
        void happyPathMovesThroughEveryState() {
            assertThat(tracker.apply(event("o1", 1, RECEIVED))).isEqualTo(new Applied(RECEIVED));
            assertThat(tracker.apply(event("o1", 2, ACCEPTED))).isEqualTo(new Applied(ACCEPTED));
            assertThat(tracker.apply(event("o1", 3, PICKED_UP))).isEqualTo(new Applied(PICKED_UP));
            assertThat(tracker.apply(event("o1", 4, DELIVERED))).isEqualTo(new Applied(DELIVERED));
            assertThat(tracker.stateOf("o1")).contains(DELIVERED);
        }

        @Test
        void theLegalMovesAreExactlyTheFiveArrows() {
            assertThat(moves(OrderState::canTransitionTo)).containsExactlyInAnyOrder(
                    "RECEIVED->ACCEPTED", "RECEIVED->CANCELLED",
                    "ACCEPTED->PICKED_UP", "ACCEPTED->CANCELLED",
                    "PICKED_UP->DELIVERED");
        }

        @Test
        void unknownOrderHasNoState() {
            assertThat(tracker.stateOf("nope")).isEmpty();
        }

        @Test
        void cancelFromReceivedOrAccepted() {
            tracker.apply(event("o1", 1, RECEIVED));
            assertThat(tracker.apply(event("o1", 2, CANCELLED))).isEqualTo(new Applied(CANCELLED));

            tracker.apply(event("o2", 1, RECEIVED));
            tracker.apply(event("o2", 2, ACCEPTED));
            assertThat(tracker.apply(event("o2", 3, CANCELLED))).isEqualTo(new Applied(CANCELLED));
        }

        @Test
        void cannotCancelOnceTheRiderHasTheFood() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 2, ACCEPTED));
            tracker.apply(event("o1", 3, PICKED_UP));
            assertThat(tracker.apply(event("o1", 4, CANCELLED))).isEqualTo(new Rejected(PICKED_UP, CANCELLED));
            assertThat(tracker.stateOf("o1")).contains(PICKED_UP);
        }

        @ParameterizedTest(name = "{0} -> {1} is rejected")
        @CsvSource({
                "DELIVERED, CANCELLED", "DELIVERED, RECEIVED", "CANCELLED, ACCEPTED",
                "CANCELLED, DELIVERED", "ACCEPTED, RECEIVED", "PICKED_UP, ACCEPTED", "ACCEPTED, ACCEPTED"})
        void illegalTransitionsAreRejectedAndChangeNothing(OrderState from, OrderState to) {
            tracker.apply(event("o1", 1, from));
            assertThat(tracker.apply(event("o1", 2, to))).isEqualTo(new Rejected(from, to));
            assertThat(tracker.stateOf("o1")).contains(from);
        }

        @Test
        void rejectedEventDoesNotConsumeTheSequence() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 2, RECEIVED));                   // rejected
            assertThat(tracker.apply(event("o1", 2, ACCEPTED))).isEqualTo(new Applied(ACCEPTED));
        }

        @Test
        void ordersAreIndependent() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o2", 1, RECEIVED));
            tracker.apply(event("o2", 2, CANCELLED));
            assertThat(tracker.stateOf("o1")).contains(RECEIVED);
            assertThat(tracker.stateOf("o2")).contains(CANCELLED);
        }

        @Test
        void malformedInputIsAProgrammingErrorNotAResult() {
            OrderDetails details = new OrderDetails("r1", "z1", T0, T0.plus(PROMISE));
            assertThatThrownBy(() -> tracker.apply(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new OrderEvent(" ", "o1", 1, RECEIVED, T0, details))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new OrderEvent("e1", "", 1, RECEIVED, T0, details))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new OrderEvent("e1", "o1", 0, RECEIVED, T0, details))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new OrderEvent("e1", "o1", 1, null, T0, details))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new OrderDetails(" ", "z1", T0, T0.plus(PROMISE)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new OrderDetails("r1", "", T0, T0.plus(PROMISE)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new OrderDetails("r1", "z1", T0, T0.minusSeconds(1)))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new OrderTracker(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new OrderTracker(clock, 0)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void aPromiseAtThePlacementTimeIsAllowed() {
            assertThat(new OrderDetails("r1", "z1", T0, T0).promisedBy()).isEqualTo(T0);
        }
    }
}
```

- `event(...)` builds an event with a fresh `eventId` every time (`e1`, `e2`, ...). Task 2 reuses one
  event object when it wants a duplicate.
- `moves(...)` lists every pair of states a rule allows. `theLegalMovesAreExactlyTheFiveArrows`
  then checks the whole table in one assertion: five arrows, nothing more.
- `illegalTransitionsAreRejectedAndChangeNothing` runs once per CSV row: seven illegal moves,
  including one state to itself.
- The imports cover every later task too.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.860 s -- in com.amigoscode.orders.OrderTrackerTest$Story1StateMachine
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.888 s -- in com.amigoscode.orders.OrderTrackerTest
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

16 tests: 9 single tests plus 7 rows of the CSV. (The `0` line is the outer `OrderTrackerTest` class
itself: its tests are all in the nested classes.) The two tests from the skeleton are gone: the new
`happyPathMovesThroughEveryState` replaces the disabled one and checks every step, not only the last.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.349 s -- in com.amigoscode.orders.Task1StateMachineCheck
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- An illegal move is ordinary data on a stream. Returning `Rejected` keeps the consumer alive; an
  exception would kill the consumer loop or need poison-pill handling.
- Broken input is different: it is a bug, so it throws, and it throws before the object exists.

---

## Task 2: Duplicates and Out-of-Order Messages (25 min)

**The idea:** the stream delivers every event *at least once*, and not always in order. Each event
has an `eventId` (repeated only on redelivery) and a `sequence` per order (1, 2, 3, ...). Three cases:

| Case | Example | Answer |
|---|---|---|
| Same `eventId` again | ACCEPTED delivered twice | `Duplicate`, change nothing |
| Older or equal `sequence` | ACCEPTED (2) arrives after PICKED_UP (3) | `Stale`, change nothing |
| A gap | PICKED_UP (3) arrives while the order is RECEIVED (1) | accept it if PICKED_UP is *reachable* |

The gap is a decision. This solution chooses **accept-the-latest**: the producer numbers the events,
so the newest one is the truth. ACCEPTED (2) will arrive later and be `Stale`. The other choice is to
buffer PICKED_UP until ACCEPTED arrives; then you must answer "how big may the buffer grow?" and
"what if ACCEPTED never comes?".

### Step 1: the tests first

Add to `OrderTrackerTest`, below the `Story1StateMachine` class:

```java
    @Nested
    class Story2DuplicatesAndOrdering {

        @Test
        void redeliveredEventIsIgnored() {
            OrderEvent accepted = event("o1", 2, ACCEPTED);
            tracker.apply(event("o1", 1, RECEIVED));
            assertThat(tracker.apply(accepted)).isEqualTo(new Applied(ACCEPTED));
            assertThat(tracker.apply(accepted)).isEqualTo(new Duplicate());
            assertThat(tracker.apply(accepted)).isEqualTo(new Duplicate());
            assertThat(tracker.stateOf("o1")).contains(ACCEPTED);
        }

        @Test
        void duplicateIsReportedAsDuplicateEvenAfterNewerEvents() {
            OrderEvent received = event("o1", 1, RECEIVED);
            tracker.apply(received);
            tracker.apply(event("o1", 2, ACCEPTED));
            assertThat(tracker.apply(received)).isEqualTo(new Duplicate());
        }

        @Test
        void redeliveredRejectedEventIsADuplicateToo() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 2, DELIVERED));
            OrderEvent illegal = event("o1", 3, ACCEPTED);
            assertThat(tracker.apply(illegal)).isEqualTo(new Rejected(DELIVERED, ACCEPTED));
            assertThat(tracker.apply(illegal)).isEqualTo(new Duplicate());
        }

        @Test
        void redeliveredStaleEventIsADuplicateToo() {
            OrderEvent lateAccepted = event("o1", 2, ACCEPTED);
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 3, PICKED_UP));
            assertThat(tracker.apply(lateAccepted)).isEqualTo(new Stale(3));
            assertThat(tracker.apply(lateAccepted)).isEqualTo(new Duplicate());
        }

        @Test
        void olderSequenceIsIgnoredAsStale() {
            OrderEvent lateAccepted = event("o1", 2, ACCEPTED);
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 3, PICKED_UP));
            assertThat(tracker.apply(lateAccepted)).isEqualTo(new Stale(3));
            assertThat(tracker.stateOf("o1")).contains(PICKED_UP);
        }

        @Test
        void sameSequenceWithADifferentEventIdIsStale() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 2, ACCEPTED));
            assertThat(tracker.apply(event("o1", 2, CANCELLED))).isEqualTo(new Stale(2));
            assertThat(tracker.stateOf("o1")).contains(ACCEPTED);
        }

        @Test
        void reachableMeansOneOrMoreLegalMovesAhead() {
            assertThat(moves(OrderState::canReach)).containsExactlyInAnyOrder(
                    "RECEIVED->ACCEPTED", "RECEIVED->PICKED_UP", "RECEIVED->DELIVERED", "RECEIVED->CANCELLED",
                    "ACCEPTED->PICKED_UP", "ACCEPTED->DELIVERED", "ACCEPTED->CANCELLED",
                    "PICKED_UP->DELIVERED");
        }

        @Test
        void gapIsAcceptedWhenTheNewStateIsReachable() {
            tracker.apply(event("o1", 1, RECEIVED));
            // ACCEPTED (seq 2) is still in flight
            assertThat(tracker.apply(event("o1", 3, PICKED_UP))).isEqualTo(new Applied(PICKED_UP));
            assertThat(tracker.apply(event("o1", 2, ACCEPTED))).isEqualTo(new Stale(3));
            assertThat(tracker.stateOf("o1")).contains(PICKED_UP);
        }

        @Test
        void gapIsRejectedWhenTheNewStateIsNotReachable() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o1", 2, ACCEPTED));
            tracker.apply(event("o1", 3, PICKED_UP));
            assertThat(tracker.apply(event("o1", 5, CANCELLED))).isEqualTo(new Rejected(PICKED_UP, CANCELLED));
        }

        @Test
        void firstEventSeenNeedNotBeReceived() {
            // Out of order across the whole order: DELIVERED arrives before anything else.
            assertThat(tracker.apply(event("o1", 4, DELIVERED))).isEqualTo(new Applied(DELIVERED));
            assertThat(tracker.apply(event("o1", 1, RECEIVED))).isEqualTo(new Stale(4));
            assertThat(tracker.stateOf("o1")).contains(DELIVERED);
        }

        @Test
        void fullyShuffledStreamWithDuplicatesEndsInTheLatestState() {
            OrderEvent r = event("o1", 1, RECEIVED), a = event("o1", 2, ACCEPTED),
                    p = event("o1", 3, PICKED_UP), d = event("o1", 4, DELIVERED);
            for (OrderEvent e : new OrderEvent[]{a, r, a, d, p, r, d}) tracker.apply(e);
            assertThat(tracker.stateOf("o1")).contains(DELIVERED);
        }
    }
```

Run them before writing any code:

```bash
./mvnw test
```

```
[ERROR] COMPILATION ERROR :
[ERROR] .../src/test/java/com/amigoscode/orders/OrderTrackerTest.java:[221,30] invalid method reference
  cannot find symbol
    symbol:   method canReach(com.amigoscode.orders.OrderState,com.amigoscode.orders.OrderState)
    location: class com.amigoscode.orders.OrderState
[INFO] BUILD FAILURE
```

It does not even compile: `reachableMeansOneOrMoreLegalMovesAhead` uses `OrderState::canReach`, which
does not exist yet. The compiler is telling you what to write next.

### Step 2: "one or more steps away"

Add to `OrderState`, below `canTransitionTo`:

```java
    /**
     * True when {@code target} is one or more legal steps away. Used for gaps in the stream:
     * PICKED_UP may follow RECEIVED if the ACCEPTED event is still in flight.
     */
    public boolean canReach(OrderState target) {
        for (OrderState step : next()) {
            if (step == target || step.canReach(target)) return true;
        }
        return false;
    }
```

It walks the table. From RECEIVED, can you reach DELIVERED? RECEIVED's next steps are ACCEPTED and
CANCELLED; from ACCEPTED you reach PICKED_UP, and from there DELIVERED. Yes. From PICKED_UP, can you
reach CANCELLED? Its only next step is DELIVERED, which has none. No.

The recursion always ends, because the table only goes forward.

### Step 3: remember what you have seen

In `Order.java`, replace the two fields

```java
    private final OrderDetails details;
    private OrderState state;          // null until the first event is applied
```

with:

```java
    private final OrderDetails details;
    private final Set<String> seenEventIds = new HashSet<>();
    private OrderState state;          // null until the first event is applied
    private long sequence;             // 0 until the first event is applied
```

Then replace `apply` with:

```java
    synchronized ApplyResult apply(OrderEvent event) {
        if (!seenEventIds.add(event.eventId())) return new ApplyResult.Duplicate();
        if (event.sequence() <= sequence) return new ApplyResult.Stale(sequence);
        // Accept-the-latest: a gap in the sequence is fine as long as the target is reachable.
        if (state != null && !state.canReach(event.state())) {
            return new ApplyResult.Rejected(state, event.state());
        }
        state = event.state();
        sequence = event.sequence();
        return new ApplyResult.Applied(state);
    }
```

Read it top to bottom. The order of the checks is the design:

1. **Duplicate first.** `seenEventIds.add` returns `false` when the id is already there. It records
   the id for *every* event that gets past this line: applied, stale or rejected. So a redelivery
   always answers `Duplicate`, however late it comes.
2. **Then stale.** A sequence that is not newer than the last applied one is old news. Equal
   sequence with a different `eventId` is also `Stale`: two different events cannot both be
   number 2, so the one that arrived second loses.
3. **Then the rules.** `canReach` instead of `canTransitionTo`: that one word is the gap decision.
4. A rejected event does not move `sequence`. The real event with that number can still come.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.447 s -- in com.amigoscode.orders.OrderTrackerTest$Story2DuplicatesAndOrdering
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.413 s -- in com.amigoscode.orders.OrderTrackerTest$Story1StateMachine
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.923 s -- in com.amigoscode.orders.OrderTrackerTest
[INFO] Tests run: 27, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

27 tests: 16 from Task 1 and 11 new ones. Task 1's tests still pass with `canReach`: every one of them
moves one step at a time, and one step is "one or more steps".

### Break it on purpose: back to one step at a time

In `Order.apply`, change `canReach` back to `canTransitionTo` and run the tests:

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.fullyShuffledStreamWithDuplicatesEndsInTheLatestState:257
Expecting actual:
  Optional[PICKED_UP]
to contain:
  DELIVERED
but did not.
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.gapIsAcceptedWhenTheNewStateIsReachable:231
expected: Applied[state=PICKED_UP]
 but was: Rejected[current=RECEIVED, attempted=PICKED_UP]
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.olderSequenceIsIgnoredAsStale:207
expected: Stale[currentSequence=3]
 but was: Applied[state=ACCEPTED]
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.redeliveredRejectedEventIsADuplicateToo:189
expected: Rejected[current=DELIVERED, attempted=ACCEPTED]
 but was: Applied[state=ACCEPTED]
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.redeliveredStaleEventIsADuplicateToo:198
expected: Stale[currentSequence=3]
 but was: Applied[state=ACCEPTED]
[ERROR] Tests run: 27, Failures: 5, Errors: 0, Skipped: 0
```

Five failures from one word. `gapIsAcceptedWhenTheNewStateIsReachable` is the direct one: PICKED_UP
after RECEIVED is now `Rejected`. The other four are the knock-on effect. Once the gap is rejected,
the order is still at RECEIVED with sequence 1, so the late ACCEPTED is no longer stale: it is
*applied*, and the order says ACCEPTED although the rider already has the food. With one-step rules
and no buffer, any gap loses the newest event. Change it back to `canReach`.

### Break it on purpose: remember only applied events

Now try the other tempting version: check with `contains` at the top, and call
`seenEventIds.add(...)` only just before `state = event.state();`. Run the tests:

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.redeliveredRejectedEventIsADuplicateToo:190
expected: Duplicate[]
 but was: Rejected[current=DELIVERED, attempted=ACCEPTED]
[ERROR]   OrderTrackerTest$Story2DuplicatesAndOrdering.redeliveredStaleEventIsADuplicateToo:199
expected: Duplicate[]
 but was: Stale[currentSequence=3]
[ERROR] Tests run: 27, Failures: 2, Errors: 0, Skipped: 0
```

The state is still right, so it is easy to think this version is fine. It is not: a redelivered
stale or rejected event now gets `Stale` or `Rejected` again, so a consumer that counts rejections or
dead-letters them would count the same event twice. Put the code back: `add` at the top, for every
event.

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.257 s -- in com.amigoscode.orders.Task2DuplicatesAndOrderingCheck
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- At-least-once delivery plus an idempotent consumer is how most real systems get "exactly once"
  *effects*. The `eventId` set is the idempotency check.
- Duplicate, stale and gap are three different problems with three different answers. Name them
  out loud before you code.
- Accept-the-latest or buffer is a trade-off. Either is fine with a reason and a test.

---

## Task 3: Late Orders per Zone (20 min)

**The idea:** two questions about time. "Which open orders are past their promise *right now*?" and
"How many late deliveries happened in the last N minutes?". Both read the injected `Clock`, never
`Instant.now()`, so a test can move time by hand.

Ask this out loud before coding: **event time or processing time?** A delivery happened at the
event's `occurredAt`. The consumer may process it minutes later. The window counts the delivery at
the time it *happened*.

### Step 1: the tests first

Add to `OrderTrackerTest`, below the `Story2DuplicatesAndOrdering` class:

```java
    @Nested
    class Story3LateOrders {

        @Test
        void countsOpenOrdersPastTheirPromisePerZone() {
            tracker.apply(event("o1", 1, RECEIVED, "r1", "mitte", T0));
            tracker.apply(event("o2", 1, RECEIVED, "r1", "mitte", T0));
            tracker.apply(event("o3", 1, RECEIVED, "r2", "kreuzberg", T0));
            tracker.apply(event("o4", 1, RECEIVED, "r2", "kreuzberg", T0.plus(Duration.ofMinutes(20))));
            assertThat(tracker.lateOrdersPerZone()).isEmpty();

            clock.advance(Duration.ofMinutes(31));
            assertThat(tracker.lateOrdersPerZone()).isEqualTo(Map.of("mitte", 2L, "kreuzberg", 1L));

            clock.advance(Duration.ofMinutes(20));
            assertThat(tracker.lateOrdersPerZone()).isEqualTo(Map.of("mitte", 2L, "kreuzberg", 2L));
        }

        @Test
        void exactlyAtThePromisedTimeIsNotLate() {
            tracker.apply(event("o1", 1, RECEIVED));
            clock.advance(PROMISE);
            assertThat(tracker.lateOrdersPerZone()).isEmpty();
            clock.advance(Duration.ofMillis(1));
            assertThat(tracker.lateOrdersPerZone()).containsEntry("berlin-mitte", 1L);
        }

        @Test
        void deliveredAndCancelledOrdersAreNeverLate() {
            tracker.apply(event("o1", 1, RECEIVED));
            tracker.apply(event("o2", 1, RECEIVED));
            tracker.apply(event("o3", 1, RECEIVED));
            clock.advance(Duration.ofMinutes(40));
            tracker.apply(event("o1", 4, DELIVERED));
            tracker.apply(event("o2", 2, CANCELLED));
            assertThat(tracker.lateOrdersPerZone()).isEqualTo(Map.of("berlin-mitte", 1L));
        }

        @Test
        void countsLateDeliveriesInASlidingWindow() {
            tracker.apply(event("onTime", 1, RECEIVED));
            tracker.apply(event("late1", 1, RECEIVED));
            tracker.apply(event("late2", 1, RECEIVED));

            clock.advance(Duration.ofMinutes(25));
            tracker.apply(event("onTime", 4, DELIVERED));        // 25 min: on time
            clock.advance(Duration.ofMinutes(10));
            tracker.apply(event("late1", 4, DELIVERED));         // 35 min: late
            clock.advance(Duration.ofMinutes(10));
            tracker.apply(event("late2", 4, DELIVERED));         // 45 min: late

            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(15))).isEqualTo(2);
            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(5))).isEqualTo(1);

            clock.advance(Duration.ofMinutes(10));               // now T0+55: late1 at 35 is 20 min ago
            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(20))).isEqualTo(1); // boundary excluded
            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(21))).isEqualTo(2);
            clock.advance(Duration.ofHours(1));
            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(30))).isZero();
        }

        @Test
        void deliveredExactlyAtThePromisedTimeIsNotALateDelivery() {
            tracker.apply(event("onTheDot", 1, RECEIVED));
            tracker.apply(event("oneMsLate", 1, RECEIVED));
            clock.advance(PROMISE);
            tracker.apply(event("onTheDot", 4, DELIVERED));      // at T0+30, the promised time
            clock.advance(Duration.ofMillis(1));
            tracker.apply(event("oneMsLate", 4, DELIVERED));
            assertThat(tracker.lateDeliveriesInLast(Duration.ofHours(1))).isEqualTo(1);
        }

        @Test
        void aDeliveryStampedAfterNowIsNotInTheWindowYet() {
            tracker.apply(event("o1", 1, RECEIVED));
            OrderDetails details = new OrderDetails("r1", "berlin-mitte", T0, T0.plus(PROMISE));
            Instant deliveredAt = T0.plus(Duration.ofMinutes(40));   // the producer's clock is ahead of ours
            tracker.apply(new OrderEvent("ahead", "o1", 4, DELIVERED, deliveredAt, details));
            clock.advance(Duration.ofMinutes(39));
            assertThat(tracker.lateDeliveriesInLast(Duration.ofHours(1))).isZero();
            clock.advance(Duration.ofMinutes(1));
            assertThat(tracker.lateDeliveriesInLast(Duration.ofHours(1))).isEqualTo(1);
        }

        @Test
        void windowUsesTheEventTimeOfTheDelivery() {
            tracker.apply(event("o1", 1, RECEIVED));
            clock.advance(Duration.ofMinutes(40));
            tracker.apply(event("o1", 4, DELIVERED));            // delivered at T0+40, late
            clock.advance(Duration.ofMinutes(30));               // the consumer is 30 min behind
            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(10))).isZero();
            assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(31))).isEqualTo(1);
        }

        @Test
        void rejectsAnEmptyWindow() {
            assertThatThrownBy(() -> tracker.lateDeliveriesInLast(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tracker.lateDeliveriesInLast(Duration.ofMinutes(-1))).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> tracker.lateDeliveriesInLast(null)).isInstanceOf(NullPointerException.class);
        }
    }
```

```bash
./mvnw test
```

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story3LateOrders.rejectsAnEmptyWindow:357
Expecting actual throwable to be an instance of:
  java.lang.IllegalArgumentException
but was:
  java.lang.UnsupportedOperationException: story 3
[ERROR] Errors:
[ERROR]   OrderTrackerTest$Story3LateOrders.aDeliveryStampedAfterNowIsNotInTheWindowYet:340 » UnsupportedOperation story 3
[ERROR]   OrderTrackerTest$Story3LateOrders.countsLateDeliveriesInASlidingWindow:312 » UnsupportedOperation story 3
[ERROR]   OrderTrackerTest$Story3LateOrders.countsOpenOrdersPastTheirPromisePerZone:270 » UnsupportedOperation story 3
[ERROR]   OrderTrackerTest$Story3LateOrders.deliveredAndCancelledOrdersAreNeverLate:296 » UnsupportedOperation story 3
[ERROR]   OrderTrackerTest$Story3LateOrders.deliveredExactlyAtThePromisedTimeIsNotALateDelivery:330 » UnsupportedOperation story 3
[ERROR]   OrderTrackerTest$Story3LateOrders.exactlyAtThePromisedTimeIsNotLate:283 » UnsupportedOperation story 3
[ERROR]   OrderTrackerTest$Story3LateOrders.windowUsesTheEventTimeOfTheDelivery:351 » UnsupportedOperation story 3
[ERROR] Tests run: 35, Failures: 1, Errors: 7, Skipped: 0
```

All eight fail, because the two methods are still stubs. An *error* is an exception the test did not
expect; a *failure* is an assertion that did not hold. `rejectsAnEmptyWindow` expected an exception,
just a different one, so it is the one failure.

### Step 2: terminal states

Add to `OrderState`, below `canReach`:

```java
    public boolean isTerminal() {
        return this == DELIVERED || this == CANCELLED;
    }
```

### Step 3: what an order knows about lateness

In `Order.java`, add this field below `private long sequence;`:

```java
    private Instant deliveredAt;
```

In `apply`, add this line just below `sequence = event.sequence();`:

```java
        if (state == OrderState.DELIVERED) deliveredAt = event.occurredAt();
```

Add to the class, below `state()`:

```java
    synchronized boolean isLateAt(Instant now) {
        return state != null && !state.isTerminal() && now.isAfter(details.promisedBy());
    }

    /** When this order was delivered after its promised time, the delivery instant. */
    synchronized Optional<Instant> lateDeliveryAt() {
        if (deliveredAt == null || !deliveredAt.isAfter(details.promisedBy())) return Optional.empty();
        return Optional.of(deliveredAt);
    }
```

- `now.isAfter(promisedBy)` is false when they are equal. Exactly on time is not late.
- `deliveredAt` comes from the event: event time. It is set once, because DELIVERED is terminal.

### Step 4: the tracker's two answers

In `OrderTracker.java`, replace the `lateOrdersPerZone` and `lateDeliveriesInLast` stubs with:

```java
    /** Open orders past their promised time, per zone. Zones with none are left out. */
    public Map<String, Long> lateOrdersPerZone() {
        Instant now = clock.instant();
        Map<String, Long> perZone = new TreeMap<>();
        for (Order order : orders.values()) {
            if (order.isLateAt(now)) perZone.merge(order.details().zoneId(), 1L, Long::sum);
        }
        return perZone;
    }

    /** Orders delivered after their promised time, with the delivery in (now - window, now]. */
    public long lateDeliveriesInLast(Duration window) {
        Objects.requireNonNull(window, "window");
        if (window.isNegative() || window.isZero()) throw new IllegalArgumentException("window must be positive");
        Instant now = clock.instant();
        Instant from = now.minus(window);
        return orders.values().stream()
                .flatMap(order -> order.lateDeliveryAt().stream())
                .filter(at -> at.isAfter(from) && !at.isAfter(now))
                .count();
    }
```

- `clock.instant()` is read **once** per call, so every order is judged against the same "now".
- The window is `(now - window, now]`: `isAfter(from)` leaves the start out, `!isAfter(now)` keeps
  `now` in and leaves out a delivery stamped in the future (a producer whose clock runs ahead).
- A `TreeMap` keeps the zones sorted, which makes the result easy to read in a log. Zones with no
  late orders never get an entry.
- Both methods scan every order. That is a fine first answer. With ten million orders you would
  evict terminal orders, or keep a per-zone counter that `apply` updates. Say so, then move on.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.362 s -- in com.amigoscode.orders.OrderTrackerTest$Story3LateOrders
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.176 s -- in com.amigoscode.orders.OrderTrackerTest$Story2DuplicatesAndOrdering
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.210 s -- in com.amigoscode.orders.OrderTrackerTest$Story1StateMachine
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.828 s -- in com.amigoscode.orders.OrderTrackerTest
[INFO] Tests run: 35, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

35 tests. Look at the times: the tests cover more than an hour and a half of order time and run in
well under a second, because no test waits. `clock.advance(...)` moves time instantly.

### Break it on purpose: late at the promised time

In `Order.isLateAt`, change `now.isAfter(details.promisedBy())` to
`!now.isBefore(details.promisedBy())`. That reads almost the same. Run the tests:

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story3LateOrders.exactlyAtThePromisedTimeIsNotLate:283
Expecting empty but was: {"berlin-mitte"=1L}
[ERROR] Tests run: 35, Failures: 1, Errors: 0, Skipped: 0
```

Only the boundary test catches it. Every other test checks a time well before or well after the
promise, where both versions agree. This is why you test the edge itself, and one millisecond past
it. Change it back.

### Break it on purpose: processing time

In `Order.apply`, change `deliveredAt = event.occurredAt();` to
`deliveredAt = java.time.Instant.now();`. Run the tests:

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story3LateOrders.aDeliveryStampedAfterNowIsNotInTheWindowYet:342
expected: 1L
 but was: 0L
[ERROR]   OrderTrackerTest$Story3LateOrders.countsLateDeliveriesInASlidingWindow:312
expected: 2L
 but was: 0L
[ERROR]   OrderTrackerTest$Story3LateOrders.deliveredExactlyAtThePromisedTimeIsNotALateDelivery:330
expected: 1L
 but was: 0L
[ERROR]   OrderTrackerTest$Story3LateOrders.windowUsesTheEventTimeOfTheDelivery:351
expected: 1L
 but was: 0L
[ERROR] Tests run: 35, Failures: 4, Errors: 0, Skipped: 0
```

`Instant.now()` is the real time on your machine, not the test's clock (the evening of 2026-09-19,
plus whatever the test advanced). Every delivery is stamped far outside the test's window, so none is
counted. That is two mistakes in one line: processing time instead
of event time, and the system clock instead of the injected one. Put `event.occurredAt()` back.

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.151 s -- in com.amigoscode.orders.Task3LateOrdersCheck
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Inject the `Clock`. Fifty tests that each `Thread.sleep` for a minute take fifty minutes; with a
  clock you move, they take milliseconds.
- Event time, not processing time, for anything that asks "when did it happen?". A consumer that
  falls behind must still give the right answer.
- Write the window as `(start, end]` and test both edges.

---

## Task 4: Top Restaurants and Average Delivery Time (25 min)

**The idea:** two running aggregates, each in its own small class that guards itself with
`synchronized`.

- **Top restaurants:** count orders per restaurant placed in the last hour. Events arrive out of
  order, so the oldest order is not always the first one you saw. A **min-heap on `placedAt`** always
  has the oldest order on top, so eviction is "pop while the top is too old".
- **Average delivery time:** keep the last N durations in a ring (`ArrayDeque`) and a running sum.
  Add the new one, subtract the one that falls out. Each delivery is O(1).

### Step 1: the tests first

Add to `OrderTrackerTest`, below the `Story3LateOrders` class:

```java
    @Nested
    class Story4TopRestaurantsAndAverage {

        void place(String orderId, String restaurant) {
            tracker.apply(event(orderId, 1, RECEIVED, restaurant, "z1", clock.instant()));
        }

        @Test
        void topKByOrdersInTheLastHourBusiestFirst() {
            place("o1", "pizza"); place("o2", "pizza"); place("o3", "pizza");
            place("o4", "sushi"); place("o5", "sushi");
            place("o6", "doner");
            assertThat(tracker.topRestaurants(2)).containsExactly(
                    new RestaurantCount("pizza", 3), new RestaurantCount("sushi", 2));
            assertThat(tracker.topRestaurants(10)).hasSize(3);
        }

        @Test
        void tiesAreBrokenByRestaurantIdSoTheAnswerIsStable() {
            place("o1", "b"); place("o2", "a"); place("o3", "c");
            assertThat(tracker.topRestaurants(2)).containsExactly(
                    new RestaurantCount("a", 1), new RestaurantCount("b", 1));
        }

        @Test
        void ordersOlderThanAnHourAreEvicted() {
            place("o1", "pizza"); place("o2", "pizza");
            clock.advance(Duration.ofMinutes(30));
            place("o3", "sushi");
            clock.advance(Duration.ofMinutes(30));               // pizza orders are exactly 1h old
            assertThat(tracker.topRestaurants(5)).containsExactly(new RestaurantCount("sushi", 1));
            clock.advance(Duration.ofMinutes(31));
            assertThat(tracker.topRestaurants(5)).isEmpty();
        }

        @Test
        void evictsByPlacedAtEvenWhenOrdersArriveOutOfOrder() {
            clock.advance(Duration.ofMinutes(30));
            place("newer", "sushi");                                                       // placed T0+30, arrives first
            tracker.apply(event("older", 1, RECEIVED, "pizza", "z1", T0));                 // placed T0, arrives second
            assertThat(tracker.topRestaurants(5)).hasSize(2);
            clock.advance(Duration.ofMinutes(30));                                         // now T0+60: older is 1h old
            assertThat(tracker.topRestaurants(5)).containsExactly(new RestaurantCount("sushi", 1));
        }

        @Test
        void countsEachOrderOnceHoweverManyEventsItHas() {
            place("o1", "pizza");
            tracker.apply(event("o1", 2, ACCEPTED, "pizza", "z1", T0));
            tracker.apply(event("o1", 3, PICKED_UP, "pizza", "z1", T0));
            assertThat(tracker.topRestaurants(1)).containsExactly(new RestaurantCount("pizza", 1));
        }

        @Test
        void countsByPlacedAtEvenWhenTheEventArrivesLate() {
            clock.advance(Duration.ofMinutes(90));
            tracker.apply(event("old", 1, RECEIVED, "pizza", "z1", T0));                          // placed 90 min ago
            tracker.apply(event("recent", 1, RECEIVED, "sushi", "z1", T0.plus(Duration.ofMinutes(60))));
            assertThat(tracker.topRestaurants(5)).containsExactly(new RestaurantCount("sushi", 1));
        }

        @Test
        void rejectsNonPositiveK() {
            assertThatThrownBy(() -> tracker.topRestaurants(0)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void noDeliveriesMeansNoAverage() {
            assertThat(tracker.averageDeliveryTime()).isEmpty();
        }

        @Test
        void movingAverageOverTheLastNDeliveries() {
            tracker = new OrderTracker(clock, 3);
            deliverAfter("o1", Duration.ofMinutes(10));
            assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(10));
            deliverAfter("o2", Duration.ofMinutes(20));
            deliverAfter("o3", Duration.ofMinutes(30));
            assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(20));
            deliverAfter("o4", Duration.ofMinutes(40));         // o1 drops out: (20+30+40)/3
            assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(30));
        }

        @Test
        void cancelledAndDuplicateDeliveriesDoNotSkewTheAverage() {
            deliverAfter("o1", Duration.ofMinutes(20));
            OrderEvent delivered = event("o2", 4, DELIVERED, "r1", "z1", clock.instant().minus(Duration.ofMinutes(40)));
            tracker.apply(delivered);
            tracker.apply(delivered);                            // redelivery
            place("o3", "r1");
            tracker.apply(event("o3", 2, CANCELLED, "r1", "z1", clock.instant()));
            assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(30));
        }

        @Test
        void aDeliveredEventAfterACancelIsRejectedAndNotAveraged() {
            deliverAfter("o1", Duration.ofMinutes(20));
            Instant placedAt = clock.instant();
            tracker.apply(event("o2", 1, RECEIVED, "r1", "z1", placedAt));
            tracker.apply(event("o2", 2, CANCELLED, "r1", "z1", placedAt));
            clock.advance(Duration.ofMinutes(60));
            assertThat(tracker.apply(event("o2", 3, DELIVERED, "r1", "z1", placedAt)))
                    .isEqualTo(new Rejected(CANCELLED, DELIVERED));
            assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(20));
        }

        void deliverAfter(String orderId, Duration took) {
            Instant placedAt = clock.instant();
            tracker.apply(event(orderId, 1, RECEIVED, "r1", "z1", placedAt));
            clock.advance(took);
            tracker.apply(event(orderId, 4, DELIVERED, "r1", "z1", placedAt));
        }
    }
```

They call `topRestaurants` and `averageDeliveryTime`, which are still stubs. Write the code next.

### Step 2: orders per restaurant in a sliding window

Create `RecentOrders.java`:

```java
package com.amigoscode.orders;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Orders per restaurant over a sliding window. A min-heap on placedAt finds what to evict even
 * when orders arrive out of order; a second, size-K heap picks the top restaurants.
 */
final class RecentOrders {

    private record Placement(Instant placedAt, String restaurantId) {}

    private static final Comparator<RestaurantCount> BUSIEST_FIRST =
            Comparator.comparingLong(RestaurantCount::orders).reversed()
                    .thenComparing(RestaurantCount::restaurantId);

    private final Duration window;
    private final PriorityQueue<Placement> byTime = new PriorityQueue<>(Comparator.comparing(Placement::placedAt));
    private final Map<String, Long> counts = new HashMap<>();

    RecentOrders(Duration window) {
        this.window = window;
    }

    synchronized void record(String restaurantId, Instant placedAt, Instant now) {
        if (!placedAt.isAfter(now.minus(window))) return; // already outside the window
        byTime.add(new Placement(placedAt, restaurantId));
        counts.merge(restaurantId, 1L, Long::sum);
    }

    synchronized List<RestaurantCount> top(int k, Instant now) {
        evictUpTo(now.minus(window));
        // Min-heap of size k: the root is the weakest of the current top k.
        PriorityQueue<RestaurantCount> heap = new PriorityQueue<>(k + 1, BUSIEST_FIRST.reversed());
        counts.forEach((restaurant, count) -> {
            heap.add(new RestaurantCount(restaurant, count));
            if (heap.size() > k) heap.poll();
        });
        return heap.stream().sorted(BUSIEST_FIRST).toList();
    }

    private void evictUpTo(Instant cutoff) {
        while (!byTime.isEmpty() && !byTime.peek().placedAt().isAfter(cutoff)) {
            Placement old = byTime.poll();
            counts.computeIfPresent(old.restaurantId(), (id, c) -> c == 1 ? null : c - 1);
        }
    }
}
```

- `record` skips an order already outside the window: it arrived too late to count.
- `top` evicts first, then keeps a heap of at most `k` restaurants whose root is the *weakest* of
  the current top k. Each new restaurant pushes in and, if the heap is too big, the weakest pops
  out. That is O(r log k) for r restaurants, instead of sorting all of them.
- `BUSIEST_FIRST` breaks ties by restaurant id, so the same data always gives the same answer.
- Like Task 3, the start of the window is left out: an order placed exactly one hour ago is gone.

### Step 3: the moving average

Create `DeliveryTimes.java`:

```java
package com.amigoscode.orders;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/** Moving average over the last N delivery times, O(1) per delivery with a running sum. */
final class DeliveryTimes {

    private final int capacity;
    private final Deque<Duration> last = new ArrayDeque<>();
    private Duration sum = Duration.ZERO;

    DeliveryTimes(int capacity) {
        this.capacity = capacity;
    }

    synchronized void record(Duration deliveryTime) {
        last.addLast(deliveryTime);
        sum = sum.plus(deliveryTime);
        if (last.size() > capacity) sum = sum.minus(last.removeFirst());
    }

    synchronized Optional<Duration> average() {
        return last.isEmpty() ? Optional.empty() : Optional.of(sum.dividedBy(last.size()));
    }
}
```

### Step 4: wire them into the tracker

In `OrderTracker.java`, replace the line

```java
    static final int DEFAULT_AVERAGE_OVER = 100;
```

with:

```java
    static final Duration TOP_RESTAURANTS_WINDOW = Duration.ofHours(1);
    static final int DEFAULT_AVERAGE_OVER = 100;
```

Below the `orders` field, add:

```java
    private final RecentOrders recentOrders = new RecentOrders(TOP_RESTAURANTS_WINDOW);
    private final DeliveryTimes deliveryTimes;
```

In the second constructor, add this line at the end:

```java
        this.deliveryTimes = new DeliveryTimes(averageOverLastN);
```

Replace `apply` with:

```java
    public ApplyResult apply(OrderEvent event) {
        Objects.requireNonNull(event, "event");
        boolean[] created = {false};
        Order order = orders.computeIfAbsent(event.orderId(), id -> {
            created[0] = true;
            return new Order(event.order());
        });
        if (created[0]) {
            recentOrders.record(event.order().restaurantId(), event.order().placedAt(), clock.instant());
        }
        ApplyResult result = order.apply(event);
        if (result instanceof ApplyResult.Applied(OrderState state) && state == OrderState.DELIVERED) {
            // DELIVERED is terminal, so this runs at most once per order.
            deliveryTimes.record(Duration.between(order.details().placedAt(), event.occurredAt()));
        }
        return result;
    }
```

Replace the `topRestaurants` and `averageDeliveryTime` stubs with:

```java
    /** The k restaurants with the most orders placed in the last hour, busiest first. */
    public List<RestaurantCount> topRestaurants(int k) {
        if (k <= 0) throw new IllegalArgumentException("k must be positive");
        return recentOrders.top(k, clock.instant());
    }

    /** Average of placedAt-to-delivered over the last N delivered orders. */
    public Optional<Duration> averageDeliveryTime() {
        return deliveryTimes.average();
    }
```

- **Counted once per order.** `created[0]` is set inside the `computeIfAbsent` lambda, which runs
  only for the first event of an order. So the order is counted once, whatever number of events it
  has, and whichever event comes first. (A lambda cannot change a local variable, so a one-element
  array is the usual trick.)
- **Recorded once per delivery.** Only `Applied(DELIVERED)` records a delivery time. A redelivered
  DELIVERED is `Duplicate`; a DELIVERED after CANCELLED is `Rejected`. Neither is recorded, and
  DELIVERED is terminal, so it can be applied at most once.
- The pattern `result instanceof ApplyResult.Applied(OrderState state) && ...` is a *record pattern*
  (Java 21): it checks the type and pulls out the `state` in one step.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.401 s -- in com.amigoscode.orders.OrderTrackerTest$Story4TopRestaurantsAndAverage
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.065 s -- in com.amigoscode.orders.OrderTrackerTest$Story3LateOrders
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.100 s -- in com.amigoscode.orders.OrderTrackerTest$Story2DuplicatesAndOrdering
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.234 s -- in com.amigoscode.orders.OrderTrackerTest$Story1StateMachine
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.969 s -- in com.amigoscode.orders.OrderTrackerTest
[INFO] Tests run: 46, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

46 tests, all single-threaded so far.

### Break it on purpose: a plain queue instead of the heap

In `RecentOrders`, change the `byTime` field to a first-in, first-out queue:

```java
    private final java.util.ArrayDeque<Placement> byTime = new java.util.ArrayDeque<>();
```

It still compiles: `ArrayDeque` has the same `add`, `peek` and `poll`. Run the tests:

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story4TopRestaurantsAndAverage.evictsByPlacedAtEvenWhenOrdersArriveOutOfOrder:405
Expecting actual:
  [RestaurantCount[restaurantId=pizza, orders=1],
    RestaurantCount[restaurantId=sushi, orders=1]]
to contain exactly (and in same order):
  [RestaurantCount[restaurantId=sushi, orders=1]]
but some elements were not expected:
  [RestaurantCount[restaurantId=pizza, orders=1]]
[ERROR] Tests run: 46, Failures: 1, Errors: 0, Skipped: 0
```

The newer sushi order arrived first, so it sits at the front of the queue. Eviction looks at the
front, sees an order that is still fresh, and stops. The older pizza order behind it is an hour old
and is never removed. Every other test places orders in time order, where a queue and a heap behave
the same; only the out-of-order test tells them apart. Put the `PriorityQueue` back.

### Break it on purpose: count every event

In `OrderTracker.apply`, change `if (created[0]) {` to `if (true) {`. Run the tests:

```
[ERROR] Failures:
[ERROR]   OrderTrackerTest$Story4TopRestaurantsAndAverage.countsEachOrderOnceHoweverManyEventsItHas:413
Expecting actual:
  [RestaurantCount[restaurantId=pizza, orders=3]]
to contain exactly (and in same order):
  [RestaurantCount[restaurantId=pizza, orders=1]]
but some elements were not found:
  [RestaurantCount[restaurantId=pizza, orders=1]]
and others were not expected:
  [RestaurantCount[restaurantId=pizza, orders=3]]
[ERROR] Tests run: 46, Failures: 1, Errors: 0, Skipped: 0
```

One order with three events counted as three orders. Put `created[0]` back.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.163 s -- in com.amigoscode.orders.Task4TopRestaurantsAndAverageCheck
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Pick the data structure from the question: "the oldest first" is a min-heap; "the last N" is a
  ring; "the top k" is a size-k min-heap.
- Count each order once and record each delivery once. On an at-least-once stream that is the whole
  difficulty, and each needs its own test.

---

## Task 5: Many Consumer Threads (15 min)

**The idea:** 8 threads apply events at the same time. Two events for *different* orders never touch
the same `Order`, so they need not wait for each other. Two events for the *same* order must run one
after the other: the duplicate check, the sequence check and the state change are one step. You
already have this:

- one `Order` per order id, created once by `computeIfAbsent`;
- every `Order` method `synchronized` on that order;
- `RecentOrders` and `DeliveryTimes` `synchronized` on themselves.

So this task is the test that proves it, and then breaking it to see the test catch it.

### Step 1: the test

Create `OrderTrackerConcurrencyTest.java`:

```java
package com.amigoscode.orders;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.amigoscode.orders.OrderState.ACCEPTED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.PICKED_UP;
import static com.amigoscode.orders.OrderState.RECEIVED;
import static org.assertj.core.api.Assertions.assertThat;

/** Story 5: 8 consumer threads, many orders, every event delivered twice, in random order. */
class OrderTrackerConcurrencyTest {

    static final Instant NOW = Instant.parse("2026-09-19T18:00:00Z");
    static final int ORDERS = 2_000;
    static final int THREADS = 8;

    /**
     * Where the threads meet. One order at a time: an order's deliveries sit together in the
     * stream, so the 8 threads work on the same order at once, and a missing per-order lock shows.
     * All orders shuffled: the threads work on different orders at once and meet in the shared
     * aggregates (restaurant counts, delivery times), so a missing lock there shows.
     */
    enum Layout { ONE_ORDER_AT_A_TIME, ALL_ORDERS_SHUFFLED }

    @ParameterizedTest
    @EnumSource(Layout.class)
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void stateStaysConsistentAndEachEventTakesEffectExactlyOnce(Layout layout) throws Exception {
        Clock frozen = Clock.fixed(NOW, ZoneOffset.UTC);
        OrderTracker tracker = new OrderTracker(frozen, ORDERS);

        List<OrderEvent> events = new ArrayList<>();
        List<OrderEvent> stream = new ArrayList<>();
        Random random = new Random(42);
        for (int i = 0; i < ORDERS; i++) {
            List<OrderEvent> lifecycle = lifecycle(i);
            events.addAll(lifecycle);
            List<OrderEvent> deliveries = new ArrayList<>(lifecycle);
            deliveries.addAll(lifecycle);                        // at-least-once: every event twice
            Collections.shuffle(deliveries, random);             // and in any order
            stream.addAll(deliveries);
        }
        if (layout == Layout.ALL_ORDERS_SHUFFLED) Collections.shuffle(stream, random);

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ApplyResult>> futures = new ArrayList<>();
        for (OrderEvent event : stream) {
            futures.add(pool.submit(() -> {
                start.await();
                return tracker.apply(event);
            }));
        }
        start.countDown();
        Map<String, Integer> nonDuplicates = new HashMap<>();
        int duplicates = 0;
        for (int i = 0; i < stream.size(); i++) {
            ApplyResult result = futures.get(i).get();
            if (result instanceof ApplyResult.Duplicate) duplicates++;
            else nonDuplicates.merge(stream.get(i).eventId(), 1, Integer::sum);
        }
        pool.shutdown();

        // Each eventId was processed exactly once; its twin was reported as a duplicate.
        assertThat(duplicates).isEqualTo(events.size());
        assertThat(nonDuplicates).hasSize(events.size()).allSatisfy((id, n) -> assertThat(n).isEqualTo(1));

        // Accept-the-latest: whatever the interleaving, every order ends in its last state.
        for (int i = 0; i < ORDERS; i++) {
            assertThat(tracker.stateOf("o" + i)).contains(i % 2 == 0 ? DELIVERED : CANCELLED);
        }

        // Every order counted once for its restaurant, however many threads saw it first.
        assertThat(tracker.topRestaurants(10)).containsExactly(
                new RestaurantCount("r0", ORDERS / 4), new RestaurantCount("r1", ORDERS / 4),
                new RestaurantCount("r2", ORDERS / 4), new RestaurantCount("r3", ORDERS / 4));

        // Every delivered order recorded exactly once: the average is the average of the 1,000
        // deliveries. A delivery recorded twice, or lost, would move it.
        List<Duration> deliveryTimes = events.stream()
                .filter(e -> e.state() == DELIVERED)
                .map(e -> Duration.between(e.order().placedAt(), e.occurredAt()))
                .toList();
        Duration sum = deliveryTimes.stream().reduce(Duration.ZERO, Duration::plus);
        assertThat(deliveryTimes).hasSize(ORDERS / 2);
        assertThat(tracker.averageDeliveryTime()).contains(sum.dividedBy(deliveryTimes.size()));
        assertThat(tracker.lateOrdersPerZone()).isEmpty();
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void racingFirstEventsForOneOrderCreateItOnce() throws Exception {
        Clock frozen = Clock.fixed(NOW, ZoneOffset.UTC);
        OrderTracker tracker = new OrderTracker(frozen);
        OrderDetails details = new OrderDetails("r1", "z1", NOW, NOW.plus(Duration.ofMinutes(30)));

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<ApplyResult>> futures = new ArrayList<>();
        for (int i = 0; i < THREADS; i++) {
            OrderEvent received = new OrderEvent("same-event", "o1", 1, RECEIVED, NOW, details);
            futures.add(pool.submit(() -> { start.await(); return tracker.apply(received); }));
        }
        start.countDown();
        int applied = 0;
        for (Future<ApplyResult> f : futures) if (f.get() instanceof ApplyResult.Applied) applied++;
        pool.shutdown();

        assertThat(applied).isEqualTo(1);
        assertThat(tracker.topRestaurants(1)).containsExactly(new RestaurantCount("r1", 1));
    }

    /**
     * Even orders are delivered after 20 to 30 minutes, so a delivery counted twice moves the
     * average; odd orders are cancelled after acceptance.
     */
    private static List<OrderEvent> lifecycle(int i) {
        String orderId = "o" + i;
        Instant placedAt = NOW.minus(Duration.ofMinutes(30));
        OrderDetails details = new OrderDetails("r" + (i % 4), "z" + (i % 3), placedAt, placedAt.plus(Duration.ofMinutes(45)));
        List<OrderState> states = i % 2 == 0
                ? List.of(RECEIVED, ACCEPTED, PICKED_UP, DELIVERED)
                : List.of(RECEIVED, ACCEPTED, CANCELLED);
        List<OrderEvent> events = new ArrayList<>();
        for (int s = 0; s < states.size(); s++) {
            boolean last = s == states.size() - 1;
            Instant at = placedAt.plus(last ? Duration.ofMinutes(20).plusSeconds(i % 600) : Duration.ofMinutes(s * 5L));
            events.add(new OrderEvent(orderId + "-e" + s, orderId, s + 1, states.get(s), at, details));
        }
        return events;
    }
}
```

- **The start latch.** Every task waits on `start.await()`. `countDown()` releases them together, so
  the threads really run at the same moment instead of one after the other as they are created.
- **Where the threads meet.** The big test runs twice, once per `Layout`. In
  `ONE_ORDER_AT_A_TIME`, each order's deliveries (every event twice, shuffled) sit together in the
  stream. The pool takes tasks from the front, so the 8 threads work on the *same order* at the same
  moment: that is where a missing per-order lock shows. In `ALL_ORDERS_SHUFFLED`, the 2,000 orders
  are mixed together, so two threads almost never meet on one order, but they do meet in the shared
  restaurant counts and delivery times: that is where a missing lock in `RecentOrders` or
  `DeliveryTimes` shows. A concurrency test only finds a race where the threads actually collide.
- **What it checks.** Exactly one of each pair takes effect and the other is `Duplicate`. Every
  order ends in its last state. Each restaurant has exactly 500 orders. The average delivery time is
  the average of the 1,000 deliveries. The deliveries take between 20 and 30 minutes, not all the
  same, so a delivery recorded twice or lost would move the average.
- **The race test.** 8 threads apply the *same* first event of a new order. Exactly one is `Applied`,
  and the restaurant counts the order once.
- `@Timeout` turns a deadlock into a failure instead of a build that hangs.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.541 s -- in com.amigoscode.orders.OrderTrackerConcurrencyTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.029 s -- in com.amigoscode.orders.OrderTrackerTest$Story4TopRestaurantsAndAverage
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.011 s -- in com.amigoscode.orders.OrderTrackerTest$Story3LateOrders
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.034 s -- in com.amigoscode.orders.OrderTrackerTest$Story2DuplicatesAndOrdering
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.080 s -- in com.amigoscode.orders.OrderTrackerTest$Story1StateMachine
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.158 s -- in com.amigoscode.orders.OrderTrackerTest
[INFO] Tests run: 49, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

49 tests, the same as `git checkout solutions/order-tracking`. The concurrency class has 3: the big
test once per layout, and the race test. It passes first time because the locks are already there.
Run it a few times: a concurrency test that passes once proves little.

### Break it on purpose

**Remove the per-order lock.** In `Order.java`, delete `synchronized` from `apply` (leave the other
methods alone) and run the tests. Three runs in a row on the same machine:

```
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6917
[ERROR] Tests run: 49, Failures: 1, Errors: 0, Skipped: 0
```

```
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6913
[ERROR] Tests run: 49, Failures: 1, Errors: 0, Skipped: 0
```

```
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6908
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6999
[ERROR] Tests run: 49, Failures: 2, Errors: 0, Skipped: 0
```

There are 7,000 events (1,000 delivered orders with 4 events, 1,000 cancelled with 3), so there
should be 7,000 duplicates. About 90 are missing: two threads called `seenEventIds.add` for the same
id at the same moment, and both were told "new". `HashSet` is not thread-safe, and without the lock
nothing stops two threads being inside it at once. Your numbers will differ from run to run; that is
what a race looks like.

Scroll up to the lines that end in `<<< FAILURE!`. The test that fails every time is
`stateStaysConsistentAndEachEventTakesEffectExactlyOnce(Layout)[1]`, the `ONE_ORDER_AT_A_TIME`
layout. `[2]`, all orders shuffled, failed only once in three runs, by a single event: there, two
threads rarely work on the same order. If the test only had the shuffled layout, this bug would
pass most of the time. Put `synchronized` back.

**Create the order twice.** In `OrderTracker.apply`, replace `computeIfAbsent` with the "check, then
act" version many people write first:

```java
        Order order = orders.get(event.orderId());
        if (order == null) {
            order = new Order(event.order());
            orders.put(event.orderId(), order);
            created[0] = true;
        }
```

Three runs:

```
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6864
[ERROR] Tests run: 49, Failures: 1, Errors: 0, Skipped: 0
```

```
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6857
[ERROR] Tests run: 49, Failures: 1, Errors: 0, Skipped: 0
```

```
[ERROR]   OrderTrackerConcurrencyTest.racingFirstEventsForOneOrderCreateItOnce:130
expected: 1
 but was: 2
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6908
[ERROR]   OrderTrackerConcurrencyTest.stateStaysConsistentAndEachEventTakesEffectExactlyOnce:86
expected: 7000
 but was: 6999
[ERROR] Tests run: 49, Failures: 3, Errors: 0, Skipped: 0
```

Two threads both see `null`, both create an `Order`, and the second `put` replaces the first. The
events applied to the first `Order` are lost with it, so their redeliveries look new. In the third
run the race test caught it directly: two threads were both `Applied` for the same first event.
`computeIfAbsent` on a `ConcurrentHashMap` does the check and the create as one atomic step. Put it
back.

### Check it

```bash
./mvnw test -Dcheck=5
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.300 s -- in com.amigoscode.orders.Task5ManyConsumerThreadsCheck
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Lock per order, not per tracker. `synchronized` on `apply` would be correct, but every thread would
  wait for every other one, even for unrelated orders.
- A check and the action that depends on it must be one atomic step. "Check, then act" with a gap in
  between is the classic race.
- A concurrency test only proves something if the threads really meet. Release them together with a
  latch, and put them on the same data.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), with the model answer. Say
them out loud until they come without notes.

**How would this run on Kafka?**
Use the `orderId` as the message key. Kafka sends every message with the same key to the same
partition, and keeps a partition in order, so one order's events stay in order. A consumer group
spreads the partitions over the instances; each partition has exactly one consumer in the group. One
instance can still use several threads, as long as one order always goes to the same thread, for
example `hash(orderId) % threads`. Ordering is per partition only, and a retry or a producer restart
can still produce duplicates and gaps, so Task 2's checks stay.

**Exactly-once or at-least-once plus an idempotent consumer?**
At-least-once plus an idempotent consumer, which is what this code is. Kafka's exactly-once
(idempotent producer plus transactions) covers *read from Kafka, process, write to Kafka*: the output
messages and the consumer offsets commit together. It does not cover a side effect outside Kafka,
like a database write, a push notification or an e-mail. For those you need idempotency anyway: an
`eventId` you have already processed is skipped.

**What happens when a consumer restarts?**
Here the state lives in memory, so it is gone. In production the state lives somewhere that
survives: a database, or a Kafka Streams state store backed by a changelog topic. The consumer
restarts from the last *committed* offset, so it replays events it already processed. Because the
consumer is idempotent (duplicates and stale events change nothing), replay is safe. Commit the offset
*after* the state is saved, never before, or a crash in between loses events.

**How do you publish the state change to other services without losing it or sending it twice?**
The outbox pattern. In the same database transaction that saves the new state, insert a row into an
`outbox` table. A separate relay (a poller, or change data capture such as Debezium) reads the outbox
and publishes to Kafka, then marks the row as sent. Either both the state and the outbox row are saved
or neither is, so nothing is lost. The relay may publish a row twice if it crashes after publishing,
so the receivers deduplicate by event id: at-least-once again.

**Design: a live "where is my order" screen at the Sunday-dinner peak.**
- Keep the tracker as the writer. It publishes "order changed" events (through the outbox).
- Build a *read model*: the current state of each open order, in a fast store (Redis, or a table
  with the order id as key). The screen reads that, never the event stream.
- Push changes to the phone with WebSocket or Server-Sent Events, so millions of screens do not poll.
  A gateway layer holds the connections; a pub/sub channel per order (or per user) fans the change
  out to whichever gateway holds that phone's connection.
- Hot zones: partition by `orderId`, not by zone, so one busy zone does not overload one partition.
- When the tracker falls behind, the screen shows a slightly old state. Show "updated 30 s ago", watch
  the consumer lag, and scale consumers up to the number of partitions. The order itself is never
  wrong, only late, because events are applied in sequence order.

---

## Going Further

- [Thread safety](../concepts/junior-mid/06-thread-safety/): shared state in a Spring bean, and the
  same "check, then act" race as Task 5
- [Idempotency](../concepts/junior-mid/08-idempotency/): the same "seen this id before?" idea for a
  payment endpoint, with the key in a database table
- [Rate limiter](../rate-limiter/): the injected `Clock` and `MutableClock` again, with sliding windows
