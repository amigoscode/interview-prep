# Interview Tasks: Tenancy Application

> **On `main`, `./mvnw test` FAILS on purpose, with exactly 4 failures.** That is the starting point of
> Part 1, not a broken project.

Four parts, one at a time. Budget **90 minutes** live (15 + 15 + 30 + 30), or about 2 hours as a
take-home.

---

## Part 1: Make the 4 Failing Tests Pass (15 min)

**Story:** *Letting agents report that some applications are refused for no reason and others go
out when they should not. The validation in `sendToTenants` has bugs. The tests in
`SendToTenantsTest` describe the rules correctly; 4 of them fail.*

**Acceptance Criteria:**
- Run the suite first and read every failure out loud: what was expected, what happened, and which
  rule in the `sendToTenants` Javadoc it breaks
- Fix the cause in the code; no test is edited, deleted or disabled
- The 18 tests that already pass still pass
- Explain each bug in one sentence before you fix it

**Hints:**
- Two of the failures are about dates. Try the calculation by hand for a deposit paid on 1 December
  and a "today" of 5 January
- Someone born on 2 July 2008 moves in on 1 July 2026. How old are they?
- Write down three real email addresses you have seen with a `+` in them, or a domain with two dots

---

## Part 2: Referencing Runs Too Early (15 min)

**Story:** *The referencing agency bills per check, and it is being called with half-empty
applications. Today, referencing runs as soon as **any** tenant submits their details. It must run
only once **every** tenant on the application has submitted. The previous developer left no tests
for `submitReferencingDetails`.*

**Acceptance Criteria:**
- Referencing is not requested while any tenant has not submitted their details
- When the last tenant submits, referencing is requested exactly once, and every tenant gets the
  message for the outcome (sign tenancy or unsuccessful)
- Tests in `SubmitReferencingDetailsTest` cover: one of two tenants submitted, all submitted, and
  both outcomes
- The rule "everyone has submitted" lives in the domain model, not as a stream inline in the service

**Hints:**
- `StubReferencingService` cannot tell you how many times it was called. Change it so it can
- Ask yourself what should happen when a tenant submits on an application that was never sent

---

## Part 3: Pick ONE Extension (30 min)

Choose one, say why you chose it, and build it with tests. Graded on fitting the existing code
(style, domain model, state machine) and on tests that cover the expected path and the edge cases.

**A. Idempotent referencing.** Once referencing has run, repeated or duplicate submissions from any
tenant must not run referencing again or resend any outcome message.

**B. Locked after referencing.** Once referencing has run, tenants can no longer change their
details. An attempt to change them fails in a clear way that the caller can tell apart from bad
input.

**C. Guarantor for low income.** The rent is split equally between the tenants. A tenant whose
annual income is less than 30 times their share of the monthly rent must also name a guarantor
(name and email) before referencing can run. A tenant earning exactly 30 times their share does not
need one.

**D. A tenant drops out.** While the application is SENT, the agent can remove a tenant who has
pulled out. If everyone left has already submitted, referencing runs straight away. The last tenant
cannot be removed, and nobody can be removed once referencing has run.

**Hints:**
- A and B change the same moment in the lifecycle. Whatever you pick, add a state for "referencing
  has run" rather than a boolean flag next to the status
- For C, use `BigDecimal` and say which rounding you chose for the rent share
- For D, a removal is a second way for an application to become ready

---

## Part 4: Notification Channels (30 min)

**Story:** *Tenants can now choose how we contact them: **EMAIL**, **SMS** or **APP_PUSH** (our
mobile app).*

**Acceptance Criteria:**
1. Every message (invite, sign tenancy, unsuccessful) goes through the tenant's preferred channel
2. No preference means EMAIL, so today's behaviour is unchanged
3. Tenants on the same application may prefer different channels
4. SMS needs a mobile number. A tenant who prefers SMS without one stops the application from being
   sent, with a problem the agent can read, before any invite goes out
5. Adding a channel later (for example WHATSAPP) must not require changing any existing channel
   implementation

**Hints:**
- Where does "can this channel reach this tenant?" belong: in `sendToTenants`, or with the channel?
- What should happen if a tenant prefers a channel nobody has configured?

---

## Questions to Ask Afterwards

- Two tenants submit their last details at the same moment on two servers. What happens, and how
  do you stop referencing running twice? (Optimistic locking with a version column, a unique
  constraint on "referencing requested" per application, or a database row lock; the in-memory
  status check alone is not enough)
- The referencing agency call succeeds but sending the messages fails halfway. What state is the
  application in, and how does the missing tenant get their message? (Record the outcome before
  notifying; notifications go through an outbox or a retry queue, not inline)
- Should the service throw, return a result, or ignore a late submission? (A result type for
  expected business outcomes, an exception for misuse; ignoring is right only for exact duplicates)
- Why is `getYear() - getYear()` wrong for age, and what else in the codebase uses dates? (It ignores
  the birthday; `Period.between`; `ChronoUnit.DAYS.between` for the deposit window; time comes from
  the injected `Clock`)
- Where would you put the rule "a tenant needs a guarantor": entity, service, or a policy object?

## Tips for Interviewers

- Watch for anyone who "fixes" a failing test by changing its expected value. Ask which rule in the
  Javadoc says so.
- In Part 1 the email fix that separates levels: a strong candidate simplifies the regex to "something,
  @, something, dot, something" and says real validation is sending a confirmation link, rather than
  writing a 200-character pattern.
- In Part 2 the candidate has to extend a test double. Credit a call counter on the stub over adding a
  mocking library.
- Part 3 choice tells you a lot. Ask "why that one?" before they code. A and B together (duplicates
  ignored, changes rejected) is the strongest answer, but only if they can explain both halves.
- In Part 4, a `switch` on the channel inside the service fails criterion 5. Push on where the SMS
  "needs a mobile number" rule lives.

## Scorecard

| Signal | Weak | Strong |
|---|---|---|
| Reading first | Edits code before running tests | Reads the 4 failures and the Javadoc, names each bug first |
| Dates | Patches one boundary | Uses `Period` / `ChronoUnit` and tests both sides of each boundary |
| Domain model | Logic piles up in the service | Readiness and state transitions live on the aggregate |
| Tests | Asserts "was called" | Asserts counts and what did **not** happen; mutation-checks the guard |
| Design | `switch` per channel | One implementation per channel, chosen by lookup, reachability with the channel |
| Communication | Silent coding | States trade-offs and known limits unprompted |
