# Interview Tasks — URL Shortener

Sequential user stories, one at a time. Budget **30 minutes**.

Stuck, or short on time? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) gives you the
code, the tests, the expected output and the explanation, step by step. Guided, the four tasks take
about an hour and a half.

---

## Task 1: Shorten and Expand (8 min)

**Story:** *`shorten(longUrl)` returns a short code. `expand(code)` returns the original URL, or
empty when the code is unknown.*

**Acceptance Criteria:**
- Null or blank input is rejected
- Invalid URLs are rejected; "valid" is agreed with the interviewer and written down (the
  solution uses: absolute `http` or `https` with a host). Each part of the rule has a test that
  fails without it: no scheme (`amigoscode.com`), wrong scheme (`ftp://`, `mailto:`), no host
  (`https:///no-host`)
- The scheme is case-insensitive: `HTTPS://amigoscode.com` is accepted
- Two different URLs never share a code
- `expand` of an unknown code is `Optional.empty()`, and so is `expand(null)`

---

## Task 2: Idempotent (4 min)

**Story:** *Shortening the same URL twice returns the same code.*

**Acceptance Criteria:**
- Same input, same code
- Surrounding whitespace does not create a second code

---

## Task 3: Pluggable Code Generation (10 min)

**Story:** *Support a counter-based base62 strategy and a random 8-character strategy. Codes must
stay unique either way.*

**Acceptance Criteria:**
- `CodeGenerator` interface, two implementations
- Base62 encodes like an odometer: `0`, ..., `Z`, `10`; `62^7 - 1` is `ZZZZZZZ`
- A random collision is retried, never overwrites an existing mapping: the first URL keeps its
  code and the second gets a new one
- The retry is bounded: a generator that only returns taken codes makes `shorten` fail with an
  exception instead of looping forever
- Random codes use all 62 characters
- Settings that can only produce an empty code are rejected (a negative counter start, a random
  length below 1)

**Hints:**
- Ask: "Do codes need to be unguessable?" That decides counter vs random

---

## Task 4: Many Threads (8 min)

**Story:** *20 threads shorten the same URL at the same time. Exactly one code is created.*

**Acceptance Criteria:**
- A test proves exactly one generator call and one distinct code across 20 threads
- Many threads shortening many URLs stay consistent (`expand(shorten(u)) == u`)
- Different URLs racing for the same candidate code never end up sharing it
- The tests catch the bug every run, not sometimes: start the threads together with a latch, and
  make the generator slow enough that a `get`-then-`put` version always fails

**Hints:**
- `ConcurrentHashMap.computeIfAbsent` is the whole answer. Being able to say why (`get` then `put`
  is two operations with a gap; `computeIfAbsent` is one atomic one) is the point
- Claim the code in the reverse map inside the same function so it can never lag
- `computeIfAbsent` gives one code per URL. It does not stop two *different* URLs from claiming the
  same code: that is what `putIfAbsent` on the reverse map is for

---

## Questions to Ask Afterwards

- Why base62? How many URLs fit in 7 characters?
- What happens to the counter strategy on two servers? (Id ranges, or a database sequence)
- Where does this live in production and what is the cache?

## Tips for Interviewers

- Watch for `HashMap` in task 4. If it survives, ask what happens under two threads.
