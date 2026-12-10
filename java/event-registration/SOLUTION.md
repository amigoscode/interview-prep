# Event Registration: Solution Notes

The code is in `src/main/java/com/amigoscode/events/EventRegistration.java`. The tests are in
`EventRegistrationTest` (one `@Nested` class per task, plus `Interpretations`) and
`EventRegistrationConcurrencyTest` (the concurrency follow-up question).

## The design in one paragraph

Each event holds two collections keyed by participant id: `confirmed` (a `HashMap`) and
`waitlist` (a `LinkedHashMap`, whose insertion order is the arrival order). The requirements
string is parsed once, in `addEvent`, into a small `Requirements` record, so a malformed string is
rejected up front and registration never parses again. A second index, participant id to a
`TreeSet` of confirmed event ids, answers `findRegisteredEvents` already sorted, without scanning
every event. Every public method is `synchronized`.

| Operation | Cost |
|---|---|
| `addEvent` | O(r), r = number of requirement tokens |
| `registerParticipant` | O(1) checks, O(log k) to index a confirmed place (k = that participant's events) |
| `cancelRegistration` | O(1) to remove from either collection, O(1) to promote the head of the waitlist |
| `findRegisteredEvents` | O(k) to copy the sorted set |

## Interpretations (where the brief is open)

The tests in `EventRegistrationTest.Interpretations` pin these down. The official checks leave
them out, because another answer is defensible.

| Question | This solution | Alternatives |
|---|---|---|
| `null` requirements | Invalid: `addEvent` returns `false`. Only `""` means "no requirements". | Treat `null` like `""`. |
| Spaces around tokens (`"business_email, skill_level:BEGINNER"`) | Each token is trimmed, so it is valid. | Reject anything not written exactly. |
| Blank requirements (`" "`) | Malformed: after trimming it is one empty token. | Treat as no requirements. |
| Case of requirement names and levels | Case-sensitive: `BUSINESS_EMAIL` and `skill_level:beginner` are malformed. | Normalise the case. |
| Case of the participant's skill level | Case-sensitive: `"beginner"` is unsupported, so `-1`. | Normalise the case. |
| Two different skill levels (`skill_level:BEGINNER,skill_level:ADVANCED`) | Malformed: no one could ever register. | Accept it and let every registration fail. |
| The same requirement twice | Accepted, it changes nothing. | Reject duplicates as malformed. |
| What "well-formed email" means | Exactly one `@`, no whitespace, non-empty local part and domain, the domain has a dot, no leading, trailing or doubled dots. Not full RFC 5322. | A regex, or `jakarta.mail.InternetAddress`. `alice@localhost` is valid by RFC but rejected here. |
| Which domains are "personal" | The four named plus `googlemail.com`, `ymail.com`, `live.com`, `msn.com`, `icloud.com`, `me.com`, `aol.com`, `protonmail.com`, `proton.me`, `gmx.com`, `mail.com`, `yandex.com`. Matched on the whole domain, case-insensitively. | Only the four named; or a maintained list loaded from config. |
| Subdomain of a personal provider (`corp.gmail.com`) | Not on the list, so allowed. | Match by suffix. |
| Ids with spaces around them | Not trimmed: `" java-101"` and `"java-101"` are different events. | Trim ids. |
| Re-registering after cancelling | Allowed; they join as a new arrival (back of the queue if full). | Block cancelled participants. |

One rule is not an interpretation and is in the checks: domains are case-insensitive, so
`ALICE@GMAIL.COM` is a Gmail address and fails `business_email`.

## Traces the interviewer asks for

Capacity 2. Alice and Bob confirmed; Carol, Dave, Erin waitlisted at 1, 2, 3.

- **Cancel Bob (confirmed).** Bob leaves, Carol is promoted in the same call. Confirmed: Alice,
  Carol. Waitlist: Dave 1, Erin 2. The next arrival gets 3.
- **Cancel Dave instead (waitlisted).** Nobody is promoted, the event stays full. Waitlist:
  Carol 1, Erin 2. The next arrival gets 3, not 4: the gap closes.
- **Cancel Bob twice.** The second call returns `false` and promotes nobody.

## Model answers: Questions to Ask Afterwards

**Which data structures give constant-time duplicate checks while preserving waitlist order?**
A `LinkedHashMap<participantId, Participant>` (or `LinkedHashSet` of ids plus a map for the
details). Lookup and removal are O(1) and iteration order is insertion order, so the head is the
oldest. A plain `ArrayDeque` keeps order but makes "is Bob waiting?" and "remove Bob from the
middle" O(n). The current position of one participant is still O(n) to compute; if that were a
hot query, keep an order-statistics structure (a Fenwick tree over arrival sequence numbers).

**What should happen if requirements change after participants have joined the waitlist?**
Today requirements are fixed at `addEvent`, which is why promotion can trust the stored check.
If they become editable, decide the policy explicitly: (1) grandfather everyone already in, the
simplest and fairest to users; (2) re-check at promotion time and skip (and notify) those who no
longer qualify, which means promotion becomes a loop rather than "take the head"; or (3) re-check
the whole waitlist at edit time. Whichever you choose, it needs storing the participant's email
and skill level, which the solution already does.

**How would you make registration, cancellation, and promotion safe under concurrent requests?**
The danger is the check-then-act: two threads both see 49 of 50 and both confirm; or a cancel
removes Alice, and a new registration takes the free place before Carol is promoted. The
solution makes every public method `synchronized`: correct, simple, and fast enough for one
process (`EventRegistrationConcurrencyTest` hammers it). Finer-grained: one lock per event
(`ConcurrentHashMap<eventId, Event>` and `synchronized (event)`), since events are independent,
but the participant index then needs a concurrent structure too. Do not try to make it lock-free
with separate concurrent collections: each one is safe, the combination is not.

**How would you preserve the same behaviour with multiple service instances and a database?**
Tables `event(id, capacity, requirements)` and `registration(event_id, participant_id, status,
created_at, seq)` with a unique key on `(event_id, participant_id)`, which makes the duplicate
check the database's job. In one transaction per command: `SELECT ... FROM event WHERE id = ? FOR
UPDATE` to serialise commands on that event, count confirmed, insert as `CONFIRMED` or
`WAITLISTED`. Cancellation deletes the row and, in the same transaction, promotes `SELECT ...
WHERE status = 'WAITLISTED' ORDER BY seq LIMIT 1 FOR UPDATE`. Alternatives: a `confirmed_count`
column updated with `UPDATE event SET confirmed_count = confirmed_count + 1 WHERE id = ? AND
confirmed_count < capacity` (optimistic, check the row count), or serialisable isolation with
retries. Waitlist position is `COUNT(*) WHERE status = 'WAITLISTED' AND seq <= mine`.

**Should promotion be transactional, and how would you notify the promoted participant?**
Yes. Cancel and promote are one state transition; if they are split, a crash or a concurrent
registration between them leaves a free place that skipped the queue. Notification must not be
inside that transaction (an email server outage should not block cancellations) and must not be
lost either. Use the transactional outbox: write a `ParticipantPromoted` row in the same
transaction, and a relay publishes it to a queue for the email service, at least once, with an
idempotency key so a retry does not send two emails.

## What a strong candidate shows

- Parses requirements once and rejects bad events up front.
- Checks duplicates against the waitlist as well as the confirmed set (the classic miss).
- Treats "cancel and promote" as one step, and does not promote when a waitlisted participant
  cancels.
- Returns copies and empty arrays, never internal state or `null`.
- Names what is ambiguous (the interpretations above) instead of guessing silently.
