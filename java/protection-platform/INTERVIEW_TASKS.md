# Interview Tasks — Protection Platform

A 75-minute live round with two interviewers. The candidate shares their screen, uses their own IDE
and no AI assistant. Stories are given **one at a time**; the candidate does not see the next one
until the current one is done or time is called. Nobody is expected to finish all four.

**Candidate:** read only the **Story** and **Acceptance Criteria** of each task. The milestones are
folded away: try slicing the work yourself first, then open them to compare.

**Interviewers:** everything else in this file is for you.

Done with a task? `./gradlew :quote-service:test -Pcheck=1` (or `2`, `3`, `4`, `all`) runs the
official checks. See [What the checks expect](#what-the-checks-expect) at the end.

---

## Run Sheet (75 min)

| Time | What happens |
|---|---|
| 0–5 | Introductions. Set the rules: think out loud, ask anything, Google is fine, AI is not. Don't change `rules-engine/`, don't add libraries. |
| 5–15 | **Task 0**: orientation |
| 15–25 | **Task 1**: the wrong age |
| 25–45 | **Task 2**: the comparison (the twist lands at about minute 35) |
| 45–60 | **Task 3**: an insurer is down |
| 60–68 | **Task 4** if there is time, otherwise follow-up questions |
| 68–75 | Candidate's questions |

**Two roles.** One interviewer **drives**: gives the stories, watches the code. The other is the
**product owner**: answers business questions, and in Task 2 changes the requirement mid-task. Real
customer language from the product owner ("the adviser", "the client", "the panel") is part of the
test: does the candidate turn it into code without being handed method names?

**Pace yourselves on Task 2.** It is the heart of the round. If Task 1 runs long, give a hint rather
than let it eat Task 2.

---

## Task 0: Orientation (10 min)

**Story:** *Here is the Protection Platform's quote service. Get it building, then tell us how a
request flows through it.*

**What to do:**
1. Clone, `./gradlew build`, start both services, send one request
2. Walk the interviewers through `POST /quotes` from controller to rules engine and back

<details>
<summary><b>Interviewers: what good looks like</b></summary>

- Reads `README.md` first; runs the build before touching code
- Starts both services and sends a real request, rather than only reading
- Notices without prompting (any two is good for a junior):
  - the premium is worked out **in the controller**, with a `double`
  - `QuoteService` depends on the concrete `RulesEngineClient`, so it can't be tested without HTTP
    or Mockito
  - `QuoteServiceTest` has **no assertions**: it can never fail
  - `QuoteControllerTest` is `@Disabled` because it needs the real engine running
  - today's date comes from `LocalDate.now()`, so date logic is hard to test
- Does **not** start refactoring yet: notes the problems and asks what the priority is

Ask: *"If you could change one thing first, what would it be and why?"* Any reasoned answer is good;
"nothing until I have a story" is a great answer.

</details>

---

## Task 1: The Wrong Age (10 min)

**Story:** *An adviser phoned support: her client, born on 22 December 1996, was quoted today (21
December 2026) at the price for a 30-year-old. He is 29 until tomorrow, and the price jumps at 30.
Find out why, and fix it so it can't come back.*

**Acceptance Criteria:**
- Every insurer is asked about the applicant's age in whole years on today's date
- The age goes up **on** the birthday, not before
- A test reproduces the bug before the fix, and passes after it
- Born on 29 February: decide (and say) when the birthday counts in other years

<details>
<summary><b>Milestones (try slicing it yourself first)</b></summary>

1. Reproduce: a failing unit test on `Applicant.ageOn` for the day before the birthday. Commit.
2. Fix: `Period.between(dateOfBirth, date).getYears()`. Green. Commit.
3. Edge cases: on the birthday, the day after, a leap-day birthday. Commit.
4. Optional: take today from an injected `Clock` instead of `LocalDate.now()`, so the service can
   be tested on a fixed day.

</details>

<details>
<summary><b>Interviewers: notes</b></summary>

**The bug:** `ageOn` subtracts the years only: `date.getYear() - dateOfBirth.getYear()`.

**Clarifying questions and your answers:**
- "Today's date in which time zone?" → UK; the server's default zone is fine for now.
- "Leap-day birthdays?" → Most UK insurers count the birthday from 1 March in other years
  (`Period.between` does this).

**Strong:** writes the failing test *first*, at the domain level (`ApplicantTest`), not through
HTTP. Explains the root cause in one sentence. Fixes the existing weak test rather than only adding
one.

**Weak:** fixes by inspection with no test; tests through the controller; uses
`ChronoUnit.YEARS.between` without checking it (it is also correct, but can they say why?); adds a
date library.

**Hint if stuck after 5 min:** *"What does `ageOn` return for someone whose birthday is tomorrow?"*

</details>

---

## Task 2: Compare the Quotes (20 min)

**Story:** *Advisers say the list is hard to use: every insurer comes back in a fixed order, the
ones who said no show a price of 0, and they can't see why. Give them a comparison: the insurers who
will cover the client, cheapest first, and separately the insurers who won't, with their reasons.*

**Acceptance Criteria:**
- `POST /quotes` returns `{ "quotes": [...], "noQuote": [...] }`
- Each quote: `insurerId`, `insurerName`, `outcome`, `loadingPercent`, `monthlyPremium`, `reasons`
- `monthlyPremium` is the standard premium plus the loading, rounded half up to the penny
  (12.50 + 25% = 15.63; 18.00 + 125% = 40.50)
- `quotes` are cheapest first, by the price **after** the loading
- Declined and postponed insurers are in `noQuote` with `insurerId`, `insurerName`, `outcome` and
  `reasons`, and no price
- Money is never a `double`

> **The twist (product owner, about 10 minutes in):** *"Referred isn't a no. Advisers want to see
> referred insurers in the quotes, after all the firm prices, at the standard price, marked
> `needsMedicalEvidence: true`. Firm quotes are `needsMedicalEvidence: false`."*

<details>
<summary><b>Milestones (try slicing it yourself first)</b></summary>

1. Move the price into the domain: `Decision.monthlyPremium()` with `BigDecimal`, unit-tested
   (no loading, 50%, 125%, rounding). This finds the second bug. Commit.
2. The comparison as a domain object: `QuoteComparison.of(decisions)` splits and sorts, unit-tested
   without Spring or HTTP. Commit.
3. Wire it: the controller maps a `QuoteComparison` to the new JSON and does nothing else. One
   test over HTTP for the shape. Commit.
4. The twist: referred goes into `quotes`, after firm prices. Only the comparison and its test
   change. Commit.

</details>

<details>
<summary><b>Interviewers: notes</b></summary>

**The second bug**, found by testing the price: `1 + loadingPercent / 100` is integer division, so a
25% loading adds nothing and 125% adds 100%. Anyone who moves the formula as it is and tests it will
see it. Did they write the test that would catch it?

**Clarifying questions and your answers:**
- "Is this a breaking change for whoever calls `/quotes`?" → Yes, and it's fine: only our own
  front end calls it and it ships with this change. (A great question: give credit.)
- "Rounding?" → Half up, to the penny, on the final price.
- "Two insurers at the same price?" → Any order.
- "What about referred?" (before the twist) → "Treat it as a no for now." Then deliver the twist.

**Strong:**
- The sorting and splitting live in a plain Java class with unit tests; the controller only maps
- `BigDecimal` with an explicit scale and rounding mode; `compareTo`/`isEqualByComparingTo` in tests
- The twist is a two-line change in one place, and they point that out: that is the payoff of the
  design
- Tests are named after behaviour ("referrals come after firm prices"), not methods

**Weak:**
- Sorting and premium maths stay in the controller, tested only through HTTP
- `double` money, or `BigDecimal.equals` comparisons that fail on scale
- Builds a strategy pattern, a pricing engine or an interface per outcome before the first test
  (YAGNI: the company's own job ads say it)
- The twist forces changes in many files

**Hint if stuck:** *"Could you test the sorting without starting Spring?"*

</details>

---

## Task 3: An Insurer Is Down (15 min)

**Story:** *Yesterday Summit Protect's rules were offline for an hour and advisers got an error page
for every client: nobody got any quotes. One insurer being down must not stop advisers seeing the
others.*

**Acceptance Criteria:**
- If the rules engine call for an insurer fails (an error status or no answer), that insurer is in
  `noQuote` with outcome `UNAVAILABLE` and a reason the adviser can read
- The other insurers are still quoted; the response is `200`
- Every insurer down is still a `200` with an empty `quotes` list
- Prove it with a test that does not need the real rules engine running
- No new libraries

<details>
<summary><b>Milestones (try slicing it yourself first)</b></summary>

1. A port: an `UnderwritingEngine` interface in the domain that `QuoteService` depends on;
   `RulesEngineClient` implements it. Nothing else changes; still green. Commit.
2. A hand-written fake of that interface in the tests; a service test where one insurer is down.
   Red. Commit.
3. The adapter turns any HTTP failure into one domain exception (`UnderwritingUnavailableException`);
   the service catches it per insurer and records `UNAVAILABLE`. Green. Commit.
4. Optional: an adapter test with `MockRestServiceServer` (already in `spring-boot-starter-test`)
   for a `503`; a read timeout so a slow insurer counts as down.

</details>

<details>
<summary><b>Interviewers: notes</b></summary>

**The design question this task asks:** where does the HTTP failure stop? Good answer: in the
adapter. The domain should know "this insurer could not be asked", not `HttpServerErrorException`.

**Clarifying questions and your answers:**
- "What should the adviser see?" → "Summit Protect did not answer. Try again in a few minutes" is
  fine.
- "Should we retry?" → Not now; ask why they'd want to (and what retrying a slow insurer does to
  the adviser's wait).
- "What about an insurer that answers slowly?" → Great question. Two seconds is the most we'll wait.
  (`spring.http.client.read-timeout: 2s` in `application.yml` does it with no code.)

**Strong:** introduces the interface because the test needs it, not "because hexagonal"; a small
hand-written fake rather than heavy Mockito stubbing; catches the failure per insurer, not around
the whole loop; logs it.

**Weak:** `catch (Exception e)` around the whole loop (one failure still loses everyone); returns
`null` and checks for it later; lets `RestClientException` leak into the domain; edits the rules
engine to stop it failing; spends the time adding retries or a circuit breaker library.

**Follow-up if they finish:** *"Four insurers at two seconds each, one after another: what is the
worst case for the adviser? How would you bring it down?"* (Call the insurers in parallel, for
example with an `ExecutorService` or virtual threads; the total becomes the slowest single call.)

</details>

---

## Task 4: Save and Continue Later (stretch, 8 min)

**Story:** *Advisers often start an application during a call and finish later. Let them save an
application and get quotes for it later, without filling it in again.*

**Acceptance Criteria:**
- `POST /applications` saves the application: `201 Created`, a `Location` of
  `/applications/{id}` and a body with `id`. Saving does **not** ask the insurers
- `GET /applications/{id}` returns the saved application, with `id`
- `POST /applications/{id}/quotes` returns the same comparison as `/quotes`
- An unknown id is `404` on both, and asks no insurer
- In memory is fine: it does not have to survive a restart

<details>
<summary><b>Milestones (try slicing it yourself first)</b></summary>

1. `ApplicationRepository` interface in the domain, an in-memory implementation behind it. Commit.
2. Save and read back over HTTP, with a test. Commit.
3. Quote a saved application by reusing `QuoteService`; `404` for unknown ids. Commit.

</details>

<details>
<summary><b>Interviewers: notes</b></summary>

**Strong:** reuses the comparison and the service as they are; `ConcurrentHashMap`; `UUID` ids;
asks what happens on restart and accepts "in memory for now".

**Security follow-up (authentication is out of scope for the round, but the reasoning isn't):**
*"A saved application holds a client's medical history. Anyone who knows the id can read it. What
would you do before this goes live?"* Listen for: record which adviser or firm saved it and check it
on every read, so the id is not the only key; and for the in-memory map, a limit or an expiry,
since anything that can be written without limit can be filled up.

**Discussion instead of code (if time is short):** *"Product now wants joint applications: two
people on one application, for example a couple. What changes?"* Listen for: `Application` gets a
list of lives, one decision per life per insurer, the comparison prices the pair; and what they'd
ask the product owner first (is a joint price one premium or two?).

</details>

---

## Follow-up Questions (any spare minutes)

- *"You've just been given an AI coding agent on this codebase. What context would you give it for
  Task 2, and how would you check what it wrote?"* (The job ad says agents are used daily: the
  answer should be about clear context, reviewing the diff and backing it with tests.)
- *"How would you know in production that an insurer keeps timing out?"* (logs, a metric per insurer,
  an alert)
- *"The rules engine team wants to add a new outcome. What breaks in your code, and how would you
  find out before production?"* (`Outcome.valueOf` throws: a contract test or a tolerant mapping)
- *"Which of your tests would you delete first, and why?"*

---

## Scorecard

Score each 1 to 4. For a junior, 3 across the board is a hire.

| Area | 1 | 4 |
|---|---|---|
| **Domain vs technical separation** | Rules in the controller; HTTP types in the domain | Rules in plain Java; HTTP stops at the adapter; says why |
| **Pragmatic, incremental** | One big bang; nothing runs for 30 minutes | Small slices, green and committed each time; adapts to the twist in minutes |
| **Purposeful tests** | None, or tests that can't fail | Test first for the bug; behaviour-named unit tests; one HTTP test for the shape |
| **Simplicity** | Patterns, layers or libraries nobody asked for | The simplest thing that meets the story; names YAGNI trade-offs |
| **Collaboration** | Codes in silence; never asks | Thinks out loud; asks the product owner real questions; takes hints well |
| **Debugging** | Guesses and changes code until it works | Reproduces, explains the root cause, then fixes |

**Red flags:** edits `rules-engine/`; adds a library; deletes a failing test to go green; never runs
the code.

---

## What the Checks Expect

The checks start the quote service on a random port, point `rules-engine.base-url` at a stand-in
rules engine (the JDK's own HTTP server) and talk to the service over HTTP only. They need:

- **The panel** in `application.yml` unchanged: `northwind`, `harbour`, `beacon`, `summit`
- **The engine's base URL** read from `rules-engine.base-url`
- **Task 1:** one engine call per insurer per quote, with `age` as the age in whole years today
- **Task 2:** the JSON in Task 2's acceptance criteria, including the twist (`needsMedicalEvidence`;
  referred insurers in `quotes` after firm prices at their standard price)
- **Task 3:** a failing insurer is in `noQuote` with `outcome` `UNAVAILABLE` and at least one reason
- **Task 4:** the endpoints, status codes and `Location` header in Task 4's acceptance criteria;
  `GET` returns the saved `applicant` and `cover` as sent
