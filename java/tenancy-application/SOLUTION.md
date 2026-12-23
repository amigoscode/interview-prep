# Solution: Tenancy Application

`./mvnw test` on this branch: **72 tests, all green**. The 22 Part 1 tests from `main` keep their bodies
unchanged (their setup moved into `ServiceTestSupport`), plus one new one: a deposit dated in the
future.

This branch builds **all four** Part 3 options so you can compare them. In an interview you build
one. A and B are built together, because the strongest answer to either is "duplicates are ignored,
changes are refused".

---

## Part 1: The 4 Bugs

| Failing test | Bug | Fix |
|---|---|---|
| `rejectsADepositPaidMoreThan15DaysAgoAcrossNewYear` | `getDayOfYear() - getDayOfYear()` restarts at 1 every January. Paid 1 Dec, today 5 Jan: `5 - 335 = -330`, which is not "more than 15", so a 35-day-old deposit passed. | `ChronoUnit.DAYS.between(paidOn, today)` |
| `rejectsATenantWhoTurns18TheDayAfterMoveIn` | `moveIn.getYear() - dob.getYear()` ignores the birthday. Born 2 Jul 2008, moving in 1 Jul 2026: `2026 - 2008 = 18`, but they are 17. | `Period.between(dob, moveIn).getYears()` |
| `acceptsAnEmailWithPlusAddressing` | The regex local part `[A-Za-z0-9.]+` has no `+`. | Loosen the pattern (below) |
| `acceptsAnEmailOnACoUkDomain` | The domain part `[A-Za-z0-9]+\.[a-z]{2,3}` allows exactly one dot. `lettings.co.uk` has two. It also rejects `.london`, `.photography` and capital letters in the TLD. | Loosen the pattern (below) |

The new pattern is `^[^@\s]+@[^@\s]+\.[^@\s]+$`: something, one `@`, something, a dot, something,
no spaces. It is deliberately loose. The only real proof that an address works is the invite
arriving; a strict regex mostly rejects real customers.

**Extra, not tested on `main`:** `ChronoUnit.DAYS.between` returns a negative number for a deposit
dated in the future, and a negative number is never "more than 15". The solution rejects it
(`rejectsADepositDatedInTheFuture`).

---

## Part 2: Referencing Runs Too Early

The bug: `submitReferencingDetails` called the agency after every submission.

The fix puts the rule on the aggregate, where it can see every tenant:

```java
// TenancyApplication
public boolean isReadyForReferencing() {
    return status == ApplicationStatus.SENT
            && !tenants.isEmpty()
            && tenants.stream().allMatch(this::isReady);
}
```

```java
// ApplicationService
private void runReferencingIfReady(final TenancyApplication application) {
    if (!application.isReadyForReferencing()) {
        return;
    }
    final ReferencingOutcome outcome = referencingService.runReferencing(application);
    application.markAsReferenced(outcome);   // record first...
    notifyOutcome(application, outcome);     // ...then tell people
}
```

Other changes in this part:

- A new `REFERENCED` status. `SENT -> REFERENCED` is the only new transition, and it stores the
  outcome on the application (`referencingOutcome()`).
- `recordReferencingDetails` refuses a DRAFT application. Before, details could be submitted for an
  application nobody had sent.
- `ReferencingDetails` now validates itself (no negative income, no blank employer or address).
- `ReferencingOutcome` moved from `port` to `domain`, because the aggregate now holds it, and the
  domain should not depend on a port.
- `StubReferencingService` counts its calls. Every Part 2 and Part 3 test asserts that count, not
  just "the email was sent".

---

## Part 3: All Four Options

### A + B: Duplicates Ignored, Changes Refused

```java
if (application.status() == ApplicationStatus.REFERENCED) {
    if (application.hasSameDetails(tenantId, details)) {
        return; // a duplicate: referencing already ran and everyone was told
    }
    throw new ApplicationLockedException("Referencing has already run for ...");
}
```

- **Why both:** a duplicate is normal (a double click, a browser retry, a queue redelivering), so
  failing it would page someone for nothing. A *change* after the agency has checked the old figures
  is a real problem, so it must be loud.
- **Why a dedicated exception:** `ApplicationLockedException` lets a controller answer HTTP 409
  Conflict, separate from 400 for bad input (`IllegalArgumentException`) and 500 for misuse.
- **The trap:** `BigDecimal.equals` compares scale, so `30000` and `30000.00` are different, and a
  re-sent form would look like a change. `ReferencingDetails` normalises income to 2 decimal
  places, and `treatsTheSameIncomeWrittenDifferentlyAsADuplicate` proves it.
- **Ordering:** `markAsReferenced` runs before `notifyOutcome`.
  `staysReferencedWhenAnOutcomeMessageFailsSoARetryDoesNotRunReferencingAgain` shows the result: if
  the email to Tom fails, the application is still REFERENCED, and a retry does not bill the agency
  twice. The cost is that Tom never gets his message. In production that is solved with an outbox
  table or a retry queue for notifications.

If you pick **only A**: drop the `throw` and ignore every late submission. If you pick **only B**:
drop the `hasSameDetails` check and throw for every late submission. Both are defensible if you say
why.

### C: Guarantor for Low Income

```java
public boolean needsGuarantor(final Tenant tenant) {
    if (!tenant.hasReferencingDetails()) return false;
    final BigDecimal minimumIncome = rentShare().multiply(BigDecimal.valueOf(INCOME_MULTIPLE_OF_RENT));
    return tenant.referencingDetails().annualIncome().compareTo(minimumIncome) < 0;
}
```

- The rule lives on `TenancyApplication`, not on `Tenant`, because it needs the rent and the number
  of tenants.
- `rentShare()` divides with `RoundingMode.HALF_UP` to 2 places: 1000.00 / 3 = 333.33.
  `RoundingMode.UP` would be stricter for tenants. Either is fine if you say which you picked.
- `compareTo`, never `equals`, for the threshold. The boundary tests are 27000.00 (no guarantor) and
  26999.99 (guarantor needed).
- A tenant who adds a guarantor resubmits their details with `withGuarantor(...)`. That re-check is
  what makes the application ready.

### D: A Tenant Drops Out

```java
public void removeTenant(final TenancyApplication application, final TenantId tenantId) {
    application.removeTenant(tenantId);   // refuses: last tenant of a SENT application, or REFERENCED
    runReferencingIfReady(application);   // a removal is a second way to become ready
}
```

- `runReferencingIfReady` is reused, so readiness has exactly one definition.
- With C in place, a removal can make things *harder*: the rent share goes up, so a tenant who
  earned enough before may now need a guarantor.
  `aRemovalCanMeanARemainingTenantNowNeedsAGuarantor` covers it. Spotting this interaction
  unprompted is a strong senior signal.
- Not built, but worth saying: the removed tenant probably deserves a message, and the agent may
  want a reason recorded.

---

## Part 4: Notification Channels

```
port/TenantNotifier      channel(), unreachableReason(tenant), sendInvite, sendSignTenancy, sendUnsuccessful
 ├── port/EmailSender    channel() = EMAIL
 ├── port/SmsSender      channel() = SMS, unreachableReason: no mobile number in +44... format
 └── port/PushSender     channel() = APP_PUSH
service/Notifiers        EnumMap<channel, notifier>; checkReachable(tenant); forTenant(tenant)
```

- **No `switch` on the channel.** The service asks `notifiers.forTenant(tenant)` and calls the
  method. WHATSAPP would be: a new enum value, a new `WhatsAppSender` interface with its own
  `unreachableReason`, and one more notifier passed to the constructor. No existing sender changes.
- **Reachability lives with the channel.** "SMS needs a mobile number" is in `SmsSender`, not in
  `sendToTenants`. `sendToTenants` only asks every tenant's channel "can you reach them?" and turns
  the answer into a `Problem`. That happens before any invite goes out, so a bad tenant can't cause
  half the invites to be sent.
- **A channel nobody configured** is a `Problem` at send time, not an exception halfway through
  sending.
- **Two notifiers for one channel** fail in the constructor, at start-up, not at the first message.
- **Backwards compatible:** the old constructor `ApplicationService(clock, emailSender, referencing)`
  still works, so the 22 Part 1 tests did not change. `EmailSender` became a `TenantNotifier` with a
  default `channel()`.
- **Trade-off:** `NotificationChannel` is an enum, so a new channel does edit that one file. If even
  that is too much, make the channel a value type (`record NotificationChannel(String name)`) and
  key the map by it. Most teams accept the enum: it gives exhaustiveness and a typed preference.

---

## Model Answers to the Follow-Up Questions

**Two last submissions at the same moment on two servers.** Both load the application in SENT, both
see it ready, both call the agency. The in-memory status check cannot stop that. Use optimistic
locking (a `version` column; the second save fails and retries, then sees REFERENCED and does
nothing), or a row lock (`SELECT ... FOR UPDATE`) around submit, or a unique constraint on a
`referencing_request(application_id)` row inserted before calling the agency.

**The agency succeeds, notifying fails halfway.** This code records the outcome first, so the state
is correct and nothing is billed twice. The missing messages are the gap. Write "notify tenant X of
outcome Y" rows to an outbox in the same transaction as the status change, and let a worker send
them with retries.

**Throw, return a result, or ignore?** `SendResult` is a result type because a rejected application
is an expected business outcome the agent must read. Submitting to an unsent application is caller
misuse, so it throws `IllegalStateException`. Changing details after referencing is a conflict, so
it throws `ApplicationLockedException`. An exact duplicate is expected noise, so it is ignored.

**Why the domain model?** `isReadyForReferencing`, `needsGuarantor`, `rentShare` and the state
machine are on `TenancyApplication`. The service orchestrates: load, ask the aggregate, call the
ports. That is why D took two lines: the readiness rule already had one home.
