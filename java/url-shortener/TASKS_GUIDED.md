# Guided Tasks — URL Shortener

The same four tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/url-shortener` branch, in the order you build
it. Only `shorten` changes as you go: it grows in Tasks 1, 2 and 3, and the version you end with is
the solution's. Type the code rather than paste it if you can: the point is to understand each line
well enough to explain it in an interview. Budget **about an hour and a half** for all four tasks.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/url-shortener
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks the project is wired up. The other is the disabled starter test for Task 1.

**Where things go.** All production code goes in `src/main/java/com/amigoscode/shortener/`. All tests
go in `src/test/java/com/amigoscode/shortener/`. When a step says "add to the class", paste the code
inside the class, before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total. When a test fails, the lines after `[ERROR] Failures:` say which
test, on which line, and what it expected.

---

## Task 1: Shorten and Expand (25 min)

**The idea:** two operations. `shorten` checks the URL, makes a new code and remembers which URL it
belongs to. `expand` looks the code up. A map from code to URL is all the storage you need.

### Step 1: something that makes codes

`shorten` needs a new, unique code every time. The simplest unique thing is a counter: 1, 2, 3...
Written in base 62 (digits, then lower case, then upper case letters), the counter stays short.

Create `CodeGenerator.java`:

```java
package com.amigoscode.shortener;

/** Story 3. Produces a candidate short code; the shortener guarantees uniqueness. */
public interface CodeGenerator {
    String next();
}
```

Create `Base62CounterGenerator.java`:

```java
package com.amigoscode.shortener;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Sequential ids encoded in base62: 62^7 is about 3.5 trillion codes in 7 characters. Unique
 * by construction on one machine; across servers you would hand out id ranges or use a
 * database sequence, which is the follow-up question.
 */
public final class Base62CounterGenerator implements CodeGenerator {

    private static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private final AtomicLong counter;

    public Base62CounterGenerator() {
        this(1);
    }

    public Base62CounterGenerator(long start) {
        if (start < 0) throw new IllegalArgumentException("start must not be negative: " + start); // encode(-1) is ""
        this.counter = new AtomicLong(start);
    }

    @Override
    public String next() {
        return encode(counter.getAndIncrement());
    }

    static String encode(long value) {
        if (value == 0) return "0";
        StringBuilder sb = new StringBuilder();
        while (value > 0) {
            sb.append(ALPHABET.charAt((int) (value % 62)));
            value /= 62;
        }
        return sb.reverse().toString();
    }
}
```

- `CodeGenerator` is a one-method interface, so a test can pass a lambda such as `() -> "x"`. You
  will use that a lot in Tasks 3 and 4.
- `encode` works like reading an odometer. It takes the last digit (`value % 62`), then drops it
  (`value /= 62`), until nothing is left. The digits come out backwards, so it reverses them at the
  end. 61 is `Z`, the last character. 62 is `10`: "one 62, no units", exactly like 10 in decimal.
- `AtomicLong.getAndIncrement` hands out each number once, even when many threads call it at the
  same time. A plain `long` with `counter++` would not: two threads can read the same value.
- A negative start is rejected. `encode(-1)` would return `""`, and a blank code can never be
  expanded.

Task 3 tests this class and adds the second strategy. For now it is just the default.

### Step 2: the shortener

Replace the whole of `UrlShortener.java` with:

```java
package com.amigoscode.shortener;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class UrlShortener {

    private final CodeGenerator generator;
    private final Map<String, String> urlByCode = new ConcurrentHashMap<>();

    public UrlShortener() {
        this(new Base62CounterGenerator());
    }

    public UrlShortener(CodeGenerator generator) {
        this.generator = Objects.requireNonNull(generator, "generator");
    }

    public String shorten(String longUrl) {
        String url = normalise(longUrl);
        String code = generator.next();
        urlByCode.put(code, url);
        return code;
    }

    public Optional<String> expand(String code) {
        if (code == null || code.isBlank()) return Optional.empty();
        return Optional.ofNullable(urlByCode.get(code));
    }

    /**
     * Valid means: absolute http(s) URL with a host. Agreed with the interviewer, written down.
     * Schemes are case-insensitive (RFC 3986), so HTTPS://... is accepted too.
     */
    private static String normalise(String longUrl) {
        if (longUrl == null || longUrl.isBlank()) {
            throw new IllegalArgumentException("url must not be blank");
        }
        String trimmed = longUrl.trim();
        try {
            URI uri = new URI(trimmed);
            String scheme = uri.getScheme();
            if (scheme == null || !(scheme.equalsIgnoreCase("http") || scheme.equalsIgnoreCase("https")) || uri.getHost() == null) {
                throw new IllegalArgumentException("not an absolute http(s) url: " + longUrl);
            }
        } catch (URISyntaxException e) {
            throw new IllegalArgumentException("not a valid url: " + longUrl, e);
        }
        return trimmed;
    }
}
```

Three things to notice:

- **`normalise` decides what "valid" means.** In an interview, say your rule out loud and write it
  down before you code it. The rule here: an absolute `http` or `https` URL with a host.
  `new URI(...)` throws on text that is not a URI at all (`"not a url"` has spaces). A URI can still
  parse and be useless: `amigoscode.com` has no scheme, `ftp://...` has the wrong one,
  `https:///no-host` has no host. Each check catches one of those. The scheme check ignores case,
  because `HTTPS://` is the same scheme as `https://`.
- **`expand` never throws.** An unknown code is `Optional.empty()`. So are `null` and blank codes.
  `ConcurrentHashMap.get(null)` would throw a `NullPointerException`, so the null check is not
  optional.
- **The map is a `ConcurrentHashMap` from the start.** Task 4 shows what a plain `HashMap` does
  under 20 threads.

### Step 3: the tests

Replace the whole of `UrlShortenerTest.java` with:

```java
package com.amigoscode.shortener;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UrlShortenerTest {

    @Nested
    class Story1ShortenAndExpand {

        @Test
        void expandsWhatItShortened() {
            UrlShortener s = new UrlShortener();
            String code = s.shorten("https://amigoscode.com/courses");
            assertThat(code).isNotBlank();
            assertThat(s.expand(code)).contains("https://amigoscode.com/courses");
        }

        @Test
        void unknownCodeIsEmpty() {
            assertThat(new UrlShortener().expand("nope")).isEmpty();
            assertThat(new UrlShortener().expand(null)).isEmpty();
        }

        @Test
        void differentUrlsGetDifferentCodes() {
            UrlShortener s = new UrlShortener();
            assertThat(s.shorten("https://a.com")).isNotEqualTo(s.shorten("https://b.com"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   ", "not a url", "ftp://files.example.com", "amigoscode.com", "http://",
                                "https:///no-host", "mailto:someone@example.com"})
        void rejectsInvalidInput(String input) {
            assertThatThrownBy(() -> new UrlShortener().shorten(input)).isInstanceOf(IllegalArgumentException.class);
        }

        /** Schemes are case-insensitive (RFC 3986): HTTPS://... is an https URL. */
        @Test
        void acceptsTheSchemeInAnyCase() {
            UrlShortener s = new UrlShortener();
            String code = s.shorten("HTTPS://amigoscode.com/courses");
            assertThat(s.expand(code)).contains("HTTPS://amigoscode.com/courses");
        }

        @Test
        void rejectsNull() {
            assertThatThrownBy(() -> new UrlShortener().shorten(null)).isInstanceOf(IllegalArgumentException.class);
        }
    }
}
```

The starter test `projectIsWiredUp` is gone: every test now builds a `UrlShortener` anyway. The
`@ParameterizedTest` runs `rejectsInvalidInput` once per string in the list: 8 tests from one method.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.604 s -- in com.amigoscode.shortener.UrlShortenerTest$Story1ShortenAndExpand
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.703 s -- in com.amigoscode.shortener.UrlShortenerTest
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

13 tests: 8 invalid inputs and 5 other tests. (The `0` line is the outer `UrlShortenerTest` class
itself: its tests are all in the nested classes.)

### Break it on purpose (2 min)

Is every check in `normalise` really needed? Delete ` || uri.getHost() == null` from the `if` and
run the tests again:

```
[ERROR] Failures: 
[ERROR]   UrlShortenerTest$Story1ShortenAndExpand.rejectsInvalidInput:40 
Expecting code to raise a throwable.
[ERROR] Tests run: 13, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

The failing run is `rejectsInvalidInput(String)[7]`: the 7th string, `https:///no-host`. It has a
scheme and it parses, so without the host check it would get a code. Every check needs a test that
fails without it. Otherwise you cannot tell a useful line from a useless one.

**Put the host check back** before you go on.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.107 s -- in com.amigoscode.shortener.Task1ShortenAndExpandCheck
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Agree what "valid" means, write it down, then test each part of the rule.
- Return `Optional.empty()` for "not found". Throw only for input that is wrong.

---

## Task 2: Idempotent (10 min)

**The idea:** shortening the same URL twice must return the same code. So you need a second map,
from URL to code, and you must check it before you make a new code.

### Step 1: the tests first

Add to `UrlShortenerTest`, after the `Story1ShortenAndExpand` class:

```java
    @Nested
    class Story2Idempotent {

        @Test
        void sameUrlSameCode() {
            UrlShortener s = new UrlShortener();
            assertThat(s.shorten("https://amigoscode.com")).isEqualTo(s.shorten("https://amigoscode.com"));
        }

        @Test
        void surroundingWhitespaceDoesNotCreateASecondCode() {
            UrlShortener s = new UrlShortener();
            assertThat(s.shorten("https://amigoscode.com")).isEqualTo(s.shorten("  https://amigoscode.com "));
        }
    }
```

### Run it

```bash
./mvnw test
```

```
[ERROR] Failures: 
[ERROR]   UrlShortenerTest$Story2Idempotent.sameUrlSameCode:63 
expected: "2"
 but was: "1"
[ERROR]   UrlShortenerTest$Story2Idempotent.surroundingWhitespaceDoesNotCreateASecondCode:69 
expected: "2"
 but was: "1"
[ERROR] Tests run: 15, Failures: 2, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

Red, as expected. The same URL got code `1`, then code `2`. Note the order in the message: AssertJ
calls the value you check "actual" and the one in `isEqualTo` "expected". Here the first call is
the actual (`"1"`) and the second is the expected (`"2"`).

### Step 2: remember each URL's code

In `UrlShortener`, add this field above `urlByCode`:

```java
    private final Map<String, String> codeByUrl = new ConcurrentHashMap<>();
```

Then replace `shorten` with:

```java
    public String shorten(String longUrl) {
        String url = normalise(longUrl);
        return codeByUrl.computeIfAbsent(url, u -> {
            String code = generator.next();
            urlByCode.put(code, u);
            return code;
        });
    }
```

`computeIfAbsent(url, function)` means: "if `url` already has a code, give it to me. If not, run
the function, store what it returns, and give me that." The function only runs for a URL the map
has not seen. The reverse map, `urlByCode`, is written inside the same function, so the two maps
are always updated together.

`normalise` already returns the trimmed URL, so `" https://amigoscode.com "` and
`"https://amigoscode.com"` are the same key.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.130 s -- in com.amigoscode.shortener.UrlShortenerTest$Story2Idempotent
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.188 s -- in com.amigoscode.shortener.UrlShortenerTest$Story1ShortenAndExpand
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.353 s -- in com.amigoscode.shortener.UrlShortenerTest
[INFO] Tests run: 15, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Break it on purpose (2 min)

In `normalise`, change the last line from `return trimmed;` to `return longUrl;` and run the tests:

```
[ERROR] Failures: 
[ERROR]   UrlShortenerTest$Story2Idempotent.surroundingWhitespaceDoesNotCreateASecondCode:69 
expected: "2"
 but was: "1"
[ERROR] Tests run: 15, Failures: 1, Errors: 0, Skipped: 0
```

The URL is still checked after trimming, so it is still accepted. But the untrimmed text becomes
the map key, so `" https://amigoscode.com "` is a new URL and gets a second code. Whatever you use
as a key must be the normalised value. **Change it back to `return trimmed;`.**

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.057 s -- in com.amigoscode.shortener.Task2IdempotentCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Why not `get`, then `put`?

The first idea most people have is:

```java
String existing = codeByUrl.get(url);
if (existing != null) return existing;
// make a code, then codeByUrl.put(url, code)
```

With one thread, that works, and every test so far passes. With two threads, both can run `get`
before either runs `put`. Both see "no code yet" and both make one. `computeIfAbsent` on a
`ConcurrentHashMap` is **one atomic operation**: there is no gap between the check and the store.
Task 4 proves it.

---

## Task 3: Pluggable Code Generation (30 min)

**The idea:** a second strategy, random 8-character codes. Random codes can collide: two URLs can
be given the same code. The shortener must never let the second URL overwrite the first, so it
must claim a code only if it is free, and try again if it is not.

### Step 1: the random generator

Create `RandomCodeGenerator.java`:

```java
package com.amigoscode.shortener;

import java.security.SecureRandom;
import java.util.Objects;
import java.util.Random;

/** Random 8-character codes. Collisions are possible in theory; the shortener retries. */
public final class RandomCodeGenerator implements CodeGenerator {

    private static final String ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ";
    private final Random random;
    private final int length;

    public RandomCodeGenerator() {
        this(new SecureRandom(), 8);
    }

    public RandomCodeGenerator(Random random, int length) {
        if (length < 1) throw new IllegalArgumentException("length must be at least 1: " + length);
        this.random = Objects.requireNonNull(random, "random");
        this.length = length;
    }

    @Override
    public String next() {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return sb.toString();
    }
}
```

- The no-argument constructor is the real one: `SecureRandom`, 8 characters.
- The second constructor exists for tests. You pass a `Random` you control and a length. With
  length 1 there are only 62 possible codes, so collisions happen all the time.
- `SecureRandom` instead of `Random`: plain `Random` is predictable. If someone sees a few codes,
  they can work out the next ones.
- A length below 1 is rejected for the same reason as the negative counter: it can only make `""`.

### Step 2: the tests

At the top of `UrlShortenerTest.java`, add this import below `import org.junit.jupiter.api.Test;`:

```java
import org.junit.jupiter.api.Timeout;
```

and these below `import org.junit.jupiter.params.provider.ValueSource;`, after an empty line:

```java
import java.util.Iterator;
import java.util.List;
import java.util.Random;
import java.util.concurrent.TimeUnit;
```

Then add to `UrlShortenerTest`, after the `Story2Idempotent` class:

```java
    @Nested
    class Story3Strategies {

        @Test
        void base62EncodesLikeAnOdometer() {
            assertThat(Base62CounterGenerator.encode(0)).isEqualTo("0");
            assertThat(Base62CounterGenerator.encode(61)).isEqualTo("Z");
            assertThat(Base62CounterGenerator.encode(62)).isEqualTo("10");
            assertThat(Base62CounterGenerator.encode(3_521_614_606_207L)).isEqualTo("ZZZZZZZ"); // 62^7 - 1
        }

        @Test
        void counterStrategyProducesSequentialCodes() {
            UrlShortener s = new UrlShortener(new Base62CounterGenerator(100));
            assertThat(s.shorten("https://a.com")).isEqualTo("1C");
            assertThat(s.shorten("https://b.com")).isEqualTo("1D");
        }

        @Test
        void randomStrategyProducesEightCharacterCodes() {
            UrlShortener s = new UrlShortener(new RandomCodeGenerator());
            assertThat(s.shorten("https://a.com")).hasSize(8).matches("[0-9a-zA-Z]+");
        }

        /** nextInt(bound) always picks the last index, so the code shows the alphabet's size and last letter. */
        @Test
        void randomCodesDrawFromAll62Characters() {
            Random alwaysLast = new Random() {
                @Override
                public int nextInt(int bound) {
                    return bound - 1;
                }
            };
            assertThat(new RandomCodeGenerator(alwaysLast, 8).next()).isEqualTo("ZZZZZZZZ");
        }

        @Test
        void generatorsRejectSettingsThatCannotMakeACode() {
            assertThatThrownBy(() -> new Base62CounterGenerator(-1)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> new RandomCodeGenerator(new Random(), 0)).isInstanceOf(IllegalArgumentException.class);
        }

        /** Scripted collision: the second URL is offered "x" again, which is taken, so it gets "y". */
        @Test
        void aTakenCodeIsRetriedAndTheFirstOwnerKeepsIt() {
            Iterator<String> codes = List.of("x", "x", "y").iterator();
            UrlShortener s = new UrlShortener(codes::next);
            assertThat(s.shorten("https://a.com")).isEqualTo("x");
            assertThat(s.shorten("https://b.com")).isEqualTo("y");
            assertThat(s.expand("x")).contains("https://a.com");
            assertThat(s.expand("y")).contains("https://b.com");
        }

        /**
         * A generator that only returns taken codes must fail, not spin forever. The timeout runs the
         * test in a separate thread so that an endless loop fails the test instead of hanging the build.
         */
        @Test
        @Timeout(value = 5, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
        void retriesAreBounded() {
            UrlShortener s = new UrlShortener(() -> "x");
            s.shorten("https://a.com");
            assertThatThrownBy(() -> s.shorten("https://b.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no free code");
            assertThat(s.expand("x")).contains("https://a.com");
        }

        @Test
        void collidingRandomCodesAreRetriedNotOverwritten() {
            // One-character codes: only 62 exist, so 20 URLs collide often.
            UrlShortener s = new UrlShortener(new RandomCodeGenerator(new Random(42), 1));
            for (int i = 0; i < 20; i++) s.shorten("https://site" + i + ".com");
            for (int i = 0; i < 20; i++) {
                String code = s.shorten("https://site" + i + ".com");
                assertThat(s.expand(code)).contains("https://site" + i + ".com");
            }
        }
    }
```

What each test checks:

| Test | What it proves |
|---|---|
| `base62EncodesLikeAnOdometer` | `0`, `Z` (61), `10` (62), and 62^7 − 1 is `ZZZZZZZ`: the largest 7-character code |
| `counterStrategyProducesSequentialCodes` | 100 is `1C` (1 × 62 + 38, and character 38 is `C`), then `1D` |
| `randomStrategyProducesEightCharacterCodes` | The real generator: 8 characters, letters and digits only |
| `randomCodesDrawFromAll62Characters` | A fake `Random` that always picks the last index gives `ZZZZZZZZ`. If the code used `nextInt(10)`, it would give `99999999` |
| `generatorsRejectSettingsThatCannotMakeACode` | Negative start, zero length |
| `aTakenCodeIsRetriedAndTheFirstOwnerKeepsIt` | A scripted collision. The generator returns `x`, `x`, `y`. The second URL is offered `x`, which is taken, so it must ask again and get `y` |
| `retriesAreBounded` | A generator that only ever says `x`. The second URL can never get a free code, so `shorten` must give up with an exception |
| `collidingRandomCodesAreRetriedNotOverwritten` | Real random collisions: with seed 42, the 20 URLs hit 8 collisions |

`codes::next` turns an `Iterator` into a `CodeGenerator`: both have a `next()` that returns a
`String`. If `shorten` asked for a fourth code, the iterator would throw, and the test would fail.

### Run it

```bash
./mvnw test
```

```
[ERROR] Failures: 
[ERROR]   UrlShortenerTest$Story3Strategies.aTakenCodeIsRetriedAndTheFirstOwnerKeepsIt:127 
expected: "y"
 but was: "x"
[ERROR]   UrlShortenerTest$Story3Strategies.collidingRandomCodesAreRetriedNotOverwritten:154 
Expecting actual:
  Optional[https://site10.com]
to contain:
  "https://site2.com"
but did not.
[ERROR]   UrlShortenerTest$Story3Strategies.retriesAreBounded:141 
Expecting code to raise a throwable.
[ERROR] Tests run: 23, Failures: 3, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

Five of the new tests pass already: the generators work. The three that fail are all the same bug.
`urlByCode.put(code, u)` **overwrites**. Site 2 and site 10 were given the same one-character code.
Site 10 came second and replaced site 2, so site 2's short link now opens site 10. In production,
that sends someone's customers to a stranger's page, and nothing logs an error.

### Step 3: claim the code, retry, give up eventually

In `UrlShortener`, add this constant above the `generator` field:

```java
    /** A generator that only returns taken codes would otherwise spin forever inside computeIfAbsent. */
    static final int MAX_ATTEMPTS = 100;
```

Then replace `shorten` with:

```java
    public String shorten(String longUrl) {
        String url = normalise(longUrl);
        return codeByUrl.computeIfAbsent(url, u -> {
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                String code = generator.next();
                if (urlByCode.putIfAbsent(code, u) == null) { // claim the code atomically
                    return code;
                }
                // a random generator collided; try again
            }
            throw new IllegalStateException("no free code after " + MAX_ATTEMPTS + " attempts");
        });
    }
```

- `putIfAbsent(code, u)` stores the mapping **only if the code is free**, and returns `null` when it
  did. If the code was taken, it returns the URL that already owns it and changes nothing. Check
  and store happen in one atomic step, which matters in Task 4.
- On a collision the loop asks the generator again. With 8 random characters there are 62^8 (about
  218 trillion) codes, so a retry is rare and a second retry is rarer still.
- The loop is bounded. If the code space is full, or a generator is broken, `while (true)` would spin
  forever **inside** `computeIfAbsent`. That also blocks every other thread that wants the same part
  of the map. An exception is better than a frozen server.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.349 s -- in com.amigoscode.shortener.UrlShortenerTest$Story3Strategies
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.003 s -- in com.amigoscode.shortener.UrlShortenerTest$Story2Idempotent
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.185 s -- in com.amigoscode.shortener.UrlShortenerTest$Story1ShortenAndExpand
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.552 s -- in com.amigoscode.shortener.UrlShortenerTest
[INFO] Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Break it on purpose (3 min)

Remove the limit. In the `for` line, change `attempt <= MAX_ATTEMPTS` to `attempt > 0`, so the loop
only stops when `int` overflows, about 2 billion tries later. Run the tests:

```
[ERROR] Tests run: 8, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 5.431 s <<< FAILURE! -- in com.amigoscode.shortener.UrlShortenerTest$Story3Strategies
java.util.concurrent.TimeoutException: retriesAreBounded() timed out after 5 seconds
[ERROR]   UrlShortenerTest$Story3Strategies.retriesAreBounded » Timeout retriesAreBounded() timed out after 5 seconds
[ERROR] Tests run: 23, Failures: 0, Errors: 1, Skipped: 0
[INFO] BUILD FAILURE
```

The test fails after 5 seconds instead of hanging your build. That is what
`threadMode = SEPARATE_THREAD` is for. With the default mode, JUnit interrupts the test thread at
the timeout, but a busy loop never checks for interrupts, so the build would hang. In a separate
thread, JUnit stops waiting and reports the timeout. **Change it back to `attempt <= MAX_ATTEMPTS`.**

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.106 s -- in com.amigoscode.shortener.Task3PluggableCodeGenerationCheck
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Counter or random?

Ask the interviewer: "Do codes need to be unguessable?" That decides it.

| | Base62 counter | Random |
|---|---|---|
| Unique | By construction, on one machine | Only after a check, with retries |
| Length | Grows slowly: 7 characters last for 3.5 trillion links | Fixed: 8 characters |
| Guessable | Yes. `1C` is followed by `1D`, so anyone can list every link | No, with `SecureRandom` |
| Several servers | Needs coordination (see the questions below) | Works, but the collision check must be in one shared place, such as a unique key in the database |

---

## Task 4: Many Threads (25 min)

**The idea:** nothing new to write in `shorten`. This task proves that the code from Tasks 2 and 3
is safe under real threads, and shows what the usual wrong versions do.

### Step 1: the tests

Create `UrlShortenerConcurrencyTest.java`:

```java
package com.amigoscode.shortener;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

import static org.assertj.core.api.Assertions.assertThat;

/** Story 4. */
class UrlShortenerConcurrencyTest {

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void twentyThreadsShorteningTheSameUrlCreateExactlyOneCode() throws Exception {
        AtomicInteger generated = new AtomicInteger();
        // A real generator can be slow (a database sequence, an id service). 20 ms here makes the
        // gap in a get-then-put version wide enough that this test catches it every time.
        CodeGenerator slowCounting = () -> {
            int n = generated.incrementAndGet();
            LockSupport.parkNanos(TimeUnit.MILLISECONDS.toNanos(20));
            return "c" + n;
        };
        UrlShortener s = new UrlShortener(slowCounting);

        ExecutorService pool = Executors.newFixedThreadPool(20);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 20; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return s.shorten("https://amigoscode.com/java");
            }));
        }
        start.countDown();
        Set<String> codes = new HashSet<>();
        for (Future<String> r : results) codes.add(r.get());
        pool.shutdown();

        assertThat(codes).hasSize(1);
        assertThat(generated.get()).isEqualTo(1);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void manyThreadsManyUrlsStayConsistent() throws Exception {
        UrlShortener s = new UrlShortener();
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> tasks = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            tasks.add(pool.submit(() -> {
                for (int i = 0; i < 2_000; i++) {
                    String url = "https://example.com/" + (i % 500);
                    String code = s.shorten(url);
                    assertThat(s.expand(code)).contains(url);
                }
                return null;
            }));
        }
        for (Future<?> task : tasks) task.get();
        pool.shutdown();
    }

    /**
     * Half the time the generator offers the newest code again, so two threads with different
     * URLs keep racing for the same code. putIfAbsent lets exactly one of them claim it; the
     * other retries. The coin flip stops one thread from always being the one that loses.
     */
    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void differentUrlsRacingForTheSameCodeNeverShareIt() throws Exception {
        AtomicLong newest = new AtomicLong();
        CodeGenerator oftenRepeats = () ->
            "c" + (ThreadLocalRandom.current().nextBoolean() ? newest.get() : newest.incrementAndGet());
        UrlShortener s = new UrlShortener(oftenRepeats);
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<List<String>>> results = new ArrayList<>();
        for (int t = 0; t < 8; t++) {
            int thread = t;
            results.add(pool.submit(() -> {
                start.await();
                List<String> codes = new ArrayList<>();
                for (int i = 0; i < 2_000; i++) codes.add(s.shorten("https://example.com/" + thread + "/" + i));
                return codes;
            }));
        }
        start.countDown();
        Set<String> distinct = new HashSet<>();
        for (int t = 0; t < 8; t++) {
            List<String> codes = results.get(t).get();
            for (int i = 0; i < codes.size(); i++) {
                assertThat(s.expand(codes.get(i))).contains("https://example.com/" + t + "/" + i);
                distinct.add(codes.get(i));
            }
        }
        pool.shutdown();
        assertThat(distinct).hasSize(8 * 2_000);
    }
}
```

- **One URL, 20 threads.** A `CountDownLatch` holds all 20 threads at the start line, then lets them
  go at once. The generator sleeps 20 ms, like a real one that asks a database for the next id. The
  test then checks that all 20 threads got **one** code, and that the generator ran **once**.
- **Many URLs, 8 threads.** 8 threads shorten the same 500 URLs over and over and check
  `expand(shorten(u)) == u` every time. The `assertThat` runs inside the pool thread. If it fails,
  `task.get()` throws, and so the test fails.
- **Different URLs, same code.** Half the time the generator offers the newest code again, so two
  threads with different URLs often try to claim the same code at the same moment. At the end,
  16,000 URLs must have 16,000 different codes, and each code must open its own URL. The coin flip
  matters. If the generator always offered each code exactly twice, one thread could keep getting
  the second copy, lose 100 times in a row and hit the retry limit. On a busy machine we saw that
  in about 1 run in 12: a flaky test, which is worse than no test.

### Step 2: write the answer down

Add this comment directly above `public final class UrlShortener {`:

```java
/**
 * Two maps, one atomic operation.
 *
 * <p>{@code codeByUrl.computeIfAbsent(url, ...)} is the whole concurrency story: twenty threads
 * shortening the same URL enter it together, exactly one runs the mapping function, and the
 * rest receive its result. A {@code get} followed by a {@code put} would let all twenty
 * create a code. The reverse map is written inside the same function so it can never lag.
 */
```

It is the answer to the interview question. Write it in your own words if you prefer.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 8, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.210 s -- in com.amigoscode.shortener.UrlShortenerTest$Story3Strategies
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.004 s -- in com.amigoscode.shortener.UrlShortenerTest$Story2Idempotent
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.151 s -- in com.amigoscode.shortener.UrlShortenerTest$Story1ShortenAndExpand
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.377 s -- in com.amigoscode.shortener.UrlShortenerTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.264 s -- in com.amigoscode.shortener.UrlShortenerConcurrencyTest
[INFO] Tests run: 26, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

26 tests, the same as `git checkout solutions/url-shortener`. Your code is now the solution.

Green on the first try, because Tasks 2 and 3 already used the right tools. To see what these tests
catch, break the code three ways. Each takes a minute. Run only the concurrency tests while you do:

```bash
./mvnw test -Dtest=UrlShortenerConcurrencyTest
```

### Break it 1: `get`, then `put`

Replace `shorten` with the version from the end of Task 2, with the retry loop kept so that only one
thing changes:

```java
    public String shorten(String longUrl) {
        String url = normalise(longUrl);
        String existing = codeByUrl.get(url);              // check...
        if (existing != null) return existing;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            String code = generator.next();
            if (urlByCode.putIfAbsent(code, url) == null) {
                codeByUrl.put(url, code);                   // ...then act
                return code;
            }
        }
        throw new IllegalStateException("no free code after " + MAX_ATTEMPTS + " attempts");
    }
```

```
[ERROR] Failures: 
[ERROR]   UrlShortenerConcurrencyTest.twentyThreadsShorteningTheSameUrlCreateExactlyOneCode:52 
Expected size: 1 but was: 20 in:
["c20",
    "c11",
    "c10",
    "c13",
    "c12",
    "c15",
    "c14",
    "c17",
    "c16",
    "c19",
    "c18",
    "c1",
    "c2",
    "c3",
    "c4",
    "c5",
    "c6",
    "c7",
    "c8",
    "c9"]
[ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0
```

One URL, **20 codes**. All 20 threads ran `get` while the first one was still waiting 20 ms for its
code, so all 20 saw "no code yet". This is a **check-then-act** race. All of Task 1's and Task 2's
tests still pass with this version. Only a test with real threads catches it.

Why the slow generator? Without it, the gap between `get` and `put` is a few microseconds, and the
threads only sometimes fall into it. Before the 20 ms sleep was added, this test caught the bug in
6 runs out of 10. A test that catches a bug only sometimes will pass on the day it matters. With
the sleep it caught it in every run.

**Put `shorten` back** (the version from Task 3, Step 3).

### Break it 2: `HashMap`

In `UrlShortener`, change both `new ConcurrentHashMap<>()` to `new HashMap<>()` and add
`import java.util.HashMap;`:

```
[ERROR] Errors: 
[ERROR]   UrlShortenerConcurrencyTest.differentUrlsRacingForTheSameCodeNeverShareIt:103 » Execution java.util.ConcurrentModificationException
[ERROR]   UrlShortenerConcurrencyTest.manyThreadsManyUrlsStayConsistent:72 » Execution java.util.ConcurrentModificationException
[ERROR]   UrlShortenerConcurrencyTest.twentyThreadsShorteningTheSameUrlCreateExactlyOneCode:49 » Execution java.util.ConcurrentModificationException
[ERROR] Tests run: 3, Failures: 0, Errors: 3, Skipped: 0
```

`HashMap.computeIfAbsent` is **not** atomic. It is not even safe: here it noticed that another
thread changed the map while it was working, and threw. You were lucky. In other runs the map is
silently corrupted instead: `expand` returns the wrong URL, or nothing. This is the "watch for
`HashMap`" tip in `INTERVIEW_TASKS.md`. **Change both back to `ConcurrentHashMap`** and remove the
import.

### Break it 3: `containsKey`, then `put`

In `shorten`, replace the `putIfAbsent` check:

```java
                if (urlByCode.putIfAbsent(code, u) == null) { // claim the code atomically
                    return code;
                }
```

with a check-then-act version:

```java
                if (!urlByCode.containsKey(code)) {   // check...
                    urlByCode.put(code, u);           // ...then act
                    return code;
                }
```

```
[ERROR] Failures: 
[ERROR]   UrlShortenerConcurrencyTest.differentUrlsRacingForTheSameCodeNeverShareIt:105 
Expecting actual:
  Optional[https://example.com/2/38]
to contain:
  "https://example.com/0/27"
but did not.
[ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0
```

`computeIfAbsent` protects one URL. It does **not** protect a code that two *different* URLs want.
Here two threads were offered the same code. Both saw it was free and both stored it, so the second
URL took the first one's code. The URLs in the message will differ on your machine; it failed in
every run we tried. Before this test was added, this exact bug passed every test. **Put the `putIfAbsent`
version back**, and run `./mvnw test` once more: 26 tests, all green.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.186 s -- in com.amigoscode.shortener.Task4ManyThreadsCheck
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- **Check-then-act** (`get` then `put`, `containsKey` then `put`) is a race whenever two threads can
  reach the same key. Use the map operation that checks and writes in one step: `computeIfAbsent`,
  `putIfAbsent`, `merge`, `compute`.
- Two maps need two guarantees. `computeIfAbsent` on `codeByUrl` gives one code per URL.
  `putIfAbsent` on `urlByCode` gives one URL per code.
- Make concurrency tests **reliable**: start all threads together with a latch, and widen the window
  (a slow generator) so the bug shows every time, not one run in three.
- A `ConcurrentHashMap` does not make the code around it thread-safe. Only each single call on it is
  atomic.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). Say the answers out loud
until they come without notes.

**Why base62? How many URLs fit in 7 characters?**
Base62 uses only digits and letters, so a code can go into any URL without escaping. Base64 would
add `+` and `/`, which have meanings in URLs. 7 characters give 62^7 = 3,521,614,606,208 codes,
about 3.5 trillion (`base62EncodesLikeAnOdometer` checks that the last one is `ZZZZZZZ`). At 1,000
new links a second, that lasts over 100 years. 8 random characters give 62^8, about 218 trillion,
which keeps random collisions rare.

**What happens to the counter strategy on two servers?**
Each server has its own `AtomicLong`, starting at 1. Both hand out `1`, `2`, `3`..., so two
different URLs get the same code. Three fixes:
- A **database sequence**: one shared counter. To avoid a database call per link, each server
  reserves a block at a time (for example, 1,000 ids).
- **Id ranges**: a coordinator (a database table, ZooKeeper) gives server A the ids 1 to 1,000,000,
  server B the next million, and so on. A server asks for a new range when it runs out.
- A **Snowflake-style id**: time + server number + a per-server counter. No coordination, but the
  ids are longer, so the codes are too.

Or use random codes and let a unique key in the database reject a collision, then retry: the same
`putIfAbsent` idea, one level down.

**Where does this live in production, and what is the cache?**
The two maps become one table: `code` as the primary key, `long_url`, `created_at`. A unique index
on the URL (or on a hash of it, because URLs can be very long) makes `shorten` idempotent across
servers. An insert that breaks that index means "someone else just shortened it": read their code
and return it. That is `computeIfAbsent` again, enforced by the database.

Reads far outnumber writes: a link is created once and opened many times. So put a cache such as
Redis in front of `code -> url`. A mapping never changes once it is made, so the cache can never be
stale, and entries can live a long time. Cache unknown codes too, for a short time, so that bots
trying random codes do not all reach the database. For the redirect itself, `301` (permanent) lets
browsers cache it, which means less load but you no longer see every click. `302` sends every click
through you, so you can count them.

---

## Going Further

The same ideas with Spring Boot and a real database:

- [Thread safety](../concepts/junior-mid/06-thread-safety/): shared state in a singleton bean, and
  check-then-act races like the ones in Task 4
- [Idempotency](../concepts/junior-mid/08-idempotency/): "same request, same result" for payments,
  with the key stored in the database
- [Constraints and races](../concepts/junior-mid/10-constraints-and-races/): a unique constraint as
  the database's `putIfAbsent`
- [Caching with Redis](../concepts/junior-mid/12-caching-with-redis/): the cache in front of
  `expand`, and what goes wrong with it
