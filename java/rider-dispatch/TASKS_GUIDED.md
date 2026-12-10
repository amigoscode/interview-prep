# Guided Tasks — Rider Dispatch

The same four tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/rider-dispatch` branch, in the order you
build it. Type it rather than paste it if you can: the point is to understand each line well enough
to explain it in an interview. Budget **about 1 hour 45 minutes** for all four tasks.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/rider-dispatch
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 0.098 s -- in com.amigoscode.dispatch.NearestRidersTest
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the project is wired up. The other is the disabled starter test for Task 1. You
will replace both.

**Where things go.** Production code goes in `src/main/java/com/amigoscode/dispatch/`. Tests go in
`src/test/java/com/amigoscode/dispatch/`. When a step says "add to the class", paste the code inside
the class, before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total. A class with `@Nested` classes inside prints one line per nested
class, then a `Tests run: 0` line for the outer class.

---

## Task 1: Nearest K Riders (30 min)

**The idea:** for every available rider, work out the distance to the restaurant. Keep only the K
best seen so far in a small heap. At the end, sort those K and return them.

### Step 1: a location that cannot be off the globe

Replace the whole of `Location.java` with:

```java
package com.amigoscode.dispatch;

/**
 * A point on the Earth in decimal degrees.
 *
 * <p>Distances use the haversine formula on a spherical Earth (radius 6,371 km). It is exact enough
 * for dispatch (error well under 0.5%), handles the antimeridian and the poles, and costs a few
 * trig calls. The equirectangular approximation is cheaper and fine inside one city, but it drifts
 * with distance and breaks across the 180th meridian unless you normalise the longitude delta.
 */
public record Location(double lat, double lon) {

    static final double EARTH_RADIUS_KM = 6_371.0;

    public Location {
        if (!(lat >= -90 && lat <= 90)) {
            throw new IllegalArgumentException("latitude must be in [-90, 90]: " + lat);
        }
        if (!(lon >= -180 && lon <= 180)) {
            throw new IllegalArgumentException("longitude must be in [-180, 180]: " + lon);
        }
    }

    /** Great-circle distance to {@code other} in kilometres (haversine). */
    public double distanceKmTo(Location other) {
        double phi1 = Math.toRadians(lat);
        double phi2 = Math.toRadians(other.lat);
        double dPhi = phi2 - phi1;
        double dLambda = Math.toRadians(other.lon - lon);
        double a = Math.pow(Math.sin(dPhi / 2), 2)
                + Math.cos(phi1) * Math.cos(phi2) * Math.pow(Math.sin(dLambda / 2), 2);
        return 2 * EARTH_RADIUS_KM * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }
}
```

- The **compact constructor** (`public Location { ... }`) runs on every `new Location(...)`. A
  latitude of 95 is a bug somewhere upstream. Fail at the door, not three calls later.
- `!(lat >= -90 && lat <= 90)` looks odd, but it is on purpose. `NaN` fails every comparison, so
  `lat < -90 || lat > 90` would let `NaN` in. Written this way, `NaN` is rejected too.
- **Haversine** works on a sphere. It is right for short and long distances, and across the
  180th meridian. The comment says why, and what the cheaper choice would cost. The interviewer
  wants to hear that you know there is a choice.
- `Math.min(1.0, ...)` protects `asin` from a value like `1.0000000000000002` caused by rounding,
  which would give `NaN`.

### Step 2: a rider must have an id and a location

Replace the whole of `Rider.java` with:

```java
package com.amigoscode.dispatch;

import java.util.Objects;

/** A rider and their last known location. */
public record Rider(String id, Location location) {

    public Rider {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("rider id must not be blank");
        }
        Objects.requireNonNull(location, "location");
    }
}
```

The tie-break in Step 4 sorts by rider id. A `null` id would crash it later, far from the cause.

### Step 3: test the distance first

Replace the whole of `NearestRidersTest.java` with:

```java
package com.amigoscode.dispatch;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** Story 1. */
class NearestRidersTest {

    static final Location RESTAURANT = new Location(52.5200, 13.4050); // Berlin Mitte
    static final Predicate<Rider> EVERYONE = rider -> true;

    static Rider rider(String id, double lat, double lon) {
        return new Rider(id, new Location(lat, lon));
    }

    static List<String> ids(List<Rider> riders) {
        return riders.stream().map(Rider::id).toList();
    }

    @Nested
    class Distance {

        @Test
        void samePointIsZeroKilometres() {
            assertThat(RESTAURANT.distanceKmTo(RESTAURANT)).isEqualTo(0.0);
        }

        @Test
        void berlinToMunichIsAbout504Kilometres() {
            Location munich = new Location(48.1351, 11.5820);
            assertThat(RESTAURANT.distanceKmTo(munich)).isCloseTo(504, within(2.0));
            assertThat(munich.distanceKmTo(RESTAURANT)).isCloseTo(RESTAURANT.distanceKmTo(munich), within(1e-9));
        }

        @Test
        void oneDegreeOfLatitudeIsAbout111Kilometres() {
            assertThat(new Location(0, 0).distanceKmTo(new Location(1, 0))).isCloseTo(111.19, within(0.01));
        }

        @Test
        void pointsEitherSideOfTheAntimeridianAreClose() {
            Location west = new Location(0, 179.9);
            Location east = new Location(0, -179.9);
            assertThat(west.distanceKmTo(east)).isCloseTo(22.24, within(0.01)); // not ~40,000 km
        }

        @Test
        void rejectsCoordinatesOffTheGlobe() {
            assertThatThrownBy(() -> new Location(90.1, 0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Location(-90.1, 0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Location(0, 180.1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Location(0, -180.1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Location(Double.NaN, 0)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void acceptsThePolesAndTheAntimeridian() {
            assertThat(new Location(90, 180).distanceKmTo(new Location(-90, -180))).isCloseTo(20_015.09, within(0.01));
        }
    }
}
```

The imports and the two helpers (`rider(...)` and `ids(...)`) are for Step 5 too.

The numbers are real-world checks you can say out loud: one degree of latitude is about 111 km,
Berlin to Munich is about 504 km, and half of the Earth's circumference is about 20,015 km.

```bash
./mvnw test
```

```
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.140 s -- in com.amigoscode.dispatch.NearestRidersTest$Distance
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.147 s -- in com.amigoscode.dispatch.NearestRidersTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0
```

### Step 4: the K closest, with a bounded heap

Replace the whole of `NearestRiders.java` with:

```java
package com.amigoscode.dispatch;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.function.Predicate;

/** Story 1: the K closest available riders to a restaurant, closest first. */
public final class NearestRiders {

    private NearestRiders() {
    }

    private record Candidate(Rider rider, double distanceKm) {
    }

    /** Closest first; equal distances ordered by rider id so the answer is deterministic. */
    private static final Comparator<Candidate> CLOSEST_FIRST = Comparator
            .comparingDouble(Candidate::distanceKm)
            .thenComparing(c -> c.rider().id());

    /**
     * Returns up to {@code k} riders accepted by {@code isAvailable}, closest to {@code restaurant}
     * first. Keeps a max-heap of the best {@code k} seen so far: O(n log k) time, O(k) space.
     */
    public static List<Rider> find(Collection<Rider> riders, Location restaurant, int k,
                                   Predicate<Rider> isAvailable) {
        Objects.requireNonNull(riders, "riders");
        Objects.requireNonNull(restaurant, "restaurant");
        Objects.requireNonNull(isAvailable, "isAvailable");
        if (k < 0) {
            throw new IllegalArgumentException("k must not be negative: " + k);
        }
        if (k == 0) {
            return List.of();
        }

        // Head of the heap is the WORST of the current best k, so it is the one to evict.
        PriorityQueue<Candidate> worstFirst = new PriorityQueue<>(CLOSEST_FIRST.reversed());
        for (Rider rider : riders) {
            if (!isAvailable.test(rider)) {
                continue;
            }
            Candidate candidate = new Candidate(rider, restaurant.distanceKmTo(rider.location()));
            if (worstFirst.size() < k) {
                worstFirst.offer(candidate);
            } else if (CLOSEST_FIRST.compare(candidate, worstFirst.peek()) < 0) {
                worstFirst.poll();
                worstFirst.offer(candidate);
            }
        }

        List<Candidate> best = new ArrayList<>(worstFirst);
        best.sort(CLOSEST_FIRST);
        return best.stream().map(Candidate::rider).toList();
    }
}
```

How the heap works:

- `worstFirst` is a **max-heap**: its head (`peek()`) is the *worst* of the riders kept so far.
- While it holds fewer than K riders, every rider goes in.
- After that, a new rider goes in only if it is better than the head. The head comes out first.
  The heap never holds more than K riders.
- Each `offer`/`poll` costs O(log K). For n riders that is **O(n log K)** time and O(K) memory.
  Sorting all n riders would be O(n log n). With 5,000 riders and K = 3, that is a big difference.
- `CLOSEST_FIRST` compares the distance, then the id. Because the heap uses the same comparator,
  the tie-break works when the heap decides who to throw out, not only in the final sort.
- The heap comes out in heap order, not sorted. So the K survivors are sorted once at the end:
  O(K log K).

### Step 5: the tests for `find`

Add to the class `NearestRidersTest`:

```java
    @Nested
    class FindNearest {

        @Test
        void returnsTheKClosestClosestFirst() {
            List<Rider> riders = List.of(
                    rider("far", 52.60, 13.40),
                    rider("near", 52.521, 13.405),
                    rider("mid", 52.53, 13.41),
                    rider("farthest", 53.00, 13.40));

            assertThat(ids(NearestRiders.find(riders, RESTAURANT, 3, EVERYONE)))
                    .containsExactly("near", "mid", "far");
        }

        @Test
        void skipsUnavailableRiders() {
            List<Rider> riders = List.of(
                    rider("near", 52.521, 13.405),
                    rider("mid", 52.53, 13.41),
                    rider("far", 52.60, 13.40));
            Set<String> busy = Set.of("near");

            assertThat(ids(NearestRiders.find(riders, RESTAURANT, 2, r -> !busy.contains(r.id()))))
                    .containsExactly("mid", "far");
        }

        @Test
        void equalDistancesAreOrderedByRiderId() {
            List<Rider> riders = List.of(
                    rider("c", 52.53, 13.405),
                    rider("b", 52.53, 13.405),
                    rider("a", 52.53, 13.405),
                    rider("d", 52.53, 13.405));

            assertThat(ids(NearestRiders.find(riders, RESTAURANT, 3, EVERYONE))).containsExactly("a", "b", "c");
        }

        /** The tie-break must live in the heap too, not only in the final sort. */
        @Test
        void equalDistancesKeepTheSmallestIdsWhateverTheInputOrder() {
            List<Rider> riders = List.of(
                    rider("c", 52.53, 13.405),
                    rider("d", 52.53, 13.405),
                    rider("b", 52.53, 13.405),
                    rider("a", 52.53, 13.405));

            assertThat(ids(NearestRiders.find(riders, RESTAURANT, 3, EVERYONE))).containsExactly("a", "b", "c");
        }

        @Test
        void fewerAvailableThanKReturnsAllOfThem() {
            List<Rider> riders = List.of(rider("b", 52.53, 13.41), rider("a", 52.521, 13.405));
            assertThat(ids(NearestRiders.find(riders, RESTAURANT, 10, EVERYONE))).containsExactly("a", "b");
        }

        /** Size the heap by what goes into it, not by K: new PriorityQueue<>(k, ...) dies here. */
        @Test
        void aHugeKReturnsEveryAvailableRider() {
            List<Rider> riders = List.of(rider("b", 52.53, 13.41), rider("a", 52.521, 13.405));
            assertThat(ids(NearestRiders.find(riders, RESTAURANT, Integer.MAX_VALUE, EVERYONE))).containsExactly("a", "b");
        }

        @Test
        void noRidersOrKZeroGivesAnEmptyList() {
            assertThat(NearestRiders.find(List.of(), RESTAURANT, 5, EVERYONE)).isEmpty();
            assertThat(NearestRiders.find(List.of(rider("a", 52.5, 13.4)), RESTAURANT, 0, EVERYONE)).isEmpty();
            assertThat(NearestRiders.find(List.of(rider("a", 52.5, 13.4)), RESTAURANT, 1, r -> false)).isEmpty();
        }

        @Test
        void rejectsBadInput() {
            List<Rider> riders = List.of(rider("a", 52.5, 13.4));
            assertThatThrownBy(() -> NearestRiders.find(riders, RESTAURANT, -1, EVERYONE))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> NearestRiders.find(riders, null, 1, EVERYONE))
                    .isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new Rider(" ", RESTAURANT)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Rider("a", null)).isInstanceOf(NullPointerException.class);
        }

        @Test
        void agreesWithSortingEveryoneOnARandomCity() {
            Random random = new Random(42);
            List<Rider> riders = new ArrayList<>();
            for (int i = 0; i < 5_000; i++) {
                riders.add(rider("r" + i, 52.4 + random.nextDouble() * 0.25, 13.2 + random.nextDouble() * 0.4));
            }
            Predicate<Rider> evenIdsOnly = r -> Integer.parseInt(r.id().substring(1)) % 2 == 0;

            List<Rider> expected = riders.stream()
                    .filter(evenIdsOnly)
                    .sorted(Comparator.<Rider>comparingDouble(r -> RESTAURANT.distanceKmTo(r.location()))
                            .thenComparing(Rider::id))
                    .limit(25)
                    .toList();

            assertThat(NearestRiders.find(riders, RESTAURANT, 25, evenIdsOnly)).containsExactlyElementsOf(expected);
        }
    }
```

The last test is the strongest one. It builds a random city of 5,000 riders and compares your
heap with the slow, obvious answer: sort everyone and take the first 25. If they agree on 5,000
riders, your heap is right.

```bash
./mvnw test
```

```
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.221 s -- in com.amigoscode.dispatch.NearestRidersTest$FindNearest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.023 s -- in com.amigoscode.dispatch.NearestRidersTest$Distance
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.264 s -- in com.amigoscode.dispatch.NearestRidersTest
[INFO] Tests run: 15, Failures: 0, Errors: 0, Skipped: 0
```

### Break it on purpose (5 min)

**1. Size the heap by K.** It looks harmless. In `find`, change the line that creates the heap to:

```java
        PriorityQueue<Candidate> worstFirst = new PriorityQueue<>(k, CLOSEST_FIRST.reversed());
```

```bash
./mvnw test
```

```
[INFO] Running com.amigoscode.dispatch.NearestRidersTest
[INFO] Running com.amigoscode.dispatch.NearestRidersTest$FindNearest
[ERROR] Requested array size exceeds VM limit
[INFO] Results:
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
[ERROR] There was an error in the forked process
[ERROR] Requested array size exceeds VM limit
```

The whole test run dies. `new PriorityQueue<>(k, ...)` creates an array of K slots up front, and
`aHugeKReturnsEveryAvailableRider` asks for `Integer.MAX_VALUE`. The Dispatcher in Task 3 calls
`find` with "all riders", so a large K is normal. Let the heap grow with what you put in it.
**Undo the change.**

**2. Put the tie-break only in the final sort.** Change the same line to a heap that compares
distances only:

```java
        PriorityQueue<Candidate> worstFirst = new PriorityQueue<>(Comparator.comparingDouble(Candidate::distanceKm).reversed());
```

```
[ERROR] Tests run: 9, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.322 s <<< FAILURE! -- in com.amigoscode.dispatch.NearestRidersTest$FindNearest
[ERROR] com.amigoscode.dispatch.NearestRidersTest$FindNearest.equalDistancesKeepTheSmallestIdsWhateverTheInputOrder -- Time elapsed: 0.051 s <<< FAILURE!
org.opentest4j.AssertionFailedError: 

Expecting actual:
  ["a", "b", "d"]
to contain exactly (and in same order):
  ["a", "b", "c"]
but some elements were not found:
  ["c"]
and others were not expected:
  ["d"]

[ERROR] Tests run: 15, Failures: 1, Errors: 0, Skipped: 0
```

Four riders at the same spot arrive in the order `c`, `d`, `b`, `a`. K is 3. The heap keeps `c`,
`d` and `b`. For a heap that only sees distances, all three are equal, so its head is simply the
first one in: `c`. When `a` arrives, it is better than the head, so `c` is thrown out instead of `d`.
The final sort cannot bring `c` back: it is already gone. **Undo the change.**

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 15, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.113 s -- in com.amigoscode.dispatch.Task1NearestRidersCheck
[INFO] Tests run: 15, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- "Top K" means a **bounded heap of size K, ordered worst-first**. Say O(n log K) and why.
- Put the whole ordering, tie-break included, in **one comparator**, and use it everywhere.
- Check an optimised answer against a slow, obvious one on a lot of random data.

---

## Task 2: Rider Shifts (25 min)

**The idea:** store each rider's shifts already merged and sorted. Then "is this rider on shift at
12:00?" is a short scan, with no merging at question time.

### Step 1: a shift

Replace the whole of `Shift.java` with:

```java
package com.amigoscode.dispatch;

import java.time.LocalTime;
import java.util.Objects;

/**
 * A shift within one day, half-open: {@code [start, end)}. A rider is on shift at {@code start} and
 * off shift at {@code end}. Overnight shifts are two shifts: 22:00-{@link LocalTime#MAX} and 00:00-02:00.
 */
public record Shift(LocalTime start, LocalTime end) {

    public Shift {
        Objects.requireNonNull(start, "start");
        Objects.requireNonNull(end, "end");
        if (!start.isBefore(end)) {
            throw new IllegalArgumentException("shift must start before it ends: " + start + "-" + end);
        }
    }

    public boolean contains(LocalTime time) {
        return !time.isBefore(start) && time.isBefore(end);
    }
}
```

- **Half-open** `[start, end)`: on shift at `start`, off shift at `end`. Then 10:00-12:00 and
  12:00-14:00 do not both claim 12:00, and a shift's length is simply `end - start`.
- `start` must be before `end`. A shift of zero length, or one that ends before it starts, is a bug.
- `LocalTime` has no "24:00". A shift that runs to the end of the day ends at `LocalTime.MAX`
  (23:59:59.999999999). An overnight shift is two shifts.

### Step 2: the schedule and the merge

Replace the whole of `ShiftSchedule.java` with:

```java
package com.amigoscode.dispatch;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/** Story 2: each rider's shifts for the day, merged, and "is this rider on shift at this time?". */
public final class ShiftSchedule {

    /** Always stored merged and sorted, so lookups never re-merge. Values are immutable lists. */
    private final Map<String, List<Shift>> shiftsByRider = new ConcurrentHashMap<>();

    public void addShift(String riderId, LocalTime start, LocalTime end) {
        requireId(riderId);
        Shift shift = new Shift(start, end);
        shiftsByRider.merge(riderId, List.of(shift), (existing, added) -> {
            List<Shift> all = new ArrayList<>(existing);
            all.addAll(added);
            return merge(all);
        });
    }

    /** The rider's shifts, merged and sorted by start. Empty for an unknown rider. */
    public List<Shift> shiftsOf(String riderId) {
        requireId(riderId);
        return shiftsByRider.getOrDefault(riderId, List.of());
    }

    public boolean isOnShift(String riderId, LocalTime time) {
        Objects.requireNonNull(time, "time");
        for (Shift shift : shiftsOf(riderId)) {
            if (shift.contains(time)) {
                return true;
            }
            if (time.isBefore(shift.start())) {
                return false; // sorted and disjoint: nothing later can contain it
            }
        }
        return false;
    }

    /**
     * Classic merge intervals: sort by start, then fold each shift into the last one when it
     * overlaps or touches (10:00-12:00 + 12:00-14:00 = 10:00-14:00). O(n log n).
     */
    public static List<Shift> merge(List<Shift> shifts) {
        Objects.requireNonNull(shifts, "shifts");
        List<Shift> sorted = new ArrayList<>(shifts);
        sorted.sort(Comparator.comparing(Shift::start));

        List<Shift> merged = new ArrayList<>();
        for (Shift shift : sorted) {
            int last = merged.size() - 1;
            if (last >= 0 && !shift.start().isAfter(merged.get(last).end())) {
                Shift previous = merged.get(last);
                LocalTime end = shift.end().isAfter(previous.end()) ? shift.end() : previous.end();
                merged.set(last, new Shift(previous.start(), end));
            } else {
                merged.add(shift);
            }
        }
        return List.copyOf(merged);
    }

    private static void requireId(String riderId) {
        if (riderId == null || riderId.isBlank()) {
            throw new IllegalArgumentException("rider id must not be blank");
        }
    }
}
```

`merge` is the classic **merge intervals** problem:

1. Sort by start. O(n log n).
2. Walk the sorted list. If the next shift starts **at or before** the end of the last merged one
   (`!start.isAfter(lastEnd)`), they overlap or touch: extend the last one.
3. Otherwise there is a gap: start a new merged shift.

Two details:

- The new end is the **later** of the two ends. A shift inside another one (11:00-12:00 inside
  09:00-17:00) must not cut the big one short.
- `addShift` uses `ConcurrentHashMap.merge`. It reads the old list, merges the new shift in and
  stores the result in one atomic step, so two threads adding shifts at once cannot lose one.

`isOnShift` can stop early: the shifts are sorted and do not overlap, so once `time` is before a
shift's start, no later shift can contain it.

### Step 3: the tests

Create `ShiftScheduleTest.java`:

```java
package com.amigoscode.dispatch;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Story 2. */
class ShiftScheduleTest {

    static LocalTime t(String hhmm) {
        return LocalTime.parse(hhmm);
    }

    static Shift shift(String start, String end) {
        return new Shift(t(start), t(end));
    }

    @Nested
    class Merge {

        @Test
        void overlappingShiftsBecomeOne() {
            assertThat(ShiftSchedule.merge(List.of(shift("10:00", "13:00"), shift("12:00", "15:00"))))
                    .containsExactly(shift("10:00", "15:00"));
        }

        @Test
        void touchingShiftsBecomeOne() {
            assertThat(ShiftSchedule.merge(List.of(shift("10:00", "12:00"), shift("12:00", "14:00"))))
                    .containsExactly(shift("10:00", "14:00"));
        }

        @Test
        void aShiftInsideAnotherDisappears() {
            assertThat(ShiftSchedule.merge(List.of(shift("09:00", "17:00"), shift("11:00", "12:00"))))
                    .containsExactly(shift("09:00", "17:00"));
        }

        @Test
        void unsortedInputWithGapsIsSortedAndGapsKept() {
            assertThat(ShiftSchedule.merge(List.of(
                    shift("18:00", "22:00"),
                    shift("08:00", "10:00"),
                    shift("11:00", "14:00"),
                    shift("09:30", "11:00"),
                    shift("21:00", "23:00"))))
                    .containsExactly(shift("08:00", "14:00"), shift("18:00", "23:00"));
        }

        @Test
        void emptyAndSingleInputs() {
            assertThat(ShiftSchedule.merge(List.of())).isEmpty();
            assertThat(ShiftSchedule.merge(List.of(shift("10:00", "11:00")))).containsExactly(shift("10:00", "11:00"));
        }

        @Test
        void rejectsEmptyOrBackwardsShifts() {
            assertThatThrownBy(() -> shift("12:00", "12:00")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> shift("14:00", "12:00")).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Shift(null, t("12:00"))).isInstanceOf(NullPointerException.class);
        }
    }

    @Nested
    class OnShift {

        @Test
        void addedShiftsAreStoredMerged() {
            ShiftSchedule schedule = new ShiftSchedule();
            schedule.addShift("r1", t("12:00"), t("14:00"));
            schedule.addShift("r1", t("10:00"), t("12:00"));
            schedule.addShift("r1", t("18:00"), t("21:00"));

            assertThat(schedule.shiftsOf("r1")).containsExactly(shift("10:00", "14:00"), shift("18:00", "21:00"));
        }

        @Test
        void startIsInclusiveAndEndIsExclusive() {
            ShiftSchedule schedule = new ShiftSchedule();
            schedule.addShift("r1", t("10:00"), t("14:00"));

            assertThat(schedule.isOnShift("r1", t("09:59"))).isFalse();
            assertThat(schedule.isOnShift("r1", t("10:00"))).isTrue();
            assertThat(schedule.isOnShift("r1", t("13:59:59"))).isTrue();
            assertThat(schedule.isOnShift("r1", t("14:00"))).isFalse();
        }

        @Test
        void theJoinOfTwoTouchingShiftsIsCovered() {
            ShiftSchedule schedule = new ShiftSchedule();
            schedule.addShift("r1", t("10:00"), t("12:00"));
            schedule.addShift("r1", t("12:00"), t("14:00"));
            assertThat(schedule.isOnShift("r1", t("12:00"))).isTrue();
        }

        @Test
        void aGapBetweenShiftsIsOffShift() {
            ShiftSchedule schedule = new ShiftSchedule();
            schedule.addShift("r1", t("08:00"), t("11:00"));
            schedule.addShift("r1", t("17:00"), t("22:00"));

            assertThat(schedule.isOnShift("r1", t("14:00"))).isFalse();
            assertThat(schedule.isOnShift("r1", t("17:30"))).isTrue();
            assertThat(schedule.isOnShift("r1", t("23:00"))).isFalse();
        }

        @Test
        void unknownRiderIsNeverOnShift() {
            ShiftSchedule schedule = new ShiftSchedule();
            assertThat(schedule.shiftsOf("ghost")).isEmpty();
            assertThat(schedule.isOnShift("ghost", t("12:00"))).isFalse();
        }

        @Test
        void ridersDoNotShareShifts() {
            ShiftSchedule schedule = new ShiftSchedule();
            schedule.addShift("r1", t("10:00"), t("14:00"));
            assertThat(schedule.isOnShift("r2", t("12:00"))).isFalse();
        }

        @Test
        void anOvernightShiftIsTwoShifts() {
            ShiftSchedule schedule = new ShiftSchedule();
            schedule.addShift("r1", t("22:00"), LocalTime.MAX);
            schedule.addShift("r1", LocalTime.MIDNIGHT, t("02:00"));

            assertThat(schedule.isOnShift("r1", t("23:59:59"))).isTrue();
            assertThat(schedule.isOnShift("r1", LocalTime.MIDNIGHT)).isTrue();
            assertThat(schedule.isOnShift("r1", t("02:00"))).isFalse();
        }

        @Test
        void rejectsBlankRiderId() {
            ShiftSchedule schedule = new ShiftSchedule();
            assertThatThrownBy(() -> schedule.addShift(" ", t("10:00"), t("11:00")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
```

```bash
./mvnw test
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.339 s -- in com.amigoscode.dispatch.ShiftScheduleTest$OnShift
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.017 s -- in com.amigoscode.dispatch.ShiftScheduleTest$Merge
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.362 s -- in com.amigoscode.dispatch.ShiftScheduleTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.074 s -- in com.amigoscode.dispatch.NearestRidersTest$FindNearest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.037 s -- in com.amigoscode.dispatch.NearestRidersTest$Distance
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.127 s -- in com.amigoscode.dispatch.NearestRidersTest
[INFO] Tests run: 29, Failures: 0, Errors: 0, Skipped: 0
```

### Break it on purpose (3 min)

Make touching shifts *not* merge. In `merge`, change the `if` to a strict overlap:

```java
            if (last >= 0 && shift.start().isBefore(merged.get(last).end())) {
```

```
[ERROR] Failures: 
[ERROR]   ShiftScheduleTest$Merge.touchingShiftsBecomeOne:35 
Expecting actual:
  [Shift[start=10:00, end=12:00], Shift[start=12:00, end=14:00]]
to contain exactly (and in same order):
  [Shift[start=10:00, end=14:00]]
but some elements were not found:
  [Shift[start=10:00, end=14:00]]
and others were not expected:
  [Shift[start=10:00, end=12:00], Shift[start=12:00, end=14:00]]

[ERROR]   ShiftScheduleTest$Merge.unsortedInputWithGapsIsSortedAndGapsKept:52 
Expecting actual:
  [Shift[start=08:00, end=11:00],
    Shift[start=11:00, end=14:00],
    Shift[start=18:00, end=23:00]]
to contain exactly (and in same order):
  [Shift[start=08:00, end=14:00], Shift[start=18:00, end=23:00]]
but some elements were not found:
  [Shift[start=08:00, end=14:00]]
and others were not expected:
  [Shift[start=08:00, end=11:00], Shift[start=11:00, end=14:00]]

[ERROR]   ShiftScheduleTest$OnShift.addedShiftsAreStoredMerged:79 
Expecting actual:
  [Shift[start=10:00, end=12:00],
    Shift[start=12:00, end=14:00],
    Shift[start=18:00, end=21:00]]
to contain exactly (and in same order):
  [Shift[start=10:00, end=14:00], Shift[start=18:00, end=21:00]]
but some elements were not found:
  [Shift[start=10:00, end=14:00]]
and others were not expected:
  [Shift[start=10:00, end=12:00], Shift[start=12:00, end=14:00]]

[ERROR] Tests run: 29, Failures: 3, Errors: 0, Skipped: 0
```

10:00-12:00 and 12:00-14:00 now stay two shifts. `isOnShift` still gives the right answers here,
because the end is exclusive. But the stored data is no longer "merged", and the criteria say
touching shifts become one. **Undo the change.**

### Step 4: the Dispatcher, part 1

The Dispatcher keeps the riders, the schedule and a clock. It never calls `LocalTime.now()` with no
argument: it reads the time from the `Clock` it was given, so a test can choose the time.

In `Dispatcher.java`, replace the imports with:

```java
import java.time.Clock;
import java.time.LocalTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
```

Replace the constructor and the `nearestAvailable` stub with:

```java
    private final Map<String, Rider> riders;
    private final Map<String, AtomicReference<String>> orderByRider;
    private final Map<String, String> riderByOrder = new ConcurrentHashMap<>();
    private final ShiftSchedule schedule;
    private final Clock clock;

    public Dispatcher(Collection<Rider> riders, ShiftSchedule schedule, Clock clock) {
        Objects.requireNonNull(riders, "riders");
        this.schedule = Objects.requireNonNull(schedule, "schedule");
        this.clock = Objects.requireNonNull(clock, "clock");

        Map<String, Rider> byId = new LinkedHashMap<>();
        Map<String, AtomicReference<String>> slots = new LinkedHashMap<>();
        for (Rider rider : riders) {
            Objects.requireNonNull(rider, "rider");
            if (byId.putIfAbsent(rider.id(), rider) != null) {
                throw new IllegalArgumentException("duplicate rider id: " + rider.id());
            }
            slots.put(rider.id(), new AtomicReference<>());
        }
        this.riders = Map.copyOf(byId);
        this.orderByRider = Map.copyOf(slots); // fixed key set: only the slots' contents change
    }

    /** Story 2: the K closest riders that are on shift now and not carrying an order. */
    public List<Rider> nearestAvailable(Location restaurant, int k) {
        LocalTime now = LocalTime.now(clock);
        return NearestRiders.find(riders.values(), restaurant, k, rider -> isAvailable(rider, now));
    }
```

Add to the class, at the end:

```java
    private boolean isAvailable(Rider rider, LocalTime now) {
        return orderByRider.get(rider.id()).get() == null && schedule.isOnShift(rider.id(), now);
    }
```

- `orderByRider` gives every rider one `AtomicReference<String>` slot: the id of the order they
  carry, or `null` when free. All slots start empty. Task 3 fills them. It is here now because
  "available" already means "on shift **and** free".
- `riderByOrder` is the other direction: order id to rider id. Task 3 uses it.
- Both rider maps are copied with `Map.copyOf`, so the set of riders never changes after the
  constructor. Only the contents of the slots change. That matters in Task 4: threads only ever
  read these two maps.
- Two riders with the same id are rejected. One of them would silently disappear from the map.
- `LocalTime.now(clock)` is read **once** per call, so every rider is checked against the same time.

### Step 5: a clock the test can move

Create `MutableClock.java` in the test folder:

```java
package com.amigoscode.dispatch;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A test clock the test moves by hand. */
final class MutableClock extends Clock {

    private volatile Instant now;

    MutableClock(Instant start) {
        this.now = start;
    }

    void advance(Duration duration) {
        now = now.plus(duration);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        throw new UnsupportedOperationException();
    }

    @Override
    public Instant instant() {
        return now;
    }
}
```

`Clock.fixed(...)` is enough when the time never changes. To test "on shift at 12:00, off shift at
13:00" in one test, you need a clock you can move.

### Step 6: the tests

Create `DispatcherTest.java`:

```java
package com.amigoscode.dispatch;

import com.amigoscode.dispatch.AssignmentResult.Assigned;
import com.amigoscode.dispatch.AssignmentResult.NoRiderAvailable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Stories 2 and 3: availability means on shift and free; assign and complete. */
class DispatcherTest {

    static final Location RESTAURANT = new Location(52.5200, 13.4050);

    // Closest to farthest from the restaurant.
    static final Rider NEAR = new Rider("near", new Location(52.521, 13.405));
    static final Rider MID = new Rider("mid", new Location(52.530, 13.410));
    static final Rider FAR = new Rider("far", new Location(52.600, 13.400));

    MutableClock clock;
    ShiftSchedule schedule;

    @BeforeEach
    void setUp() {
        clock = new MutableClock(Instant.parse("2026-09-30T12:00:00Z")); // 12:00 local (UTC)
        schedule = new ShiftSchedule();
    }

    void allDay(Rider... riders) {
        for (Rider rider : riders) {
            schedule.addShift(rider.id(), LocalTime.MIN, LocalTime.MAX);
        }
    }

    Dispatcher dispatcher(Rider... riders) {
        return new Dispatcher(List.of(riders), schedule, clock);
    }

    static Order order(String id) {
        return new Order(id, RESTAURANT);
    }

    static String riderIdOf(AssignmentResult result) {
        assertThat(result).isInstanceOf(Assigned.class);
        return ((Assigned) result).rider().id();
    }

    @Nested
    class Story2OnlyOnShiftRidersAreAvailable {

        @Test
        void offShiftRidersAreSkippedEvenWhenClosest() {
            schedule.addShift("near", LocalTime.of(18, 0), LocalTime.of(22, 0)); // evening only
            allDay(MID, FAR);
            Dispatcher dispatcher = dispatcher(NEAR, MID, FAR);

            assertThat(dispatcher.nearestAvailable(RESTAURANT, 3)).containsExactly(MID, FAR);
        }

        @Test
        void aRiderWithNoShiftsIsNeverAvailable() {
            allDay(FAR);
            assertThat(dispatcher(NEAR, FAR).nearestAvailable(RESTAURANT, 2)).containsExactly(FAR);
        }

        @Test
        void availabilityFollowsTheClock() {
            schedule.addShift("near", LocalTime.of(12, 0), LocalTime.of(13, 0));
            Dispatcher dispatcher = dispatcher(NEAR);

            assertThat(dispatcher.nearestAvailable(RESTAURANT, 1)).containsExactly(NEAR);
            clock.advance(Duration.ofHours(1)); // 13:00, shift end is exclusive
            assertThat(dispatcher.nearestAvailable(RESTAURANT, 1)).isEmpty();
        }
    }
}
```

The rider helpers and `riderIdOf` are for Task 3.

```bash
./mvnw test
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.094 s -- in com.amigoscode.dispatch.DispatcherTest$Story2OnlyOnShiftRidersAreAvailable
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.100 s -- in com.amigoscode.dispatch.DispatcherTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.109 s -- in com.amigoscode.dispatch.ShiftScheduleTest$OnShift
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.015 s -- in com.amigoscode.dispatch.ShiftScheduleTest$Merge
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.132 s -- in com.amigoscode.dispatch.ShiftScheduleTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.057 s -- in com.amigoscode.dispatch.NearestRidersTest$FindNearest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.036 s -- in com.amigoscode.dispatch.NearestRidersTest$Distance
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.101 s -- in com.amigoscode.dispatch.NearestRidersTest
[INFO] Tests run: 32, Failures: 0, Errors: 0, Skipped: 0
```

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 17, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.151 s -- in com.amigoscode.dispatch.Task2RiderShiftsCheck
[INFO] Tests run: 17, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Merge intervals: **sort by start, then fold**. Say O(n log n), and say "touching counts as
  overlapping" out loud.
- Decide whether the end is inclusive, write it down, and test both edges (09:59, 10:00, 13:59:59,
  14:00).
- Never read the system clock inside logic you want to test. Inject a `Clock`.

---

## Task 3: Assignment (20 min)

**The idea:** each rider's slot holds the order they carry. Assigning claims a free slot. Completing
empties it. "Nobody free" is a normal answer, not an exception.

### Step 1: an order must have an id and a restaurant

Replace the whole of `Order.java` with:

```java
package com.amigoscode.dispatch;

import java.util.Objects;

/** An order waiting for a rider, picked up at the restaurant. */
public record Order(String id, Location restaurant) {

    public Order {
        if (id == null || id.isBlank()) {
            throw new IllegalArgumentException("order id must not be blank");
        }
        Objects.requireNonNull(restaurant, "restaurant");
    }
}
```

### Step 2: assign and complete

In `Dispatcher.java`, replace the four stubs, from `assign` down to `isBusy`, with:

```java
    /** Story 3: claim the nearest available rider for {@code order}. */
    public AssignmentResult assign(Order order) {
        Objects.requireNonNull(order, "order");
        if (riderByOrder.containsKey(order.id())) {
            throw new IllegalStateException("order already assigned: " + order.id());
        }

        // Rank every free rider, not just the closest one: under contention the closest may be
        // claimed by another thread between ranking and claiming, and then we fall through to the
        // next. With 100k riders you would rank a small K and widen only if all K are lost.
        for (Rider rider : nearestAvailable(order.restaurant(), riders.size())) {
            AtomicReference<String> slot = orderByRider.get(rider.id());
            if (slot.compareAndSet(null, order.id())) {
                if (riderByOrder.putIfAbsent(order.id(), rider.id()) != null) {
                    slot.set(null); // the same order raced itself in: give the rider back
                    throw new IllegalStateException("order already assigned: " + order.id());
                }
                return new AssignmentResult.Assigned(order, rider);
            }
        }
        return new AssignmentResult.NoRiderAvailable(order);
    }

    /**
     * Story 3: the order is delivered and its rider is free again. Returns {@code false} for an
     * order that is unknown or already completed, so a retried "delivered" event is harmless.
     */
    public boolean complete(String orderId) {
        Objects.requireNonNull(orderId, "orderId");
        String riderId = riderByOrder.remove(orderId);
        if (riderId == null) {
            return false;
        }
        // Only this call removed the order, so the rider's slot still holds it: clear it. Not
        // compareAndSet(orderId, null): that compares references (==), and an order id from a JSON
        // request or a database row is an equal String but not the same object.
        orderByRider.get(riderId).set(null);
        return true;
    }

    /** The rider currently carrying {@code orderId}, if any. */
    public Optional<Rider> riderFor(String orderId) {
        Objects.requireNonNull(orderId, "orderId");
        return Optional.ofNullable(riderByOrder.get(orderId)).map(riders::get);
    }

    public boolean isBusy(String riderId) {
        AtomicReference<String> slot = orderByRider.get(riderId);
        if (slot == null) {
            throw new IllegalArgumentException("unknown rider: " + riderId);
        }
        return slot.get() != null;
    }
```

Read `assign` slowly. Every line is there for a reason:

- **Same order twice.** If the order is already assigned, throw. A retried "assign" event must not
  take a second rider.
- **Rank, then claim.** `nearestAvailable` ranks every free rider. Then, closest first, try to
  claim one with `slot.compareAndSet(null, order.id())`. That call means "if this slot is still
  empty, put my order in it", as **one** step that no other thread can split. If it returns
  `false`, another thread took that rider a moment ago: try the next one. Task 4 tests this.
- **The same order on two threads.** Both threads can pass the first check before either has
  saved anything. Both claim a rider. Then `putIfAbsent` lets only one of them record the order.
  The loser gives its rider back (`slot.set(null)`) and throws. Without that line, the rider
  would stay busy forever with an order nobody knows about.
- **Nobody free** returns `NoRiderAvailable`. The caller has to handle it: the compiler sees the
  `sealed` interface, and a `switch` over it must cover both cases.

`complete`:

- `riderByOrder.remove(orderId)` returns the rider and deletes the order in one atomic step.
  If two "delivered" events arrive for the same order, only one gets the rider back. The other
  gets `null` and returns `false`.
- Then it empties the rider's slot with `set(null)`. The comment says why it does not use
  `compareAndSet(orderId, null)`: see "Break it on purpose" below.

### Step 3: the tests

Add to the class `DispatcherTest`:

```java
    @Nested
    class Story3AssignAndComplete {

        @Test
        void assignsTheNearestAvailableRiderAndMarksThemBusy() {
            allDay(NEAR, MID, FAR);
            Dispatcher dispatcher = dispatcher(FAR, NEAR, MID);

            AssignmentResult result = dispatcher.assign(order("o1"));

            assertThat(result).isEqualTo(new Assigned(order("o1"), NEAR));
            assertThat(dispatcher.isBusy("near")).isTrue();
            assertThat(dispatcher.riderFor("o1")).contains(NEAR);
            assertThat(dispatcher.nearestAvailable(RESTAURANT, 3)).containsExactly(MID, FAR);
        }

        @Test
        void aBusyRiderIsNeverGivenASecondOrder() {
            allDay(NEAR, MID);
            Dispatcher dispatcher = dispatcher(NEAR, MID);

            assertThat(riderIdOf(dispatcher.assign(order("o1")))).isEqualTo("near");
            assertThat(riderIdOf(dispatcher.assign(order("o2")))).isEqualTo("mid");
            assertThat(dispatcher.assign(order("o3"))).isEqualTo(new NoRiderAvailable(order("o3")));
        }

        @Test
        void noRidersAtAllIsAnExplicitResult() {
            assertThat(dispatcher().assign(order("o1"))).isInstanceOf(NoRiderAvailable.class);
        }

        @Test
        void offShiftRidersAreNotAssigned() {
            schedule.addShift("near", LocalTime.of(6, 0), LocalTime.of(11, 0));
            Dispatcher dispatcher = dispatcher(NEAR);

            assertThat(dispatcher.assign(order("o1"))).isInstanceOf(NoRiderAvailable.class);
            assertThat(dispatcher.isBusy("near")).isFalse();
        }

        @Test
        void completingFreesTheRiderForTheNextOrder() {
            allDay(NEAR, FAR);
            Dispatcher dispatcher = dispatcher(NEAR, FAR);
            dispatcher.assign(order("o1"));

            assertThat(dispatcher.complete("o1")).isTrue();

            assertThat(dispatcher.isBusy("near")).isFalse();
            assertThat(dispatcher.riderFor("o1")).isEmpty();
            assertThat(riderIdOf(dispatcher.assign(order("o2")))).isEqualTo("near");
        }

        @Test
        void completingTwiceOrAnUnknownOrderReturnsFalse() {
            allDay(NEAR);
            Dispatcher dispatcher = dispatcher(NEAR);
            dispatcher.assign(order("o1"));
            dispatcher.complete("o1");
            dispatcher.assign(order("o2"));

            assertThat(dispatcher.complete("o1")).isFalse(); // must not free near from o2
            assertThat(dispatcher.isBusy("near")).isTrue();
            assertThat(dispatcher.complete("nope")).isFalse();
        }

        @Test
        void completeFindsTheOrderByValueNotByReference() {
            allDay(NEAR);
            Dispatcher dispatcher = dispatcher(NEAR);
            dispatcher.assign(order("o1"));

            assertThat(dispatcher.complete(new String("o1"))).isTrue(); // equal, but another object
            assertThat(dispatcher.isBusy("near")).isFalse();
        }

        @Test
        void anOrderThatFoundNoRiderCanBeAssignedLater() {
            allDay(NEAR);
            Dispatcher dispatcher = dispatcher(NEAR);
            dispatcher.assign(order("o1"));
            assertThat(dispatcher.assign(order("o2"))).isInstanceOf(NoRiderAvailable.class);

            dispatcher.complete("o1");

            assertThat(riderIdOf(dispatcher.assign(order("o2")))).isEqualTo("near");
        }

        @Test
        void aFailedAssignmentLeavesNoTrace() {
            Dispatcher dispatcher = dispatcher(NEAR); // no shifts
            dispatcher.assign(order("o1"));

            assertThat(dispatcher.riderFor("o1")).isEmpty();
            assertThat(dispatcher.complete("o1")).isFalse();
        }

        @Test
        void theSameOrderCannotBeAssignedTwice() {
            allDay(NEAR, MID);
            Dispatcher dispatcher = dispatcher(NEAR, MID);
            dispatcher.assign(order("o1"));

            assertThatThrownBy(() -> dispatcher.assign(order("o1"))).isInstanceOf(IllegalStateException.class);
            assertThat(dispatcher.isBusy("mid")).isFalse();
        }

        @Test
        void rejectsBadInput() {
            assertThatThrownBy(() -> dispatcher(NEAR, NEAR)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new Dispatcher(List.of(), schedule, null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> dispatcher().assign(null)).isInstanceOf(NullPointerException.class);
            assertThatThrownBy(() -> new Order(" ", RESTAURANT)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> dispatcher().isBusy("ghost")).isInstanceOf(IllegalArgumentException.class);
        }
    }
```

Look at `completingTwiceOrAnUnknownOrderReturnsFalse`. After `o1` is completed, the same rider
takes `o2`. A late, repeated "o1 delivered" must not free the rider from `o2`.

```bash
./mvnw test
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.268 s -- in com.amigoscode.dispatch.DispatcherTest$Story3AssignAndComplete
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.029 s -- in com.amigoscode.dispatch.DispatcherTest$Story2OnlyOnShiftRidersAreAvailable
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.312 s -- in com.amigoscode.dispatch.DispatcherTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.012 s -- in com.amigoscode.dispatch.ShiftScheduleTest$OnShift
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.010 s -- in com.amigoscode.dispatch.ShiftScheduleTest$Merge
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.025 s -- in com.amigoscode.dispatch.ShiftScheduleTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.057 s -- in com.amigoscode.dispatch.NearestRidersTest$FindNearest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.114 s -- in com.amigoscode.dispatch.NearestRidersTest$Distance
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.175 s -- in com.amigoscode.dispatch.NearestRidersTest
[INFO] Tests run: 43, Failures: 0, Errors: 0, Skipped: 0
```

### Break it on purpose (5 min)

`compareAndSet(orderId, null)` looks like the safe way to empty the slot: "only if it still holds
my order". Try it. In `complete`, change the `set(null)` line to:

```java
        orderByRider.get(riderId).compareAndSet(orderId, null);
```

```
[ERROR] Tests run: 11, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.163 s <<< FAILURE! -- in com.amigoscode.dispatch.DispatcherTest$Story3AssignAndComplete
[ERROR] com.amigoscode.dispatch.DispatcherTest$Story3AssignAndComplete.completeFindsTheOrderByValueNotByReference -- Time elapsed: 0.012 s <<< FAILURE!
org.opentest4j.AssertionFailedError: 

Expecting value to be false but was true
[ERROR] Tests run: 43, Failures: 1, Errors: 0, Skipped: 0
```

`AtomicReference.compareAndSet` compares **references** (`==`), not `equals`. The test assigns
`"o1"` and completes `new String("o1")`: equal text, different object. `complete` removes the order
and returns `true`, but the slot keeps the old object, so the rider stays busy forever. Every other
test passed, because Java reuses the same object for the same string literal. In production the
order id comes from a JSON request or a database row, so it is always a new object. **Undo the
change.**

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.153 s -- in com.amigoscode.dispatch.Task3AssignmentCheck
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Model "nobody free" as a value (`NoRiderAvailable`), not `null` or an exception.
- Make repeated events harmless: a second `complete` returns `false` and frees nobody.
- `compareAndSet` on an `AtomicReference` uses `==`. Fine for `null` and for objects you created;
  wrong for "equal" strings.

---

## Task 4: Many Threads (25 min)

No new logic. The `compareAndSet` from Task 3 is already the thread-safe version. This task proves
it, then breaks it.

### Step 1: write down why it is safe

In `Dispatcher.java`, replace the one-line comment above `public final class Dispatcher` with:

```java
/**
 * Stories 2 to 4: assigns each order to the nearest free, on-shift rider.
 *
 * <p>Concurrency: every rider has one {@link AtomicReference} slot holding the id of the order they
 * carry, or {@code null} when free. Claiming a rider is a single {@code compareAndSet(null, orderId)},
 * so two threads can never both win the same rider, and no thread ever holds more than one rider at
 * a time, so there is no lock ordering to get wrong. A thread that loses a race simply tries the
 * next-closest candidate.
 */
```

In the interview, say this paragraph out loud. "No thread ever holds two riders at once" is the
reason there is no deadlock.

### Step 2: the concurrency tests

Create `DispatcherConcurrencyTest.java`:

```java
package com.amigoscode.dispatch;

import com.amigoscode.dispatch.AssignmentResult.Assigned;
import com.amigoscode.dispatch.AssignmentResult.NoRiderAvailable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;

/** Story 4. */
class DispatcherConcurrencyTest {

    static final Location RESTAURANT = new Location(52.5200, 13.4050);
    static final Clock NOON = Clock.fixed(Instant.parse("2026-09-30T12:00:00Z"), ZoneOffset.UTC);
    static final int THREADS = 8;

    /** Riders on a line north of the restaurant, all on shift all day. */
    static Dispatcher dispatcherWithRiders(int count) {
        ShiftSchedule schedule = new ShiftSchedule();
        List<Rider> riders = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            Rider rider = new Rider("r" + i, new Location(52.5200 + i * 0.001, 13.4050));
            riders.add(rider);
            schedule.addShift(rider.id(), LocalTime.MIN, LocalTime.MAX);
        }
        return new Dispatcher(riders, schedule, NOON);
    }

    /** Submits every order at once behind a start gate and returns the results. */
    static List<AssignmentResult> assignConcurrently(Dispatcher dispatcher, int orders) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<AssignmentResult>> futures = new ArrayList<>();
            for (int i = 0; i < orders; i++) {
                Order order = new Order("o" + i, RESTAURANT);
                futures.add(pool.submit(() -> {
                    start.await();
                    return dispatcher.assign(order);
                }));
            }
            start.countDown();
            List<AssignmentResult> results = new ArrayList<>();
            for (Future<AssignmentResult> future : futures) {
                results.add(future.get());
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void thousandOrdersAgainstFiftyRidersAssignExactlyFiftyToDistinctRiders() throws Exception {
        Dispatcher dispatcher = dispatcherWithRiders(50);

        List<AssignmentResult> results = assignConcurrently(dispatcher, 1_000);

        List<Assigned> assigned = results.stream()
                .filter(Assigned.class::isInstance).map(Assigned.class::cast).toList();
        assertThat(assigned).hasSize(50);
        assertThat(assigned.stream().map(a -> a.rider().id()).distinct()).hasSize(50);
        assertThat(results.stream().filter(NoRiderAvailable.class::isInstance)).hasSize(950);
        for (Assigned a : assigned) {
            assertThat(dispatcher.riderFor(a.order().id())).contains(a.rider());
        }
        for (int i = 0; i < 50; i++) {
            assertThat(dispatcher.isBusy("r" + i)).isTrue();
        }
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void fewerOrdersThanRidersAreAllAssigned() throws Exception {
        Dispatcher dispatcher = dispatcherWithRiders(50);

        List<AssignmentResult> results = assignConcurrently(dispatcher, 30);

        assertThat(results).allMatch(Assigned.class::isInstance);
        assertThat(results.stream().map(r -> ((Assigned) r).rider().id()).distinct()).hasSize(30);
    }

    /**
     * A retried "assign" event: the same order arrives on every thread at once. Each round, one
     * thread wins, the others are told the order is already assigned, and exactly one rider is busy.
     * A thread that claimed a rider and then lost the order must give that rider back.
     */
    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void theSameOrderSentFromManyThreadsAtOnceIsAssignedOnce() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            for (int round = 0; round < 200; round++) {
                Dispatcher dispatcher = dispatcherWithRiders(THREADS);
                Order order = new Order("o" + round, RESTAURANT);
                CountDownLatch start = new CountDownLatch(1);
                List<Future<AssignmentResult>> futures = new ArrayList<>();
                for (int t = 0; t < THREADS; t++) {
                    futures.add(pool.submit(() -> {
                        start.await();
                        return dispatcher.assign(order);
                    }));
                }
                start.countDown();

                int assigned = 0;
                int rejected = 0;
                for (Future<AssignmentResult> future : futures) {
                    try {
                        assertThat(future.get()).isInstanceOf(Assigned.class);
                        assigned++;
                    } catch (ExecutionException e) {
                        assertThat(e.getCause()).isInstanceOf(IllegalStateException.class);
                        rejected++;
                    }
                }
                long busy = IntStream.range(0, THREADS).filter(i -> dispatcher.isBusy("r" + i)).count();

                assertThat(assigned).as("round %d: assigned", round).isEqualTo(1);
                assertThat(rejected).as("round %d: rejected", round).isEqualTo(THREADS - 1);
                assertThat(busy).as("round %d: busy riders", round).isEqualTo(1);
            }
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    @Timeout(value = 30, unit = TimeUnit.SECONDS)
    void noRiderEverHoldsTwoOrdersWhileOrdersAreAssignedAndCompleted() throws Exception {
        Dispatcher dispatcher = dispatcherWithRiders(5);
        Map<String, AtomicInteger> ordersHeld = new ConcurrentHashMap<>();
        AtomicInteger maxHeld = new AtomicInteger();
        AtomicInteger delivered = new AtomicInteger();

        ExecutorService pool = Executors.newFixedThreadPool(THREADS);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<?>> futures = new ArrayList<>();
            for (int t = 0; t < THREADS; t++) {
                int thread = t;
                futures.add(pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 2_000; i++) {
                        Order order = new Order("t" + thread + "-o" + i, RESTAURANT);
                        if (dispatcher.assign(order) instanceof Assigned(Order o, Rider rider)) {
                            AtomicInteger held = ordersHeld.computeIfAbsent(rider.id(), id -> new AtomicInteger());
                            maxHeld.accumulateAndGet(held.incrementAndGet(), Math::max);
                            held.decrementAndGet(); // before complete: the rider is still ours
                            assertThat(dispatcher.complete(o.id())).isTrue();
                            delivered.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        assertThat(maxHeld.get()).isEqualTo(1);
        assertThat(delivered.get()).isPositive();
        for (int i = 0; i < 5; i++) {
            assertThat(dispatcher.isBusy("r" + i)).isFalse();
        }
    }
}
```

How to make threads really overlap:

- A pool of 8 threads, and a `CountDownLatch` of 1 as a **start gate**. Every task first waits on
  `start.await()`. Only when all tasks are submitted does `start.countDown()` let them all go at
  once. Without the gate, the first tasks can finish before the last ones start, and the test
  proves nothing.
- `future.get()` rethrows anything that went wrong inside a thread. An assertion that fails in a
  pool thread and is never collected is silently lost.
- `@Timeout` turns a deadlock into a failed test instead of a build that hangs.

What each test proves:

| Test | Riders | Orders | Must see |
|---|---|---|---|
| `thousandOrders...` | 50 | 1,000 at once | exactly 50 `Assigned`, to 50 different riders, and 950 `NoRiderAvailable` |
| `fewerOrdersThanRiders...` | 50 | 30 at once | all 30 assigned, to 30 different riders. A thread that loses a race must try the next rider, not give up |
| `theSameOrderSent...` | 8 | the same order on 8 threads, 200 rounds | 1 `Assigned`, 7 rejected, 1 busy rider, every round |
| `noRiderEverHolds...` | 5 | 8 threads × 2,000 assign + complete | no rider counted twice at the same time; every rider free at the end |

```bash
./mvnw test
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.445 s -- in com.amigoscode.dispatch.DispatcherConcurrencyTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.017 s -- in com.amigoscode.dispatch.DispatcherTest$Story3AssignAndComplete
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.002 s -- in com.amigoscode.dispatch.DispatcherTest$Story2OnlyOnShiftRidersAreAvailable
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.022 s -- in com.amigoscode.dispatch.DispatcherTest
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.006 s -- in com.amigoscode.dispatch.ShiftScheduleTest$OnShift
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.006 s -- in com.amigoscode.dispatch.ShiftScheduleTest$Merge
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.046 s -- in com.amigoscode.dispatch.ShiftScheduleTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.039 s -- in com.amigoscode.dispatch.NearestRidersTest$FindNearest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.030 s -- in com.amigoscode.dispatch.NearestRidersTest$Distance
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.071 s -- in com.amigoscode.dispatch.NearestRidersTest
[INFO] Tests run: 47, Failures: 0, Errors: 0, Skipped: 0
```

47 tests, the same as `git checkout solutions/rider-dispatch`.

### Break it on purpose (10 min)

**1. Check-then-act.** This is the bug Task 4 exists to catch. In `assign`, replace
`if (slot.compareAndSet(null, order.id())) {` with a check and a separate write:

```java
            if (slot.get() == null) {
                slot.set(order.id());
```

Run only the concurrency tests, a few times:

```bash
./mvnw test -Dtest=DispatcherConcurrencyTest
```

One of the runs (the long lists are cut):

```
[ERROR] Failures: 
[ERROR]   DispatcherConcurrencyTest.fewerOrdersThanRidersAreAllAssigned:98 
Expected size: 30 but was: 27 in:
["r7",
    ... (26 more rider ids)
[ERROR]   DispatcherConcurrencyTest.noRiderEverHoldsTwoOrdersWhileOrdersAreAssignedAndCompleted:183 
expected: 1
 but was: 4
[ERROR]   DispatcherConcurrencyTest.theSameOrderSentFromManyThreadsAtOnceIsAssignedOnce:139 [round 1: busy riders] 
expected: 1L
 but was: 0L
[ERROR]   DispatcherConcurrencyTest.thousandOrdersAgainstFiftyRidersAssignExactlyFiftyToDistinctRiders:79 
Expected size: 50 but was: 52 in:
[Assigned[order=Order[id=o0, restaurant=Location[lat=52.52, lon=13.405]], rider=Rider[id=r6, location=Location[lat=52.526, lon=13.405]]],
    ... (51 more Assigned lines; among them:)
    Assigned[order=Order[id=o2, restaurant=Location[lat=52.52, lon=13.405]], rider=Rider[id=r0, location=Location[lat=52.52, lon=13.405]]],
    Assigned[order=Order[id=o4, restaurant=Location[lat=52.52, lon=13.405]], rider=Rider[id=r0, location=Location[lat=52.52, lon=13.405]]],
    Assigned[order=Order[id=o51, restaurant=Location[lat=52.52, lon=13.405]], rider=Rider[id=r49, location=Location[lat=52.569, lon=13.405]]],
    Assigned[order=Order[id=o52, restaurant=Location[lat=52.52, lon=13.405]], rider=Rider[id=r49, location=Location[lat=52.569, lon=13.405]]],
[ERROR] Tests run: 4, Failures: 4, Errors: 0, Skipped: 0
```

Between the check and the write, another thread can do the same check. Both see the slot empty,
both write, and both think they have the rider:

- 1,000 orders, 50 riders: 52 assigned. Rider `r0` got `o2` **and** `o4`.
- 30 orders, 50 riders: 30 assigned, but to only 27 different riders.
- Assign and complete in a loop: one rider held 4 orders at the same moment.
- The same order on 8 threads: 0 busy riders. Two threads wrote the same order into the same
  rider. One lost at `putIfAbsent` and "gave back" that rider, which the winner was using.

Run it again and the numbers change. In 13 runs it failed every time, with 2 to 4 of the 4 tests
red. That is what a race looks like: always wrong, never wrong the same way. **Undo the change.**

**2. Forget to give the rider back.** In `assign`, delete the line
`slot.set(null); // the same order raced itself in: give the rider back`.

```
[ERROR] com.amigoscode.dispatch.DispatcherConcurrencyTest.theSameOrderSentFromManyThreadsAtOnceIsAssignedOnce -- Time elapsed: 0.100 s <<< FAILURE!
org.opentest4j.AssertionFailedError: 
[round 0: busy riders] 
expected: 1L
 but was: 2L
[ERROR] Tests run: 47, Failures: 1, Errors: 0, Skipped: 0
```

Most of the 8 threads arrive after the winner has saved the order, and the first check
(`containsKey`) stops them. But a thread that passed that check at the same moment as the winner
has already claimed a rider. It loses at `putIfAbsent`, and without the give-back that rider stays
busy forever with an order nobody knows about. Here it happened in the very first round: 2 busy
riders for 1 order. Only the 8-thread test catches it: a single thread can never make the same
order arrive twice at the same moment. **Undo the change.**

### The simpler answer: one lock

You can also make `assign` and `complete` `synchronized`. That is correct, and it is a fine first
answer in an interview. Say so, then say what it costs: one lock for the whole city, so every
assignment waits for every other one, even for riders on opposite sides of town. The
per-rider `compareAndSet` only makes two threads compete when they want the **same** rider.

If you ever must lock two riders at once (for example, to swap their orders), take the locks in a
fixed order, by rider id. Two threads that lock A then B, and B then A, can each wait for the
other forever.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.415 s -- in com.amigoscode.dispatch.Task4ManyThreadsCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- `if (free) take()` is two steps. Another thread can run between them. Make it one step:
  `compareAndSet`, a lock, or a conditional `UPDATE ... WHERE status = 'FREE'` in a database.
- A concurrency test needs a start gate, many repetitions, `future.get()` and a timeout.
- Count what must be true at the end: how many assigned, to how many **distinct** riders, how many
  busy.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). Say them out loud until they
come without notes.

**How would you find nearby riders among 100k in a city?**
Do not compute 100,000 distances for every order. Put riders in a **geo index**: split the map into
cells (geohash, or Uber's H3 hexagons), keep a map from cell to the riders in it, and update it as
locations come in. For an order, look in the restaurant's cell and its neighbours, and widen the
ring until you have enough candidates. Then run Task 1's top-K on those few hundred riders only.
Redis does this for you with `GEOADD` and `GEOSEARCH ... BYRADIUS ... ASC COUNT k`.

**The dispatcher runs on several instances. How do you avoid double assignment?**
An `AtomicReference` only protects one JVM. With several instances, the rider's state must live in
one place that says yes to only one of them:
- Give each city **one owner** (one instance holds a lease or a per-city lock), so only one
  dispatcher assigns in that city at a time.
- Or let the database decide: `UPDATE riders SET order_id = ? WHERE id = ? AND order_id IS NULL`,
  and check that 1 row changed. That is `compareAndSet` in SQL. `SELECT ... FOR UPDATE` also works.
- Add **fencing tokens**: each lease has a number that goes up. Writes carry it, and the store
  rejects a write with an old number, so a paused old owner cannot overwrite the new one.

**How would you batch two orders onto one rider?**
Choosing which orders go together, and in which order to visit the stops, is a vehicle routing
problem. That is NP-hard, so nobody solves it exactly at city scale. Use heuristics: the extra
travel time of inserting the second order into the rider's route (insertion cost), same or nearby
restaurant, a limit on the detour for the first customer, and the promised delivery time. Then
re-run the optimisation every few seconds as new orders and locations arrive.

**What goes into an ETA?**
Rider to restaurant (by vehicle type: bike, scooter, car), food preparation time, waiting time at
the restaurant, restaurant to customer, and the handover at the door (finding the flat, stairs).
Adjust for traffic, weather and time of day. Each part is a model learned from past deliveries,
and the ETA is checked against what really happened.

**Design question: design the rider dispatch service.**
- **Ingest** rider locations from the app every few seconds into the geo index (Redis or in memory
  per city).
- **Order events** (placed, ready, picked up, delivered) come through a queue such as Kafka.
- **An assignment loop per city**, every few seconds: take the waiting orders, find candidate riders
  in the geo index, score them (distance, ETA, batching), and choose.
- **Offer, then accept.** The rider app gets an offer with a timeout. Accept makes the assignment
  final. Reject or timeout puts the order back in the next round.
- **State changes are conditional and idempotent**: `FREE -> OFFERED -> ASSIGNED -> FREE`, each
  one an `UPDATE ... WHERE status = ?`, so a repeated event changes nothing (like `complete`
  returning `false`).
- **Crash in the middle**: the state is in the database, not in memory. A new owner of the city
  reloads it. Offers that time out go back into the pool. Fencing tokens stop the old owner.

---

## Going Further

The concept projects go deeper into the ideas behind Tasks 3 and 4, with Spring Boot and a real
database:

- [Thread safety](../concepts/junior-mid/06-thread-safety/): check-then-act, `AtomicInteger`,
  `ConcurrentHashMap` and the races they fix
- [Idempotency](../concepts/junior-mid/08-idempotency/): making a repeated request or event
  harmless, like a second `complete`
- [Locking](../concepts/junior-mid/07-locking/): `SELECT ... FOR UPDATE` and optimistic `@Version`,
  the database version of claiming a rider
- [Constraints and races](../concepts/junior-mid/10-constraints-and-races/): letting the database
  refuse the second claim
- [SQL transfer](../sql-transfer/): the conditional `UPDATE ... WHERE` that replaces
  `compareAndSet` when the state lives in a database
