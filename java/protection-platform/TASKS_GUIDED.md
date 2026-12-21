# Guided Tasks — Protection Platform

The same tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), milestone by milestone: what to do,
the code, the test, and why. Each milestone ends green, with a commit. Work in `quote-service/` only.

Read the story in `INTERVIEW_TASKS.md` first, then the matching section here. Guided, the whole
thing takes about two hours.

---

## Task 0: Orientation

```bash
./gradlew build                     # green: 2 tests in quote-service run, 1 is skipped
./gradlew :rules-engine:bootRun     # terminal 1
./gradlew :quote-service:bootRun    # terminal 2
```

Send the second request in [`requests.http`](requests.http) (born 22 December 1996) and note
Northwind's price. Then follow one request through the code:

```
QuoteController.quote          POST /quotes, works out each price
  └─ QuoteService.decide        works out the age, asks each insurer in turn
       └─ RulesEngineClient     POST /decisions on the rules engine
```

Problems worth saying out loud (don't fix them yet, no story asks you to):

| Where | Problem | Why it matters |
|---|---|---|
| `QuoteController` | The price is worked out here, with a `double` | Rules in a technical class; `double` can't hold pennies exactly |
| `QuoteService` | Depends on the concrete `RulesEngineClient` | Can't be tested without HTTP or mocking a class |
| `QuoteService` | `LocalDate.now()` | Date logic can't be tested on a chosen day |
| `QuoteServiceTest` | No assertions | It can never fail, so it proves nothing |
| `QuoteControllerTest` | `@Disabled`, needs the real engine | Nobody runs it, so it proves nothing either |

---

## Task 1: The Wrong Age

### Milestone 1: reproduce it

Born 22 December 1996, asked on 21 December 2026: 29. The code says 30. Write that down as a test,
in the domain, where the rule lives:

```java
// ApplicantTest
private static final LocalDate TODAY = LocalDate.of(2026, 12, 21);

@Test
void theDayBeforeTheBirthdayIsStillTheYoungerAge() {
    assertThat(bornOn(LocalDate.of(1996, 12, 22)).ageOn(TODAY)).isEqualTo(29);
}
```

Run it: **red**, `expected: 29 but was: 30`. Commit the failing test (`git commit -m "Reproduce
wrong age before the birthday"`), or keep it uncommitted for one minute: either way, the test came
first.

**Why the old test passed:** it only checked a date after the birthday (15 March, asked in June),
where subtracting the years happens to be right.

### Milestone 2: fix the root cause

```java
public int ageOn(LocalDate date) {
    return Period.between(dateOfBirth, date).getYears();
}
```

Green. Commit: `Count age in whole years, not calendar years`.

### Milestone 3: pin the edges

```java
@Test void onTheBirthdayTheAgeGoesUp()         { ... 1996-12-21 → 30 }
@Test void afterTheBirthdayTheAgeStaysUp()      { ... 1996-03-15 → 30 }
@Test void aLeapDayBirthdayCountsFromTheFirstOfMarchInOtherYears() {
    Applicant leapling = bornOn(LocalDate.of(2000, 2, 29));
    assertThat(leapling.ageOn(LocalDate.of(2026, 2, 28))).isEqualTo(25);
    assertThat(leapling.ageOn(LocalDate.of(2026, 3, 1))).isEqualTo(26);
}
```

Commit. Then `./gradlew :quote-service:test -Pcheck=1`.

### Milestone 4 (optional): a clock

`QuoteService` asks `LocalDate.now()`. Give it a `Clock` instead, so a test can fix the day:

```java
@Bean Clock clock() { return Clock.systemDefaultZone(); }      // QuoteServiceApplication

int age = application.applicant().ageOn(LocalDate.now(clock)); // QuoteService
```

Say it out loud if you skip it: "I'd inject a Clock next, but the bug is fixed and tested where it
lives, so I'm moving on." That is a pragmatic call, not a gap.

---

## Task 2: Compare the Quotes

### Milestone 1: the price belongs to the decision

Writing a test for the price is how you find the second bug. Move the rule into `Decision` and test
it with the numbers from the acceptance criteria:

```java
// DecisionTest
@Test void theLoadingIsAPercentageOnTop()       { decision(ACCEPT, 50, "20.00")  → 30.00 }
@Test void loadingsOverOneHundredPercentWork()  { decision(ACCEPT, 125, "18.00") → 40.50 }
@Test void thePriceIsRoundedHalfUpToThePenny() { decision(ACCEPT, 25, "12.50")  → 15.63 }
```

The old formula `1 + loadingPercent / 100` divides two `int`s: 25 / 100 is 0, 125 / 100 is 1. So a
25% loading added nothing and 125% added 100%. In `BigDecimal`:

```java
public BigDecimal monthlyPremium() {
    if (!hasPrice()) {
        throw new IllegalStateException(insurer.id() + " " + outcome + " has no price");
    }
    return standardMonthlyPremium
            .multiply(BigDecimal.valueOf(100L + loadingPercent))
            .divide(HUNDRED, 2, RoundingMode.HALF_UP);
}

public boolean hasPrice() { return outcome == Outcome.ACCEPT; }
```

Use `isEqualByComparingTo` in tests: `new BigDecimal("30.0").equals(new BigDecimal("30.00"))` is
`false`, because `equals` compares the scale too.

### Milestone 2: the comparison is a domain object

```java
public record QuoteComparison(List<Decision> quotes, List<Decision> noQuote) {

    public static QuoteComparison of(List<Decision> decisions) {
        List<Decision> quotes = decisions.stream()
                .filter(Decision::hasPrice)
                .sorted(Comparator.comparing(Decision::monthlyPremium))
                .toList();
        List<Decision> noQuote = decisions.stream()
                .filter(decision -> !decision.hasPrice())
                .toList();
        return new QuoteComparison(quotes, noQuote);
    }
}
```

Test it with plain `Decision`s, no Spring, no HTTP: cheapest first **after** the loading (10.00
+ 100% is dearer than 15.00), declined and postponed go to `noQuote`. These tests run in
milliseconds and say exactly what the adviser sees.

### Milestone 3: wire it, keep the controller thin

The service returns the comparison; the controller only turns it into JSON:

```java
@PostMapping("/quotes")
ComparisonResponse quote(@RequestBody Application application) {
    return ComparisonResponse.from(quoteService.compare(application));
}
```

`ComparisonResponse` is two small records (`Quote`, `NoQuote`) and a `from` method: formatting, no
rules. Delete `QuoteResponse`. One HTTP-level test checks the JSON shape; the rules are already
covered by the domain tests, so don't repeat them here.

To test over HTTP without the real engine, put a fake in front of it (see Task 3, milestone 1); if
you haven't got there yet, `@MockitoBean RulesEngineClient` is acceptable for now.

### Milestone 4: the twist

"Referred isn't a no: show it after the firm prices, at the standard price, with
`needsMedicalEvidence: true`." With the rules in one place, it's small:

```java
// Decision
public boolean hasPrice() { return outcome == Outcome.ACCEPT || outcome == Outcome.REFER; }
public boolean needsMedicalEvidence() { return outcome == Outcome.REFER; }
// in monthlyPremium(): if (outcome == Outcome.REFER) return standardMonthlyPremium;

// QuoteComparison
Comparator.comparing(Decision::needsMedicalEvidence)   // false sorts before true
          .thenComparing(Decision::monthlyPremium)
```

Add `needsMedicalEvidence` to the `Quote` JSON. New tests: a referral that is cheaper than a firm
price still comes after it. Commit, then `-Pcheck=2`.

Point it out when you're done: *"The requirement changed and only the comparison changed."* That
sentence is the separation of concerns the round is grading.

---

## Task 3: An Insurer Is Down

### Milestone 1: a port, so the test doesn't need HTTP

```java
// domain/UnderwritingEngine.java
public interface UnderwritingEngine {
    /** @throws UnderwritingUnavailableException when no decision could be had from that insurer */
    Decision decide(Insurer insurer, Application application, int age);
}
```

`RulesEngineClient implements UnderwritingEngine`; `QuoteService` takes an `UnderwritingEngine`.
Behaviour is unchanged, still green: commit. You introduced the interface because the next test
needs it, which is the right reason.

### Milestone 2: a fake and a red test

A hand-written fake is shorter and clearer than Mockito stubbing for this:

```java
public class FakeUnderwritingEngine implements UnderwritingEngine {
    private final Map<String, Decision> decisions = new HashMap<>();
    private final Set<String> down = new HashSet<>();
    public final List<Integer> agesAsked = new ArrayList<>();

    public FakeUnderwritingEngine isDown(String insurerId) { down.add(insurerId); return this; }

    @Override
    public Decision decide(Insurer insurer, Application application, int age) {
        agesAsked.add(age);
        if (down.contains(insurer.id())) {
            throw new UnderwritingUnavailableException(insurer.id() + " is down", null);
        }
        return decisions.getOrDefault(insurer.id(),
                new Decision(insurer, Outcome.ACCEPT, 0, new BigDecimal("10.00"), List.of()));
    }
}
```

```java
@Test
void anInsurerThatIsDownIsUnavailableAndTheOthersAreStillQuoted() {
    engine.isDown("summit");
    QuoteComparison comparison = service.compare(anApplication());
    // northwind quoted; summit in noQuote with UNAVAILABLE
}
```

Red: the exception escapes. (While you're here, replace the old assertion-free `QuoteServiceTest`
with these; `agesAsked` also lets you test Task 1's age through the service.)

### Milestone 3: stop HTTP at the adapter, decide in the service

The adapter translates any HTTP failure into the domain's exception:

```java
try {
    response = restClient.post().uri("/decisions").body(request).retrieve().body(DecisionResponse.class);
} catch (RestClientException e) {
    throw new UnderwritingUnavailableException("rules engine call for " + insurer.id() + " failed", e);
}
```

The service catches it **per insurer**, so one failure costs one insurer:

```java
private Decision decide(Insurer insurer, Application application, int age) {
    try {
        return underwritingEngine.decide(insurer, application, age);
    } catch (UnderwritingUnavailableException e) {
        log.warn("No decision from {}: {}", insurer.id(), e.getMessage());
        return Decision.unavailable(insurer);
    }
}
```

`Outcome.UNAVAILABLE` is new, with a comment: it is our answer, not the insurer's.
`Decision.unavailable` carries a reason the adviser can read. Green; commit; `-Pcheck=3`.

### Milestone 4 (optional): the adapter test and a timeout

`MockRestServiceServer` comes with `spring-boot-starter-test`, so it is no new library:

```java
RestClient.Builder builder = RestClient.builder();
MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
RulesEngineClient client = new RulesEngineClient(builder, "http://rules-engine");

server.expect(requestTo("http://rules-engine/decisions")).andRespond(withServiceUnavailable());
assertThatThrownBy(() -> client.decide(NORTHWIND, APPLICATION, 36))
        .isInstanceOf(UnderwritingUnavailableException.class);
```

A slow insurer is a down insurer too. Spring Boot sets timeouts on the `RestClient.Builder` it
gives you from configuration, with no code:

```yaml
spring:
  http:
    client:
      connect-timeout: 1s
      read-timeout: 2s
```

A timeout is a `ResourceAccessException`, which is a `RestClientException`, so milestone 3 already
handles it.

**Follow-up to think about:** the insurers are asked one after another. Four slow insurers is eight
seconds. Asking them in parallel makes it two.

---

## Task 4: Save and Continue Later

### Milestone 1: a repository port and an in-memory adapter

```java
public interface ApplicationRepository {               // domain
    UUID save(Application application);
    Optional<Application> findById(UUID id);
}

@Repository
class InMemoryApplicationRepository implements ApplicationRepository {   // persistence
    private final Map<UUID, Application> applications = new ConcurrentHashMap<>();
    ...
}
```

### Milestone 2: save and read back

```java
@PostMapping("/applications")
ResponseEntity<SavedApplication> save(@RequestBody Application application) {
    UUID id = applications.save(application);
    return ResponseEntity.created(URI.create("/applications/" + id)).body(SavedApplication.of(id, application));
}

@GetMapping("/applications/{id}")
SavedApplication find(@PathVariable UUID id) { return SavedApplication.of(id, load(id)); }
```

Test: `201`, `Location`, and that saving asked no insurer (`engine.agesAsked` is empty).

### Milestone 3: quote it later

```java
@PostMapping("/applications/{id}/quotes")
ComparisonResponse quote(@PathVariable UUID id) {
    return ComparisonResponse.from(quoteService.compare(load(id)));
}

private Application load(UUID id) {
    return applications.findById(id)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "No application " + id));
}
```

Everything from Tasks 1 to 3 is reused as is. `-Pcheck=4`, then `-Pcheck=all`.

**Before this could go live:** the saved application is a client's medical history, and the id is
the only thing protecting it. Authentication is out of scope for the round, but be ready to say
what you'd do: record the adviser who saved it, and check it on every read.

---

## Where It Ends Up

```
quote-service/src/main/java/com/amigoscode/protection/quotes/
├── domain/          Applicant, Application, Cover, Decision, QuoteComparison, Outcome, Insurer
│                    UnderwritingEngine, ApplicationRepository        (ports: interfaces)
│                    UnderwritingUnavailableException
├── QuoteService     asks the panel, turns failures into UNAVAILABLE   (no HTTP, no JSON)
├── rulesengine/     RulesEngineClient implements UnderwritingEngine   (HTTP stops here)
├── persistence/     InMemoryApplicationRepository                     (storage stops here)
└── web/             QuoteController, ApplicationController, ComparisonResponse (JSON only)
```

The domain imports nothing from Spring. Every rule an adviser could ask about (age, price, order,
who gets a quote) is tested without starting Spring; HTTP is tested once per endpoint.
