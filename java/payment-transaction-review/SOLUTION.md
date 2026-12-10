# Payment Transaction Review — Worked Solution

This branch is what a strong senior candidate would leave behind after the review: the ranked list
(Task 1), the fixes for Tasks 2 to 6 in code with tests, and model answers for the design tasks (6 and
7 to 10). Read it after your own attempt.

```bash
./gradlew test     # 72 tests, about 25 seconds; Task6KafkaIntegrationTest starts an embedded broker
./gradlew bootRun  # then the requests in requests.http (amounts are now in minor units)
```

| Task | Where the answer is | Tests |
|---|---|---|
| 1 Rank the problems | [The ranked review](#task-1-the-ranked-review) below | none (discussion) |
| 2 Status filter, errors | `TransactionRepository`, `ApiExceptionHandler` | `Task2StatusFilterAndErrorsTest` |
| 3 Merchant from the token | `SecurityConfig`, `TransactionController`, `TransactionService.owned` | `Task3MerchantFromTokenTest` |
| 4 Request and response records | `api/*Request`, `api/*Response`, `card/CardVault`, `V3` | `Task4RequestAndResponseRecordsTest` |
| 5 Safe refund | `Transaction.refund`, `TransactionService.refund`, `V3` | `Task5SafeRefundTest`, `Task5RefundIsAtomicTest`, `TransactionStateRulesTest` |
| 6 Reliable events | `messaging/*`, `KafkaConfig`, `V3` | `Task6ReliableEventsTest`, `Task6KafkaIntegrationTest` |
| 7 to 10 Extensions | [Model answers](#tasks-7-to-10-the-extensions) below | none (design) |
| Other blocking findings | capture and void rules, H2 console | `OtherReviewFixesTest`, `TransactionStateRulesTest` |

---

## Task 1: The Ranked Review

How I would say it in the room: "Three things block this, in this order: anyone can read and change
any merchant's transactions, we store and spread card data including the CVV, and refund can lose
money. Then the reliability problems, then smaller things I would mark as nits."

### Blocking, most serious first

1. **No authentication on reads, and no ownership anywhere** (findings 1, 3). Every GET is
   `permitAll`, and the merchant comes from the query string or the body. Anyone on the network lists,
   reads (with card data) and, with any valid token, refunds, captures and voids another merchant's
   transactions. Ids are sequential, so they can be walked. *Fix:* authenticated by default, merchant
   from the `merchant_id` claim, every lookup by id and merchant, 404 when it is not theirs.
2. **Void is a GET** (2). With 1 it is an unauthenticated state change; on its own, crawlers,
   prefetchers and retrying proxies void transactions. *Fix:* `POST /{id}/void`.
3. **SQL injection in search** (5), reachable with no token. `' OR '1'='1` dumps every merchant.
   *Fix:* a derived query with a bound parameter, scoped to the merchant.
4. **The CVV is stored, the card number is in clear** (6) and **both are in the log, every response
   and every Kafka event** (7). Storing the CVV after authorisation is forbidden by PCI DSS; the clear
   card number puts the service, its logs and every topic consumer in PCI scope. *Fix:* never store or
   log the CVV, tokenise the card in a vault, keep the token and the last four.
5. **Scopes are never checked** (4). A read-only token refunds.
6. **Refund loses money** (8, 9, 10, 11, 15): `double` money, a negative refund raises the refundable
   balance, read-check-write with no lock, `@Transactional` on a private self-called method (so no
   transaction at all, and a checked exception would not roll back anyway), and a partial refund marks
   the whole transaction REFUNDED. *Fix:* Task 5.
7. **The entity is the request body** (13). `save` with an id is a merge, so any caller overwrites any
   transaction, including its merchant, amount and status.
8. **Idempotency is wrong** (12). The "retry cache" is a `HashMap`: not thread safe, unbounded, lost
   on restart, per instance, keyed by reference without the merchant (merchant B gets merchant A's
   transaction back). Refund has none, so a retried refund refunds twice.
9. **Database and Kafka disagree** (14). The send is outside the transaction (or inside it, holding a
   connection for up to two seconds), asynchronous, its result ignored and its failure swallowed with
   no id. Events are lost, or sent for work that then rolled back.
10. **No state rules** (15). Capture accepts any amount, including above the authorisation; void works
    on a captured transaction.

### Major

11. HS256 signing secret in the repository, no issuer or audience check (16).
12. H2 console on and public, frame options off for the whole app (17).
13. Status stored as the enum's ordinal in an `INT` (18).
14. Settlement listener adds on every delivery and sets SETTLED from any state (19), and swallows
    every failure: no retry, no dead letter topic, no stack trace (20).
15. Error handling: business failures are 500 with the raw message, a zero amount is 200 with an
    empty body, a missing id is a 500 from `Optional.get()` (21).
16. No validation, and the validation starter is not even on the classpath (22).
17. The list loads the whole table and filters in memory, the status filter compares strings with
    `==` so it never matches (23, 24); N+1 on refunds behind open-session-in-view (25).
18. No constraints in the schema (26), test data in a versioned migration (27), hand-built JSON
    events with no key, id or version and the wrong amount for refunds (28), tests that prove nothing
    (29).

### Nits (said in one breath)

Field injection and the controller using the repository (30); `/create` and 200 instead of 201
(31); `LocalDateTime.now()` with no `Clock` (32); hard-coded fee (33); `new ObjectMapper()` per
message (34); generic exceptions and `Collectors.toList()` (35); Kafka logs at ERROR, no metrics
(36).

Not defects: package-private `static void main` (valid in Java 25), CSRF disabled on a stateless
bearer-token API, `ddl-auto=none` with Flyway.

### What this branch fixed, and what it left

Fixed in code: 1 to 15, 17 to 26, 28 to 32, 34, 35. Left, on purpose:

- **16, signing.** Issuer validation and a required `merchant_id` claim are added, and the secret can
  come from `APP_JWT_SECRET`, but it is still HS256 with a default secret, because `requests.http`,
  `scripts/mint-token.py` and the checks mint tokens with it. Production: `issuer-uri` and the
  identity provider's JWK set, plus an audience check.
- **27, seed data in `V2`.** Kept so the demonstrations in `INTERVIEW_TASKS.md` and the checks have
  rows to read. `V3` converts it like real data. Production: a `db/dev` location enabled only by a dev
  profile.
- **33, fee.** Now in minor units and rounded half-even, but still one rate for everyone.
- **36, observability.** Not added (see the dashboard answer below).

---

## Tasks 2 to 6: What Was Built

### Task 2: status filter and error responses

- `status` is bound as the `TransactionStatus` enum, so an unknown value is a 400 before any code
  runs. The filter, sort (`created_at DESC, id DESC`) and a page cap happen in the database:
  `findByMerchantIdAndStatusOrderByCreatedAtDescIdDesc(merchant, status, Limit)`.
- `ApiExceptionHandler` (`@RestControllerAdvice` extending `ResponseEntityExceptionHandler`) gives
  every error the same RFC 9457 problem body (`application/problem+json`): 400 for bad input, 404
  not found, 409 wrong state or a concurrent change, 422 an amount rule. Anything unexpected is a 500
  with a generic message and the stack trace in the log. The controller has no try/catch and no
  `Optional.get()`.

### Task 3: merchant from the token

- `SecurityConfig`: every route authenticated; GET needs `SCOPE_transactions:read`, POST
  `SCOPE_transactions:write`; no H2 console; stateless sessions. The decoder also rejects a token from
  another issuer or without a `merchant_id` claim (401).
- `@AuthenticationPrincipal Jwt` in every handler; `merchantId` is gone from the query and the body.
- Every lookup is `findByIdAndMerchantId`: someone else's transaction is a 404, not a 403, because a
  403 would confirm the id exists.
- Void is `POST /{id}/void`. `GET /{id}/void` is now a 405 and changes nothing.
- Search is a bound, merchant-scoped `LIKE` (Spring Data escapes `%` and `_`).

### Task 4: records instead of the entity

- `CreateTransactionRequest`, `RefundRequest`, `TransactionResponse`, `RefundResponse`. There is no
  `id`, `merchantId` or `status` to send, so the overwrite attack creates a new transaction instead.
- `spring-boot-starter-validation` added; without it `@Valid` does nothing. Amount `@Positive`,
  reference, currency (ISO code, then checked against `java.util.Currency`) and card fields required.
  A bad request is a 400 that lists the fields.
- Card data: the request's `toString` prints no card fields; the CVV is used for authorisation only
  and never stored (V3 drops the column); the card number goes to `CardVault` and only its token and
  last four digits are kept. The stub vault stands in for a separate PCI-scoped service. Responses,
  logs and events carry `cardLast4` at most.
- Create returns 201 with a `Location`. The merchant's reference is the idempotency key for create:
  unique per merchant in the database; the same reference and amount again returns the first
  transaction (200, `Idempotent-Replayed: true`); a different request with a used reference is 409.

### Task 5: safe refund (all seven steps)

1. Owner from the token, `findByIdAndMerchantId`, 404 when absent.
2. `RefundRequest(Long amount, String reason)` in the body, amount in minor units, `@Positive`.
   Money is minor units (`long`) everywhere: entity, schema (`BIGINT`, converted by V3 using each
   currency's decimals: EUR x100, JPY x1), API and events. `accept-float-as-int=false` makes `25.50`
   a 400 instead of silently 25.
3. One public `@Transactional` method, `TransactionService.refund`. The rules live in the entity:
   `Transaction.refund(amount)` checks the state and that the amount fits in what is left; a partial
   refund is `PARTIALLY_REFUNDED`, the last one `REFUNDED`.
4. `@Version` on `Transaction` plus the `version` column in V3. A conflict is an
   `OptimisticLockingFailureException`, answered 409 with "retry with the same Idempotency-Key".
5. `Idempotency-Key` header, stored on the refund row under `UNIQUE (merchant_id, idempotency_key)`.
   A replay returns the first refund (200, `Idempotent-Replayed: true`); the same key for a different
   amount or transaction is 409. Two identical requests racing past the lookup: the version column or
   the unique constraint stops the second (409), and its retry is then a replay.
6. The event goes to the outbox table in the same transaction (Task 6), keyed by transaction id,
   with the refund's amount.
7. The test: `twoRefundsOf80On100AtOnceExactlyOneSucceeds` runs 15 rounds of two threads released by
   a latch; each round exactly one 201 and a refunded total of 80. `aStaleCopyOfTheTransactionCannotBeSaved`
   proves the version check deterministically, and `whenTheEventCannotBeWrittenTheRefundIsRolledBack`
   proves the refund row, the total and the event commit together.

Why optimistic and not pessimistic: conflicts on one transaction are rare (a merchant double-clicking,
a retry), so a version check costs nothing in the normal case. A hot row, such as a merchant balance
updated by every payment, would want `SELECT ... FOR UPDATE` or one conditional `UPDATE`.
`synchronized` would not help: it is per JVM and the service runs on several instances.

### Task 6: reliable events

**Every way the database and the topic disagree today.** The write commits and the send fails (lost
event, logged with no id). The send succeeds and the write then fails or rolls back (an event for
nothing). The app dies between the two. `send` is asynchronous and its future is ignored, so even a
"successful" call may never arrive. In capture the send sits inside the transaction and holds a
connection for up to two seconds. On the consuming side, a redelivered settlement doubles the
settled amount, and a failed one is logged and gone.

**Producer: transactional outbox.** `TransactionEventPublisher` writes a typed `TransactionEvent`
(event id, type, schema version, transaction id, merchant, reference, status, the amount this event
moved, currency, time; no card data) to `outbox_events` in the caller's transaction (`MANDATORY`).
`OutboxRelay` polls in id order, sends keyed by transaction id (one partition per transaction, so its
events stay in order), waits for the acknowledgement, marks the row sent, and stops at the first
failure so it never skips ahead. Producer `acks=all` and idempotence on.

Trade-offs, said out loud: delivery is at least once (a crash between send and mark sends again), so
consumers deduplicate on `eventId`; latency is the poll interval; the table needs a clean-up job. With
several instances the poll needs `FOR UPDATE SKIP LOCKED` or a single leader, otherwise two relays may
send the same event (still correct, thanks to the event id, but wasteful and possibly out of order).
Change data capture (Debezium on the outbox table) removes the poller. The alternative, publish after
commit (`@TransactionalEventListener(AFTER_COMMIT)`), is simpler but loses the event if the app dies
right after the commit, so it needs a reconciliation job; the outbox does not.

**Consumer.** `SettlementListener` parses with the shared `ObjectMapper` (decimals as `BigDecimal`),
converts to minor units with the transaction's currency, and calls `Transaction.settle(amount)`, which
*sets* the amount: a redelivery of the same settlement is a no-op, a different amount for an already
settled transaction is rejected, and a transaction that was never captured (or was voided) cannot be
settled. It throws instead of catching. `KafkaConfig` gives the container a `DefaultErrorHandler`:
retries with a fixed back-off (the transaction may not be committed yet), then `settlements.DLT` with
the exception in the headers; unreadable messages and rule violations skip the retries. Alert on the
dead letter topic.

The acquirer's message has no event id, so the listener cannot deduplicate on one; setting instead of
adding makes it idempotent anyway. If the format gained a settlement id, a `processed_messages` table
with a unique key would be the stronger answer.

---

## Interpretations and Alternatives

The tasks leave some choices open. These are the ones this branch made; the checks pin only the parts
with one defensible answer.

| Question | Chosen | Alternatives |
|---|---|---|
| Money units in the API | Minor units as integers everywhere (`2550` is 25.50 EUR), like Stripe | Decimal strings with the currency, `BigDecimal` and a fixed scale |
| Status after a partial refund | New `PARTIALLY_REFUNDED`; `REFUNDED` only when all of it is refunded | Stay `CAPTURED` with `refundedAmount > 0` |
| Settlement vs refunds | Settling records `settledAmount` and moves `CAPTURED` to `SETTLED`; refunds are allowed after settlement (that is the normal case) | A separate settlement status column |
| Rule violation codes | 409 for the wrong state, 422 for an amount rule, 400 for malformed input | 422 for every business rule |
| Idempotency key scope | Per merchant (unique `(merchant_id, idempotency_key)`), optional header | Per transaction; mandatory on refunds |
| Key reused with a different body | 409, as in the answer key | 422 (IETF idempotency draft), 400 (Stripe) |
| Replay status | 200 with `Idempotent-Replayed: true`, same body | Repeat the original 201 |
| Create idempotency | The merchant's reference, unique per merchant | A separate `Idempotency-Key` on create too |
| Capture amount | Stays a query parameter (`?amount=` in minor units) to keep the endpoint; whole authorisation when absent | A body record like refund |
| Unknown JSON fields | Ignored (Boot's default), so an `id` or `merchantId` in the body has no effect | `fail-on-unknown-properties` for a strict 400 |
| The list | Database query with a page cap (`limit`, 1 to 100, default 50), still a JSON array | Cursor pagination (Task 8) |

---

## Tasks 7 to 10: The Extensions

These are talked through in eight minutes, so the answers are designs, not code.

### Task 7: partial captures

- Contract first: `POST /api/v1/transactions/{id}/captures` with `{"amount": 2000}` and an
  `Idempotency-Key`; 201 with the capture; 404 not theirs; 409 wrong state (voided, fully captured,
  authorisation expired); 422 amount above what is left. `GET .../captures` lists them.
- Data: a `captures` table by migration (`id, transaction_id FK, merchant_id, amount BIGINT CHECK > 0,
  idempotency_key, created_at`, unique `(merchant_id, idempotency_key)`); `captured_amount` on the
  transaction becomes the running total.
- Rule in the entity: `capture(amount)` allowed while `AUTHORIZED` or `PARTIALLY_CAPTURED`, sum capped
  at the authorised amount; optionally a "final capture" flag releases the rest. Refunds are capped by
  the captured total. The version column already protects the sum.
- One `CAPTURE_CREATED` event per capture, through the outbox, keyed by transaction id.

### Task 8: the list times out at 40 million rows

- Query by merchant in the database (done here), never `findAll`.
- Cursor pagination on `(created_at, id)`: `WHERE merchant_id = ? AND (created_at, id) < (?, ?) ORDER
  BY created_at DESC, id DESC LIMIT ?`, the cursor an opaque base64 of the last row's pair, the
  response `{"items": [...], "nextCursor": "..."}`. Offset pagination degrades linearly with the page
  number; a cursor is constant time on the index.
- The index `(merchant_id, created_at, id)` and one with status (both in V3). Cap the page size (done).
- `open-in-view` off and response records, so no lazy loading during serialisation (done).
- Free-text search over references goes to a search store (OpenSearch) fed from the outbox events,
  not `LIKE '%x%'`, which cannot use an index.

### Task 9: webhooks

- Store first: an event subscriber (another consumer of `transaction-events`) writes a
  `webhook_deliveries` row per merchant endpoint and event, then sends.
- Payload signed with a per-merchant secret: `HMAC-SHA256(timestamp + "." + body)` in a header, the
  timestamp included to stop replays; rotate secrets with two valid at once.
- Retries with exponential back-off and jitter for hours, then mark failed and alert the merchant.
- The `eventId` in the payload so the merchant can deduplicate (delivery is at least once).
- A replay API (`POST /webhooks/deliveries/{id}/replay`, or "resend everything since T") and a
  delivery log the merchant can see.

### Task 10: a second payment method

- Card fields leave `Transaction` (here they are already down to a token and last four): a
  `payment_method_type` column and a per-method details table or JSON column (card token and last
  four; bank account token and mandate id for SEPA direct debit).
- One strategy per method behind an interface (`authorize`, `capture`, `refund`, `void`), chosen by
  type; adding a method means adding a class, not editing a switch.
- The state rules in `Transaction` do not change. Method differences (direct debit has no
  authorisation hold, refunds can arrive as chargebacks) live in the strategy and in which transitions
  it supports.

---

## Follow-up Questions, Short Answers

- *One fix before production?* Token identity plus the ownership check (findings 1 and 3), then the
  CVV.
- *Send inside the transaction?* No: Kafka is not part of the database transaction, cannot be rolled
  back, and blocks a connection while it waits. Outbox.
- *The merchant's refund call times out?* They retry with the same `Idempotency-Key`; we return the
  first refund.
- *Two refunds in the same millisecond on two instances?* Both read version 1, both pass the check,
  the first commit moves it to 2, the second update matches no row and fails: 409.
- *Is `saveRefund` transactional?* No. Spring's proxy only sees calls from outside the bean, and
  private methods are never proxied.
- *Settlement twice?* Today the amount doubles; here the second is a no-op.
- *Settlement before the transaction is committed?* Today it is logged and lost; here it throws, is
  retried, and lands on `settlements.DLT` if it never succeeds.
- *double to minor units on a live table?* Add a `BIGINT` column, write both, backfill in batches,
  switch reads, drop the old column. Never in one step. (V3 does it in one step only because nothing
  is live.)
- *Moving to DynamoDB?* Partition key merchant, sort key transaction id; conditional writes on a
  version attribute instead of `@Version`; a GSI on reference; DynamoDB Streams instead of the outbox
  table.
- *Dashboard?* Rate, errors and latency per route; 409s from refund conflicts; outbox lag (oldest
  unsent event); consumer lag; dead letter count, with an alert on any.
