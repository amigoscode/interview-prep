# Interview Tasks — Load Balancer

Sequential user stories, one at a time, each finished with tests before the next. Budget
**30 minutes** for tasks 1 to 4, task 5 if time remains. The time next to each task is its share of
that budget.

Stuck, or short on time? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) gives you the
code, the tests, the expected output and the explanation, step by step. Guided, the five tasks take
about an hour and a half. Then do it again here, against the clock.

Done with a task? `./mvnw test -Dcheck=1` (or `2` to `5`, or `all`) runs the official checks for it:
the worked solution's tests, kept in `checks/`. Write your own tests first; the checks are there to
catch what yours missed. They call a few names the stories leave open: see
[What the checks expect](#what-the-checks-expect).

---

## Task 1: Register (6 min)

**Story:** *A load balancer holds up to N instance addresses. `register(address)` adds one and
returns `true`; it returns `false` when the address is already present or the balancer is full.*

**Acceptance Criteria:**
- Capacity of 0 or less is rejected in the constructor
- Duplicates return `false` and do not change the size
- `null` is rejected

**Hints:**
- Ask: "Is an address a `String`, or should I model it?" A `String` is fine; say why
- A `Set` gives uniqueness for free; which `Set`, and why, is the follow-up

---

## Task 2: Unregister (3 min)

**Story:** *`unregister(address)` removes one and returns whether it was present.*

**Acceptance Criteria:**
- Removing an unknown address returns `false`
- Removing frees capacity for a new registration

---

## Task 3: Get (6 min)

**Story:** *`get()` returns one registered address at random. With none registered it throws.*

**Acceptance Criteria:**
- Empty balancer throws a specific exception
- Only registered addresses are ever returned
- Over many calls every address is eventually returned
- "Equal probability" is tested: over many calls each address gets about the same share (a wide
  margin, so the test never fails by bad luck)

**Hints:**
- Ask: "Equal probability?" and "Does the caller need to know which one?"
- `ThreadLocalRandom` rather than a shared `Random`

---

## Task 4: Strategy (8 min)

**Story:** *Make the selection algorithm pluggable: random and round robin. Round robin must cycle
through all addresses in registration order and wrap around.*

**Acceptance Criteria:**
- A `SelectionStrategy` interface with two implementations
- Round robin over `a, b, c` yields `a, b, c, a, b`
- Round robin adapts when an address is unregistered mid-cycle
- Round robin follows registration order even for addresses that do not hash in that order
  (`a, b, c` comes out of a plain `HashSet` in order too, so that test alone proves nothing)
- Round robin keeps returning valid addresses after its counter passes `Integer.MAX_VALUE`
- A `null` strategy is rejected in the constructor

**Hints:**
- Registration order means an ordered set: `LinkedHashSet`
- `Math.floorMod` keeps the index in range after the counter wraps; `%` would give a negative one

---

## Task 5: Many Threads (7 min)

**Story:** *Threads register, unregister and `get` at the same time. Nothing may throw a
`ConcurrentModificationException`, and round robin must stay correct.*

**Acceptance Criteria:**
- A test with 10 threads hammering all three operations completes without exceptions
- Round robin over three addresses under 6 concurrent threads distributes exactly evenly
- Threads racing to register into the last free place: exactly one wins, and the size never goes
  above the capacity (repeat the race many times: the window is tiny)
- The round-robin strategy on its own, called from many threads without the balancer's lock, still
  distributes exactly evenly

**Hints:**
- The critical sections are tiny and contention is low: `synchronized` is the right tool, and
  saying when you would switch to a `ReadWriteLock` or `CopyOnWriteArraySet` is the point

---

## What the checks expect

The checks are plain JUnit tests in package `com.amigoscode.lb`. Besides what the skeleton already
has (`new LoadBalancer(capacity)`, `register`, `unregister`, `get`), they call:

- **Task 1:** `int size()` on `LoadBalancer`. A capacity of 0 or less throws
  `IllegalArgumentException`. `register(null)` throws `NullPointerException`.
- **Task 3:** `get()` on an empty balancer throws `NoInstancesException`, an unchecked exception
  you write. `new LoadBalancer(capacity)` picks at random.
- **Task 4:** an interface `SelectionStrategy` with `String select(List<String> addresses)`, a class
  `RoundRobinSelection` with a public no-argument constructor, and a second constructor
  `new LoadBalancer(int capacity, SelectionStrategy strategy)`. A `null` strategy throws
  `NullPointerException`. The counter wrap-around is not in the checks: it needs 2^31 calls. Test it
  yourself by starting the counter near `Integer.MAX_VALUE`.
- **Task 5:** nothing new.

## Questions to Ask Afterwards

- What is the time complexity of your duplicate check? How does `HashSet.contains` work? (The
  word they want is **buckets**, then `equals` inside the bucket. Candidates have been rejected for
  saying "memory addresses".)
- What do `equals` and `hashCode` have to do with each other?
- Why `LinkedHashSet` and not `HashSet` or `ArrayList`?
- When is `synchronized` not enough?

## Tips for Interviewers

- This round is about code quality and communication. A candidate who writes a perfect
  algorithm silently scores lower than one who narrates a simple one.
- Ask for the tests before the next story, every time.
