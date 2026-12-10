# Interview Tasks — Ledger over HTTP

Sequential user stories. Assumes a working `Ledger` (see README).

Stuck, or short on time? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) gives you the
code, the tests, the expected output and the explanation, step by step. Guided, the four tasks and
the questions take about two hours.

Done with a task? `./mvnw test -Dcheck=1` (or `2`, `3`, `4`, `all`) runs the official checks for it:
the worked solution's tests, kept in `checks/`. Write your own tests first; the checks are there to
catch what yours missed. [What the checks expect](#what-the-checks-expect), at the end of this file,
lists the few names they rely on.

---

## Task 1: Accounts Endpoint (30 min)

**Story:** *`POST /accounts {"id":"A","openingBalance":"100.00"}` returns 201.
`GET /accounts/A` returns `{"id":"A","balance":"100.00"}` or 404.*

**Acceptance Criteria:**
- Money is sent and returned as a **string**, never a JSON number, and in plain notation
  (`"1000"`, not `"1E+3"`)
- Duplicate id is 400, unknown id is 404
- A body that is not JSON, or has the wrong shape, is 400, not 500

---

## Task 2: Transfers Endpoint (20 min)

**Story:** *`POST /transfers {"from":"A","to":"B","amount":"30.00"}` returns 200; 404 for an
unknown account, 422 for insufficient funds, 400 for a bad amount.*

**Acceptance Criteria:**
- Exceptions map to status codes in **one** place (`app.exception(...)`), not in every handler
- No money rule is duplicated in the handler; the ledger owns them
- A missing `from`, `to` or `amount` is 400, not 500

---

## Task 3: Handler Tests With Mockito (30 min)

**Story:** *Unit-test the handlers with `Ledger` mocked, then one end-to-end test that starts the
app on a random port and uses `java.net.http.HttpClient`.*

**Acceptance Criteria:**
- `@ExtendWith(MockitoExtension.class)`, `@Mock Ledger`
- Stubs what the ledger returns, verifies what the handler passed to it
- The ledger's rules are not tested a second time through HTTP
- A malformed body never reaches the ledger (`verifyNoInteractions`)

**Hints:**
- `Javalin.start(0)` picks a free port; `app.port()` tells you which

---

## Task 4: Idempotent Transfers Over HTTP (25 min)

**Story:** *Honour an `Idempotency-Key` header: the same key replayed returns the first response
and does not move money twice.*

**Acceptance Criteria:**
- Three identical requests with the same key move money once
- A keyed transfer that failed for lack of money replays its failure, even after the sender has
  received enough to cover it
- A key does not change the status codes: an unknown account is still 404 and a bad amount still
  400. Only a transfer that was really attempted is remembered, so a fixed retry with the same key
  goes through
- The candidate can say where the key map lives in production (Postgres or Redis, with a TTL)

---

## Questions to Ask Afterwards

- Why is the ledger's own locking enough here, and when would it stop being enough? (Two
  instances behind a load balancer)
- Where does validation belong: handler, service or domain?
- What would you log, and what would you put on a dashboard for this service?
- "A user says transfers are slow." Where do you look first?

## Tips for Interviewers

- The trap is business rules leaking into handlers. Ask where "amount must be positive" lives.

## What the checks expect

The checks build your app with `new LedgerApp(ledger).javalin()` and start it themselves, so
`javalin()` must return the app without starting it, as in the skeleton. Most checks pass in a
mocked `Ledger`; the others use a real `new Ledger()`, your copy from the `ledger` project.

**All tasks**
- `AccountNotFoundException(String accountId)` and `InsufficientFundsException(String accountId)`
  in `com.amigoscode.ledger`, unchecked. The checks create them to make the mocked ledger throw.

**Task 1**
- `POST /accounts` calls `ledger.open(id, new BigDecimal(openingBalance))` and returns 201.
- `GET /accounts/{id}` returns 200 and `{"id":"A","balance":"100.00"}`, the balance from
  `ledger.balance(id)` written with `toPlainString()`.
- `AccountNotFoundException` is 404. `IllegalArgumentException` (a duplicate id) is 400.

**Task 2**
- `POST /transfers` calls `ledger.transfer(from, to, new BigDecimal(amount))` and returns 200.
- `InsufficientFundsException` is 422. The error body contains the exception's message.
- An amount that is not a number, or is missing, is 400. A negative amount goes to the ledger,
  which throws `IllegalArgumentException`, and that is 400.

**Task 3**
- A body that is not JSON (`not json`, an empty body, `"amount":{}`) is 400, and the ledger is
  never called.

**Task 4**
- A non-blank `Idempotency-Key` header calls `ledger.transfer(key, from, to, amount)`, which returns
  the `TransferReceipt` record from the `ledger` project:
  `TransferReceipt(String idempotencyKey, boolean succeeded, String reason)`.
- `succeeded()` true is 200, and the body contains `"idempotencyKey":"<the key>"`.
- `succeeded()` false is 422, and the body contains `reason()`.
- A blank header counts as no key: the plain `transfer(from, to, amount)` is called.
