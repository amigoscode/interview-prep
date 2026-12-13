# Money as double — BigDecimal, numeric Columns, Rounding and Minor Units

> **In `start/`, `./check` FAILS on purpose: 9 of 34 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5, 6 and 7 turn the other 25 green.

A payments service takes 1,000 payments of 0.10 euros in a day. The daily report says
`99.9999999999986`, and the shop's bank is paid **99.99**. Nothing crashed and nothing was logged.
The amounts are `double`s and the column is `double precision`. This project lets you watch the cent
go missing, then fix it all the way through: Java, the database, rounding, splitting, currencies
and JSON.

It answers the interview questions students most often get wrong:

- "Why should you not use `double` for money? What do you use instead?"
- "What is the difference between `new BigDecimal(0.1)` and `BigDecimal.valueOf(0.1)`?"
- "Why is `new BigDecimal("2.0").equals(new BigDecimal("2.00"))` false?"
- "Which column type do you use for money in Postgres?"
- "How do you split 100.00 between three people?"
- "How do you send money in a JSON API?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring Data JPA (Hibernate), Jackson 3
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, Testcontainers

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Postgres on port 5452
./demo                    # watch 1,000 payments of 0.10 pay out 99.99
./check                   # 9 of 34 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts the real application, sends it real HTTP requests and prints what came back next to the right
answer. Ends with one or more `RESULT` lines. Every run starts from an empty table.

```
./demo                                       1,000 payments of 0.10 and the daily total
./demo --count 10 --amount 0.10              how many payments, and how much each
./demo --scenario refund                     19.99 captured, refunded as 10.00 + 9.99
./demo --scenario traps                      new BigDecimal(double), equals, HashSet, divide
./demo --scenario vat                        VAT rounded per line or on the total, and a credit note
./demo --scenario vat --rounding-mode HALF_EVEN
./demo --scenario split                      100.00 between 3 people
./demo --scenario split --amount 1000 --currency JPY --people 3
./demo --scenario json                       what goes over the wire, and what JavaScript reads
./demo --scenario all                        every scenario, then a summary
./demo --help
```

### `./inspect` — look inside the database

Run it after `./demo`. It shows the column types from `information_schema`, the stored values exactly
as Postgres holds them (`new BigDecimal(double)` shows the real binary value), the day's total worked
out by Postgres and by the application, and the same 1,000 payments in a `real`, a
`double precision`, a `numeric(19,2)` and a `numeric` column side by side.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.** The payment tests
talk to the application the way a client does, JSON over HTTP, and read the table with plain SQL, so
they do not care which Java types you choose: only what goes over the wire and what lands in the
database counts.

## The code

```
start/src/main/
├── resources/
│   ├── schema.sql                  the payment table, created again on every start. Task 2
│   └── application.properties      the VAT rounding mode and where VAT is rounded
└── java/com/amigoscode/money/
    ├── payment/
    │   ├── Payment.java            the entity: amount and refunded. Task 2
    │   ├── PaymentService.java     capture, refund, the daily total and the payout. Task 2
    │   ├── PaymentController.java  the payment endpoints. Tasks 2 and 7
    │   └── ChargeKey.java          the key of the duplicate-charge check. Task 4
    ├── invoice/
    │   ├── InvoiceMath.java        percentOf, isPaidInFull, unitPrice. Task 4
    │   ├── VatCalculator.java      the net, VAT and gross of an invoice. Task 5
    │   └── InvoiceController.java  the quote endpoint. Task 7
    ├── split/
    │   ├── BillSplitter.java       shares a bill between people. Task 6
    │   └── SplitController.java    the split endpoint. Task 7
    ├── money/
    │   └── MinorUnits.java         amounts as whole cents, yen or fils. Task 6
    └── demo/                       the demo and inspect tools. Nothing to change here
```

| Endpoint | Body | What it does |
|---|---|---|
| `POST /api/payments` | `{"amount":"0.10"}` | Captures a payment in euros |
| `POST /api/payments/{id}/refunds` | `{"amount":"10.00"}` | Refunds part or all of it |
| `GET /api/payments/daily-total?date=` | | The day's total, and the payout to the bank in cents |
| `POST /api/invoices/quote` | `vatRate`, `lines`, optional `vatRounding` and `discountPercent` | Net, VAT and gross of an invoice |
| `POST /api/bills/split` | `{"amount":"100.00","currency":"EUR","people":3}` | The share of each person |

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same eight tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See the cent go missing | `./check 1` (passes: it documents the problem) |
| 2 | Fix the payments: `BigDecimal` and `numeric(19,2)` | `./check 2` |
| 3 | Inspect the storage | you answer questions |
| 4 | Fix the `BigDecimal` traps | `./check 4` |
| 5 | Fix the VAT rounding | `./check 5` |
| 6 | Split a bill without losing a cent, in any currency | `./check 6` |
| 7 | Fix the JSON | `./check 7` |
| 8 | Compare `double`, `BigDecimal` and `long` minor units | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 34 of 34.

`start/` and `solution/` use the same database. Every start drops the `payment` table and creates it
again from `schema.sql`, so switching between them is safe.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**double (Task 2).** `0.1` has no exact binary value: the `double` nearest to it is
`0.1000000000000000055511151231257827021181583404541015625`. Add 1,000 of them and the error adds up
to `99.9999999999986`. `(long) (total * 100)` cuts that to 9999 cents. `10.00 + 9.99` is
`19.990000000000002`, so a refund of the rest is refused as "more than was captured". Fix:
`BigDecimal` in Java, `numeric(19,2)` in Postgres (`@Column(precision = 19, scale = 2)`), `compareTo`
for comparisons, and `movePointRight(2).longValueExact()` for the cents.

**The traps (Task 4).** `new BigDecimal(15 / 100.0)` is
`0.1499999999999999944488848768742172978818416595458984375`, so 15% of 9.90 rounds to 1.48: use
`BigDecimal.valueOf(15, 2)` or a string. `equals` compares the scale, so 100 is not 100.00 and a
record key with 10.0 is not the same key as 10.00: use `compareTo`, or give every key the same scale.
`divide` without a scale throws `ArithmeticException` for 10.00 / 3: give it a scale and a
`RoundingMode`.

**Rounding (Task 5).** `Math.round(x * 100) / 100.0` rounds `1.005` to 1.00 (it is `1.00499...` as a
double), and rounds `-148.5` to `-148`, so a credit note does not cancel its invoice. Round with
`setScale(2, mode)` and choose the mode (`HALF_UP` or `HALF_EVEN`) and the place (per line or on the
total) on purpose: 3 x 0.99 at 20% is 0.60 per line and 0.59 on the total. Both are legal. Mixing them
on one invoice is not.

**Splitting and currencies (Task 6).** 100.00 / 3 rounded is 33.33, and 3 x 33.33 is 99.99. Work in
whole minor units, divide with a remainder, and give the remainder out one cent at a time: 33.34 +
33.33 + 33.33. The number of decimals comes from the currency: 2 for EUR, 0 for JPY, 3 for BHD
(`Currency.getDefaultFractionDigits()`).

**JSON (Task 7).** Jackson writes a `BigDecimal` as a JSON number with its scale (`100.00`), or as
`1E+2` after `stripTrailingZeros()`. A JavaScript client reads every JSON number as a double, so
`12345678901234567.89` becomes `12345678901234568`. Send money as a string with the currency's
decimals, and refuse an amount with more decimals than the currency has: `numeric(19,2)` would
silently round `0.30000000000000004` to `0.30`.

**When to use which.**

| | `double` | `BigDecimal` | `long` minor units |
|---|---|---|---|
| Exact for 0.10 | No | Yes | Yes (10 cents) |
| Rounding | Hidden, binary | Explicit: scale + `RoundingMode` | Integer division: you decide what to do with the remainder |
| Speed and memory | Fastest | Slowest, an object per value | Fast, a primitive |
| Range | About 15 to 17 significant digits | Unlimited | Up to 92,233,720,368,547,758.07 in cents |
| Database | `double precision`: no | `numeric(19,2)` | `bigint` |
| Use it for | Science, statistics. Never money | Money in business code: prices, tax, interest | Payment provider APIs, ledgers, high volume |

</details>
