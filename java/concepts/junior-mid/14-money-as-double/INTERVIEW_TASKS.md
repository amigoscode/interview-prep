# Interview Tasks — Money as double

> **In `start/`, `./check` FAILS on purpose: 9 of 34 checks pass.** Tasks 2, 4, 5, 6 and 7 turn the
> other 25 green. Tasks 1, 3 and 8 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order. Every fix is followed by an inspection: Tasks 3 and 8 are nothing else, and
Tasks 4 to 7 each end with an **Inspect** part. A green test tells you the fix works, the inspection
tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Column types go into
`src/main/resources/schema.sql`, which drops and creates the table on every start. Nothing in
`demo/` needs to change.

---

## Task 1: See the Cent Go Missing (10 min)

**Story:** *Finance says the payout for yesterday was one cent short: 1,000 payments of 0.10, and
99.99 arrived at the bank. Support has a second ticket: a customer returned two items of a 19.99
order, and the refund for the second one was refused. Before you change anything, reproduce both.*

**Steps:**
1. `docker compose up -d`, then `./demo`. Read the four totals. Which ones are wrong, and by how much?
2. `./demo --count 10`, then `./demo --count 3`. Is the payout always wrong? Is the total?
3. Open `PaymentService.dailyTotal`. Find the line that turns 99.9999999999986 into 9999 cents.
4. `./demo --scenario refund`. Read the message of the 422. What does the app think 10.00 + 9.99 is?
5. Open `Payment.refund`. Which two comparisons does it make, and which one fails here?
6. `./inspect`. Postgres prints `0.1`. What is the exact value in the column?
7. `./demo --scenario refund`, then `./inspect` again. How many cents does the app pay out for that
   one payment of 19.99?
8. `./demo --scenario traps`. Which of the first four lines surprises you?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the problem)
- [ ] You can explain why `0.1 + 0.2` is not `0.3` in one sentence, without the word "bug"
- [ ] You can say where the missing cent went: who turned `99.9999999999986` into 99.99
- [ ] You can explain why Postgres gives the same wrong total as Java
- [ ] You can explain why the refund was refused although the numbers add up on paper
- [ ] The four Task 1 tests pass (`DoubleFactsTest`, `PostgresColumnTypesIT`)

**Hints:**
- A `double` stores a binary fraction. Which fractions can be written with a finite number of binary
  digits?
- A cast from `double` to `long` does not round

---

## Task 2: Fix the Payments: BigDecimal and numeric(19,2) (25 min)

**Story:** *Make the payments exact, in Java and in the database. Change `schema.sql`, `Payment`,
`PaymentService` and `PaymentController`.*

**Acceptance Criteria** (`./check 2`)
- [ ] The daily total of 1,000 payments of 0.10 is exactly 100.00
      — `PaymentsIT.dailyTotalIsExact`
- [ ] 1,000 payments of 0.10 pay out 10000 cents, not 9999 — `PaymentsIT.payoutIsExact`
- [ ] 19.99 refunded as 10.00 then 9.99: both are accepted and the payment is `REFUNDED`
      — `PaymentsIT.refundInTwoParts`
- [ ] `amount` and `refunded` are `numeric(19,2)` columns — `PaymentsIT.columnsAreNumeric`
- [ ] 12345678901234567.89 is stored to the cent — `PaymentsIT.largeAmountIsStoredExactly`
- [ ] `./demo` and `./demo --scenario refund` print `RESULT: OK`
- [ ] The baseline tests still pass (`./check`)

**Hints:**
- Change the column first and run `./demo` before you touch the Java. Read the message
- `@Column(precision = 19, scale = 2)` says to Hibernate what `numeric(19,2)` says to Postgres
- `BigDecimal` has no `+`, `>` or `==`. Which methods replace them, and which one must you never use
  for "is this the same amount"?
- Turning euros into cents: is there a way that cannot quietly lose a fraction?

---

## Task 3: Inspect the Storage (15 min)

**Story:** *The tests are green. Now show what is in the database, and why it was wrong before.*

**Steps:**
1. `./demo`, then `./inspect`. Compare the first three sections with what `./inspect` showed in
   Task 1.
2. In Task 1 one payment of 19.99 paid out 1998 cents, and Postgres printed `19.99`. Explain both.
   Run `./demo --scenario refund` and `./inspect` now.
3. Read the four-column-type table. Which type is worse than `double precision`, and why does it
   look fine at a glance?
4. Read the last table. What does `numeric(19,2)` do with `0.105` and with `0.30000000000000004`?
   Is that good or bad for an API?
5. `./demo --scenario json`. For `0.30000000000000004`, which amount did the API answer with, and
   which one did Postgres store?
6. In `schema.sql`, why 19 and 2? What is the largest amount the column can hold?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain why Postgres printed `0.1` for a value that is not 0.1
- [ ] You can name the column type for money, and say what each of its two numbers means
- [ ] You can say what `numeric(19,2)` does with a third decimal, and why that is a problem
- [ ] You can explain why `real` is even worse than `double precision`

---

## Task 4: Fix the BigDecimal Traps (20 min)

**Story:** *The invoicing code already uses `BigDecimal`, and it is still wrong: a 15% discount on
9.90 is one cent short, an invoice paid with "100" is not "paid in full", a double click is charged
twice, and a bundle price crashes. Fix `InvoiceMath` and `ChargeKey`. The method signatures stay.*

**Acceptance Criteria** (`./check 4`)
- [ ] 15% of 9.90 is 1.49 — `InvoiceMathTest.fifteenPercentOfNineNinety`
- [ ] 100 paid on 100.00 due is paid in full — `InvoiceMathTest.sameAmountWithAnotherScaleIsPaid`
- [ ] 99.99 paid on 100.00 due is not — `InvoiceMathTest.lessIsNotPaid` (already passing: keep it
      that way)
- [ ] A bundle of 3 for 10.00 costs 3.33 each, no exception — `InvoiceMathTest.bundleOfThree`
- [ ] `ChargeKey("INV-7", 10.0)` and `ChargeKey("INV-7", 10.00)` are the same key, also in a
      `HashSet` — `InvoiceMathTest.sameChargeWithAnotherScale`
- [ ] `./demo --scenario traps` prints `RESULT: OK`

**Hints:**
- `BigDecimal.valueOf(double)` and `new BigDecimal(double)` do not give the same number. And is
  there a way to build 0.15 that never goes near a `double`?
- A `BigDecimal` is a number and a scale. Which methods look at the scale?
- A record's `equals` and `hashCode` are generated from its fields. A record can have a compact
  constructor
- `divide(divisor)` must return the exact answer or throw. Which overload lets you say how to round?

**Inspect:**
1. `./demo --scenario traps`. Which lines did not change after your fix, and why can no fix change
   them?
2. Would a `TreeSet<BigDecimal>` have the `HashSet` problem? Why not?
3. Somebody "fixes" `ChargeKey` with `stripTrailingZeros()`. It passes. What does
   `new BigDecimal("100.00").stripTrailingZeros()` print? Where would that hurt later?

---

## Task 5: Fix the VAT Rounding (20 min)

**Story:** *An accountant sent back three invoices: the VAT on the lines does not add up to the VAT
on the invoice, a 15% VAT on 6.70 is a cent short, and a credit note does not cancel its invoice.
The calculator also ignores the configured rounding mode and the `PER_LINE` / `ON_TOTAL` rule. Fix
`VatCalculator`.*

**Acceptance Criteria** (`./check 5`)
- [ ] 15% of 6.70 is 1.01 with `HALF_UP` — `VatCalculatorTest.halfACentIsRoundedUp`
- [ ] 15% of -9.90 is -1.49, the mirror of 1.49 — `VatCalculatorTest.creditNoteMirrorsTheInvoice`
- [ ] `PER_LINE`: 3 x 0.99 at 20% is 0.20 per line and 0.60 on the invoice
      — `VatCalculatorTest.perLineAddsUp`
- [ ] `ON_TOTAL`: the same lines are 0.59 on the invoice and the lines carry no VAT
      — `VatCalculatorTest.onTotalRoundsOnce`
- [ ] 0.125 rounds to 0.13 with `HALF_UP` and 0.12 with `HALF_EVEN`
      — `VatCalculatorTest.theRoundingModeIsUsed`
- [ ] `./demo --scenario vat` prints `RESULT: OK`, with and without `--rounding-mode HALF_EVEN`

**Hints:**
- `6.70 * 0.15` as a double is not 1.005. And what does `Math.round(-148.5)` return?
- `setScale(2, roundingMode)`
- One rule per invoice: if the lines are rounded, the invoice VAT is their sum

**Inspect:**
1. `./demo --scenario vat` and `./demo --scenario vat --rounding-mode HALF_EVEN`. Which numbers
   change? Why does `PER_LINE` not change with the mode here?
2. Which of the two places to round would you choose for a shop that shows VAT on every line of the
   receipt? And for a monthly invoice with 2,000 lines?
3. Why is `HALF_EVEN` called banker's rounding, and when does it matter?

---

## Task 6: Split a Bill Without Losing a Cent, in Any Currency (20 min)

**Story:** *Three friends share a 100.00 bill: each is charged 33.33, and the restaurant is 0.01
short. The same app is opening in Japan and Bahrain, where it splits 1000 yen into 333.33 yen
parts. Fix `MinorUnits`, then `BillSplitter`.*

**Acceptance Criteria** (`./check 6`)
- [ ] 19.99 EUR is 1999 cents, 500 JPY is 500, 1.234 BHD is 1234 fils
      — `MinorUnitsTest.toMinorUnits`
- [ ] 12.345 EUR is an `ArithmeticException`, not a rounded number of cents
      — `MinorUnitsTest.moreDecimalsThanTheCurrencyHasIsRefused`
- [ ] 1999 cents is 19.99 EUR, 500 is 500 JPY, 1234 fils is 1.234 BHD
      — `MinorUnitsTest.fromMinorUnits`
- [ ] 100.00 EUR between 3 is 33.34 + 33.33 + 33.33 — `SplitTest.hundredBetweenThree`
- [ ] 0.05 EUR between 3 is 0.02 + 0.02 + 0.01 — `SplitTest.fiveCentsBetweenThree`
- [ ] 1000 JPY between 3 is 334 + 333 + 333 — `SplitTest.yenHasNoDecimals`
- [ ] 10.000 BHD between 3 is 3.334 + 3.333 + 3.333 — `SplitTest.dinarHasThreeDecimals`
- [ ] `./demo --scenario split` prints `RESULT: OK` for EUR, JPY and BHD

**Hints:**
- `java.util.Currency` knows how many decimals each currency has
- `movePointRight` is exact. `longValueExact` throws when something would be lost
- Integers divide with a remainder. Who gets the remainder?

**Inspect:**
1. `./demo --scenario split --amount 100.00 --people 7`. Which parts get the extra cent?
2. `./demo --scenario split --amount 12.345`. What do you get, and is it the right answer? (Task 7
   comes back to it.)
3. A ledger stores `amount_minor bigint` and `currency char(3)`. What does it gain over
   `numeric(19,2)`, and what does it give up?

---

## Task 7: Fix the JSON (25 min)

**Story:** *The mobile team reports that a large refund shows a different amount in the app than in
the back office, and that one invoice total arrived as `1E+2`. The web team computes amounts in
JavaScript and sometimes sends `0.30000000000000004`, which the API accepts. Make money cross the
HTTP boundary safely. Create `money/AmountFormat.java`, then change the three controllers.*

**Acceptance Criteria** (`./check 7`)
- [ ] Money in a response is a JSON string with the currency's decimals: `"0.10"`, `"0.00"`
      — `MoneyJsonIT.moneyIsAStringWithTheCurrencyDecimals`
- [ ] An invoice of 80.00 + 25% VAT has `"gross":"100.00"`, and no `E+` anywhere
      — `MoneyJsonIT.noExponent`
- [ ] 12345678901234567.89 comes back as `"12345678901234567.89"`
      — `MoneyJsonIT.largeAmountComesBackExactly`
- [ ] An amount may be sent as `"0.10"` or as `0.10` — `MoneyJsonIT.stringOrNumber` (already
      passing: keep it that way)
- [ ] `0.30000000000000004` is refused with a 400 and nothing is stored
      — `MoneyJsonIT.tooManyDecimalsIsRefused`
- [ ] `./demo --scenario json` prints `RESULT: OK`
- [ ] `./demo --scenario split --amount 12.345` answers 400, not 500
- [ ] `./check` prints 34 passes and no failures

**Hints:**
- Run `./demo --scenario json` before you start. Compare what the API answered with what Postgres
  stored for `0.30000000000000004`
- Two helpers: one that formats an amount for a currency, one that checks an amount a client sent
- `setScale(decimals, RoundingMode.UNNECESSARY)` and `toPlainString()`
- `IllegalArgumentException` is already a 400 in `ApiExceptionHandler`

**Inspect:**
1. `./demo --scenario json`. Read what a JavaScript client makes of each response, before and
   after.
2. Why a string and not a number with the right scale? What does `JSON.parse("100.00")` return?
3. Name two other ways to send money that a JavaScript client cannot get wrong.

---

## Task 8: Compare and Choose (15 min)

**Story:** *"How would you store and calculate money?" is the interview question. Collect the
evidence, then answer it.*

**Steps:**
1. `./demo --scenario all` in `start/`, then in your `start/` after the fixes (or in `solution/`).
   Read the two summaries side by side.
2. For each `RESULT` line in the `start/` summary, name the line of code that caused it and the
   task that fixed it.
3. Rewrite the daily total in your head with `long` cents. What changes in `Payment`, `schema.sql`
   and the JSON? What stays the same?
4. A product owner asks for prices with 4 decimals for fuel (1.7999 per litre), paid in cents.
   Where do you round, and with which mode?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can give two reasons not to use `double` for money, with an example of each
- [ ] You can name the types for money in Java, in Postgres and in JSON, and say why
- [ ] You can say when you would choose `long` minor units over `BigDecimal`
- [ ] You can explain why "where do we round, and how?" is a business question, not a technical one

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- Why not `double` for money? (A `double` is a binary fraction. Most decimal amounts, 0.10 for
  example, have no exact binary value, so every amount is slightly off and the errors add up: 1,000
  payments of 0.10 make 99.9999999999986. It also only keeps about 15 to 17 significant digits. Use
  `BigDecimal`, or a `long` count of cents.)
- `new BigDecimal(0.1)` or `BigDecimal.valueOf(0.1)`? (Neither, ideally: `new BigDecimal("0.1")`.
  `new BigDecimal(0.1)` gives the exact value of the double, 0.1000000000000000055511151231257827...
  `BigDecimal.valueOf(0.1)` goes through `Double.toString` and gives 0.1, which is right here but
  still started life as a double. Do not let a money amount be a double at any point.)
- Why is `new BigDecimal("2.0").equals(new BigDecimal("2.00"))` false? (A `BigDecimal` is an unscaled
  value and a scale. `equals` and `hashCode` compare both, `compareTo` compares the number. So use
  `compareTo` for "the same amount", and be careful with `BigDecimal` keys in a `HashSet`, a
  `HashMap` or a record: normalise the scale first. A `TreeSet` uses `compareTo` and treats them as
  one.)
- Why can `divide` throw? (Without a scale it must return the exact result, and 10/3 has no finite
  decimal representation: `ArithmeticException: Non-terminating decimal expansion`. Always pass a
  scale and a `RoundingMode`, or a `MathContext`.)
- Which column type for money in Postgres? (`numeric(precision, scale)`, for example
  `numeric(19,2)`: exact decimal digits, 17 before the point and 2 after. Not `real` or
  `double precision`, which have the same problem as Java's float types. Not Postgres's `money`
  type either: it follows the server's `lc_monetary` setting and does not store a currency. Or a
  `bigint` of minor units with a currency column.)
- What happens when you insert 0.105 into a `numeric(19,2)` column? (Postgres rounds it to 0.11,
  half away from zero, without an error. So validate the scale before you store, or a client's
  `0.30000000000000004` silently becomes 0.30.)
- `HALF_UP` or `HALF_EVEN`? (`HALF_UP` rounds .5 away from zero; it is what most people and most
  invoices expect. `HALF_EVEN`, banker's rounding, rounds .5 to the even neighbour, so over many
  roundings the errors cancel instead of all going up. It is the rounding mode of IEEE 754 and
  common in finance and interest calculations. Whichever you choose, choose it explicitly, and the
  tax rules of the country may choose it for you.)
- Round per line or on the total? (They give different answers: 3 x 0.99 at 20% is 0.60 per line
  and 0.59 on the total. Both can be legal. What is never fine is rounding the lines one way and the
  total another, because then the invoice does not add up. It is a business rule: write it down
  and test it.)
- How do you split 100.00 between three people? (Not 33.33 three times: that is 99.99. Work in
  cents: 10000 / 3 is 3333 remainder 1, so one person pays 33.34 and two pay 33.33. The parts must
  always add up to the total, and no two parts may differ by more than one cent.)
- What is a minor unit? (The smallest unit of a currency: the cent for EUR, nothing for JPY (0
  decimals), the fils for BHD (3 decimals). `Currency.getDefaultFractionDigits()` knows it. Never
  hard-code 100.)
- `BigDecimal` or `long` cents? (`long` is fast, a primitive, and what payment providers usually
  want in their APIs, but you must carry the currency's decimals next to it and handle division
  remainders yourself. `BigDecimal` is slower but handles any scale, for example a price of 1.7999
  per litre. Many systems calculate in `BigDecimal` and store or send minor units. For a dedicated
  money type, look at JSR 354, `javax.money`, and its reference implementation Moneta.)
- How do you send money in JSON? (As a string with the currency's decimals, `"19.99"`, next to the
  currency code, or as an integer of minor units, `1999`. Not as a JSON number with decimals: a
  JavaScript client parses every number as a double, so `12345678901234567.89` arrives as
  `12345678901234568`, and Jackson can write a `BigDecimal` as `1E+2`.)

## Tips for Interviewers

- The most common answer is "use `BigDecimal`" and nothing more. Ask how they build one from a
  literal, how they compare two of them and how they divide. Each one is a trap from Task 4.
- Ask the candidate to predict the payout of `./demo --count 10` before running it. A strong
  candidate says "99 cents" and explains the cast.
- Ask what `numeric(19,2)` does with `0.105`. Most candidates guess "an error". It is the most
  useful surprise in Task 3.
- In Task 5, watch whether they ask "per line or on the total?" before writing code. That question
  is the senior answer.
- In Task 6, a candidate who writes `divide(3, 2, HALF_UP)` and moves on has not checked that the
  parts add up. Ask them to add them.
- For senior candidates: ask them to design the `payment` table and the JSON for a multi-currency
  ledger, and to defend minor units or decimals.
