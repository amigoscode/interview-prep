# Guided Tasks — Money as double

The same eight tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

All output below was copied from real runs. Dates and ids will differ on your machine. The amounts
and the `RESULT` lines should match exactly: nothing in this project depends on timing.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See the Cent Go Missing

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: payments | 1000 payments of 0.10 EUR, captured today

POST /api/payments  {"amount":"0.10"}   x 1000
     first answer: 201 {"id":1,"amount":0.1,"refunded":0.0,"currency":"EUR","status":"CAPTURED"}
GET  /api/payments/daily-total
     200 {"date":"2026-11-27","payments":1000,"total":99.9999999999986,"currency":"EUR","payoutCents":9999}

What the payments add up to:       100.00   (1000 x 0.10, worked out by the demo with BigDecimal)
Total from the app:                99.9999999999986
Total from Postgres, sum(amount):  99.9999999999986   (column type: double precision)
Paid out to the shop's bank:       99.99   (payoutCents: 9999)

RESULT: OFF BY 0.01. 1000 payments of 0.10 add up to 100.00, but 99.99 is paid out.
RESULT: DRIFT. The app's total says 99.9999999999986, not 100.00.
RESULT: DRIFT IN POSTGRES. sum(amount) over a double precision column says 99.9999999999986, not 100.00.
```

### What just happened

A `double` is a **binary** fraction. 0.5 (`1/2`) and 0.25 (`1/4`) are exact. 0.1 is `1/10`, and in
binary it goes on for ever (`0.000110011001100...`), like 1/3 in decimal. The `double` keeps 53
binary digits and rounds the rest, so `0.1` in your code is really:

```
0.1000000000000000055511151231257827021181583404541015625
```

Every payment is a tiny bit off, every addition rounds again, and after 1,000 of them the total is
`99.9999999999986`.

Then the payout. Open `PaymentService.dailyTotal`:

```java
long payoutCents = (long) (total * 100);
```

`99.9999999999986 * 100` is `9999.99999999986`, and a cast to `long` does not round: it **cuts**.
9999 cents: the missing cent. No test that compares "about 100" would notice.

Try fewer payments:

```bash
./demo --count 10
./demo --count 3
```

```
Total from the app:                0.9999999999999999
Paid out to the shop's bank:       0.99   (payoutCents: 99)
RESULT: OFF BY 0.01. 10 payments of 0.10 add up to 1.00, but 0.99 is paid out.

Total from the app:                0.30000000000000004
Paid out to the shop's bank:       0.30   (payoutCents: 30)
RESULT: DRIFT. The app's total says 0.30000000000000004, not 0.30.
```

With 3 payments the error is upwards and the cast hides it. With 10 it is downwards and costs a
cent. The error is in every total; it only shows when it lands on the wrong side. Postgres agrees,
because a `double precision` column is the same IEEE 754 double as Java's.

### The refund

Run `./demo --scenario refund`:

```
POST /api/payments/1/refunds  {"amount":"10.00"}
     200 {"id":1,"amount":19.99,"refunded":10.0,"currency":"EUR","status":"PARTIALLY_REFUNDED"}
POST /api/payments/1/refunds  {"amount":"9.99"}
     422 {"code":"REFUND_EXCEEDS_CAPTURED","message":"Refunding 9.99 on payment 1 would make the total refunded 19.990000000000002, more than the 19.99 captured"}

RESULT: REFUND REFUSED. 10.00 + 9.99 is exactly 19.99, but the app said the refunds add up to more than the 19.99 captured.
```

`Payment.refund` checks `refunded + refund > amount`. In doubles, `10.0 + 9.99` is
`19.990000000000002`, which **is** greater than the double `19.99`. (And `refunded == amount`, on the
next line, would have been false anyway.)

### Look in the database

Run `./inspect`:

```
PAYMENTS AS POSTGRES STORES THEM (the first 1 of 1)
  id  status              amount  exact value of amount                                refunded  exact value of refunded
  --  ------------------  ------  ---------------------------------------------------  --------  -----------------------
  1   PARTIALLY_REFUNDED  19.99   19.989999999999998436805981327779591083526611328125  10        10

THE DAY'S TOTAL, TWICE (every payment captured on 2026-11-27)
  Postgres, select sum(amount) over 1 row:   19.99
  The app, GET /api/payments/daily-total:  200 {"date":"2026-11-27","payments":1,"total":19.99,"currency":"EUR","payoutCents":1998}
```

Postgres prints the shortest text that reads back as the same double, `19.99`. The column holds
`19.98999999...`, and **one** payment of 19.99 pays out 1998 cents.

### Check

`./check 1` prints 4 of 4. They pin down what a double does in Java and in Postgres, so no fix will
ever change them.

---

## Task 2: Fix the Payments: BigDecimal and numeric(19,2)

**The idea:** store and calculate amounts as decimal digits. In Java that is `BigDecimal`: an exact
whole number (the unscaled value) and a scale. `19.99` is `1999` with scale 2. In Postgres: `numeric`.

### Step 1: the column first

In `schema.sql`, change both money columns:

```sql
    amount      numeric(19,2)    not null check (amount > 0),
    refunded    numeric(19,2)    not null default 0 check (refunded >= 0 and refunded <= amount),
```

`schema.sql` drops and creates the table on every start (in a real project this would be a Flyway
or Liquibase migration). `numeric(19,2)`: 19 digits in total, 2 of them after the point. Run
`./demo`:

```
The application did not start:
  Schema validation: wrong column type encountered in column [amount] in table [payment]; found [numeric (Types#NUMERIC)], but expecting [float(53) (Types#FLOAT)]

RESULT: DID NOT START. Read the message above: it names the field and the column.
```

That is `spring.jpa.hibernate.ddl-auto=validate`: at startup Hibernate compares every field with its
column, and refuses to start rather than convert every value through a double.

### Step 2: Payment

In `Payment.java`, replace the two fields, the constructor and `refund`:

```java
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal amount;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal refunded;
```

```java
    public Payment(BigDecimal amount, LocalDate capturedOn) {
        this.amount = amount;
        this.refunded = BigDecimal.ZERO;
        this.status = PaymentStatus.CAPTURED;
        this.capturedOn = capturedOn;
    }

    public void refund(BigDecimal refund) {
        BigDecimal refundedAfter = refunded.add(refund);
        if (refundedAfter.compareTo(amount) > 0) {
            throw new RefundExceedsCapturedException(id, refund, refundedAfter, amount);
        }
        refunded = refundedAfter;
        status = refunded.compareTo(amount) == 0 ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED;
    }
```

Then `getAmount()` and `getRefunded()` return `BigDecimal`. Import `java.math.BigDecimal`.

`precision` and `scale` tell Hibernate what `numeric(19,2)` tells Postgres (they matter when
Hibernate generates the schema). `BigDecimal` has no operators: `add`, `subtract`, `compareTo`.
"Is it the same amount?" is `compareTo(...) == 0`, **not** `equals`: Task 4 shows why.

### Step 3: PaymentService

```java
    public record DailyTotal(LocalDate date, int payments, BigDecimal total, long payoutCents) {
    }
```

`capture(double amount)` becomes `capture(BigDecimal amount)` and `refund(long, double)` becomes
`refund(long paymentId, BigDecimal amount)`. In both, `if (amount <= 0)` becomes
`if (amount.signum() <= 0)`. Then `dailyTotal`:

```java
    @Transactional(readOnly = true)
    public DailyTotal dailyTotal(LocalDate date) {
        List<Payment> captured = payments.findByCapturedOnOrderById(date);
        BigDecimal total = BigDecimal.ZERO;
        for (Payment payment : captured) {
            total = total.add(payment.getAmount());
        }
        long payoutCents = total.movePointRight(2).longValueExact();
        return new DailyTotal(date, captured.size(), total, payoutCents);
    }
```

Import `java.math.BigDecimal`. A `BigDecimal` is immutable: `total.add(x)` on its own line does
nothing. `movePointRight(2)` turns 100.00 into 10000 exactly, and `longValueExact()` throws if
anything is left after the point instead of cutting it like the cast did.

### Step 4: PaymentController

Change the three records:

```java
    public record PaymentRequest(BigDecimal amount) {
    }
```

In `PaymentResponse`, `double amount, double refunded` becomes `BigDecimal amount, BigDecimal
refunded`. In `DailyTotalResponse`, `double total` becomes `BigDecimal total`. Import
`java.math.BigDecimal`. Jackson reads `"0.10"` and `0.10` into a `BigDecimal` digit by digit.

### After

```bash
./demo
./demo --scenario refund
```

```
     200 {"date":"2026-11-27","payments":1000,"total":100.00,"currency":"EUR","payoutCents":10000}
RESULT: OK. 1000 payments of 0.10 add up to 100.00: the app, Postgres and the payout (10000 cents) all agree.

     200 {"id":1,"amount":19.99,"refunded":19.99,"currency":"EUR","status":"REFUNDED"}
RESULT: OK. 19.99 captured, 10.00 + 9.99 refunded, status REFUNDED.
```

`./check 2` prints 5 of 5.

---

## Task 3: Inspect the Storage

### Step 1 and 2: before and after

```bash
./demo
./inspect
```

```
COLUMNS OF THE payment TABLE (information_schema.columns)
  column_name  data_type  numeric_precision  numeric_scale
  -----------  ---------  -----------------  -------------
  amount       numeric    19                 2
  refunded     numeric    19                 2

PAYMENTS AS POSTGRES STORES THEM (the first 5 of 1000)
  id  status    amount  exact value of amount  refunded  exact value of refunded
  --  --------  ------  ---------------------  --------  -----------------------
  1   CAPTURED  0.10    0.10                   0.00      0.00

THE DAY'S TOTAL, TWICE (every payment captured on 2026-11-27)
  Postgres, select sum(amount) over 1000 rows:  100.00
  The app, GET /api/payments/daily-total:  200 {"date":"2026-11-27","payments":1000,"total":100.00,"currency":"EUR","payoutCents":10000}
```

Before the fix the same sections said:

```
  amount       double precision  53
  1   CAPTURED  0.1     0.1000000000000000055511151231257827021181583404541015625  0         0
  Postgres, select sum(amount) over 1000 rows:  99.9999999999986
```

`53` is the precision of a double in **bits**, not decimal digits. A `numeric` stores decimal
digits, so what Postgres prints is what it holds: `0.10`, with its scale. The 19.99 payment from
Task 1 is now `19.99` exactly and pays out 1999 cents.

### Step 3: four column types

```
THE SAME 1,000 PAYMENTS OF 0.10 IN FOUR COLUMN TYPES (a temporary table, gone when ./inspect ends)
  column type       0.10 is stored as                                          sum() of the 1,000 rows
  ----------------  ---------------------------------------------------------  -----------------------
  real              0.100000001490116119384765625                              99.99905
  double precision  0.1000000000000000055511151231257827021181583404541015625  99.9999999999986
  numeric(19,2)     0.10                                                       100.00
  numeric           0.10                                                       100.00
```

`real` is a 32-bit float, about 7 significant digits: off in the 9th decimal of one payment, almost
a cent after 1,000, and Postgres prints `0.1` for it too. `numeric` without a precision is exact but
accepts any number of decimals, 0.123456 included.

### Step 4: a third decimal

```
WHAT numeric(19,2) DOES WITH MORE THAN 2 DECIMALS (no error, no warning)
  inserted             stored
  -------------------  ------
  0.105                0.11
  0.115                0.12
  0.30000000000000004  0.30
  -0.105               -0.11
```

Postgres rounds to the column's scale, half away from zero, and says nothing: a mistake in the
client becomes a silently different amount.

### Step 5: the API says one thing, the database another

Run `./demo --scenario json`:

```
     201 {"id":3,"amount":0.30000000000000004,"refunded":0,"currency":"EUR","status":"CAPTURED"}
Payment of 0.30000000000000004 (what 0.1 + 0.2 gives in JavaScript): 201, stored in Postgres as 0.30
```

The response repeats what the client sent; the row says 0.30. Task 7 makes the API refuse it.

### Step 6: why 19 and 2

2 is the euro's number of decimals; 19 leaves 17 digits before the point, more than any payment.
The declared precision does not change the size on disk: a `numeric` takes the bytes its digits
need. `numeric(19,4)` is common for prices per unit and exchange rates, rounded to 2 when charged.
Postgres also has a `money` type: avoid it. It follows the server's `lc_monetary` setting
(`select 12.345::money` printed `$12.35` here) and does not store a currency.

---

## Task 4: Fix the BigDecimal Traps

### Before

Run `./demo --scenario traps`:

```
   new BigDecimal(15 / 100.0)                                   0.1499999999999999944488848768742172978818416595458984375
   InvoiceMath.percentOf(9.90, 15)                              1.48   WRONG (15% of 9.90 is 1.485: half up, that is 1.49)
   new BigDecimal("2.0").equals(new BigDecimal("2.00"))         false
   a HashSet of BigDecimal 2.0 and 2.00: size()                 2
   InvoiceMath.isPaidInFull(due 100.00, paid 100)               false   WRONG (100 euros paid of 100.00 due)
   a HashSet of ChargeKey(INV-7, 10.0) and (INV-7, 10.00)       2 entries   WRONG (the same charge twice: a double click)
   InvoiceMath.unitPrice(10.00, 3)                              ArithmeticException: Non-terminating decimal expansion; no exact representable decimal result.   WRONG (3 for 10.00 is 3.33 each)

RESULT: 4 TRAPS. percentOf, isPaidInFull, ChargeKey and unitPrice give a wrong answer or throw.
```

- **`new BigDecimal(double)`** keeps every digit of the double: 0.15 becomes 0.14999..., so 1.485
  becomes 1.48499... and rounds down. `BigDecimal.valueOf(0.15)` goes through `Double.toString`
  and gives `0.15`. Best: never let the number be a double.
- **`equals`** compares the number **and the scale**: `2.0` is 20 with scale 1, `2.00` is 200 with
  scale 2. `hashCode` too, so a `HashSet` keeps both. A record's generated `equals` and `hashCode`
  call the fields' ones, so `ChargeKey` inherits the problem.
- **`divide(divisor)`** must return the exact result, and 10/3 has none.

### The fix

Replace `InvoiceMath.java`:

```java
package com.amigoscode.money.invoice;

import java.math.BigDecimal;
import java.math.RoundingMode;

public final class InvoiceMath {

    private InvoiceMath() {
    }

    public static BigDecimal percentOf(BigDecimal amount, int percent) {
        BigDecimal rate = BigDecimal.valueOf(percent, 2);
        return amount.multiply(rate).setScale(2, RoundingMode.HALF_UP);
    }

    public static boolean isPaidInFull(BigDecimal due, BigDecimal paid) {
        return paid.compareTo(due) >= 0;
    }

    public static BigDecimal unitPrice(BigDecimal bundlePrice, int units) {
        return bundlePrice.divide(BigDecimal.valueOf(units), 2, RoundingMode.HALF_UP);
    }
}
```

`BigDecimal.valueOf(15, 2)` is the unscaled value 15 with scale 2: exactly `0.15`. Then `ChargeKey`
gets a compact constructor that gives every key the same scale:

```java
package com.amigoscode.money.payment;

import java.math.BigDecimal;
import java.math.RoundingMode;

public record ChargeKey(String invoiceNumber, BigDecimal amount) {

    public ChargeKey {
        amount = amount.setScale(2, RoundingMode.UNNECESSARY);
    }
}
```

`RoundingMode.UNNECESSARY` means "if this needs rounding, throw": a key of 10.005 euros is a bug.

### After

`./demo --scenario traps` marks all four lines `RIGHT` and ends in `RESULT: OK. percentOf,
isPaidInFull, ChargeKey and unitPrice all give the right answer.` `./check 4` prints 5 of 5.

### Inspect

- The lines without `RIGHT` or `WRONG` did not change: they are facts about Java. A `HashSet` of
  `2.0` and `2.00` still has two elements; a `TreeSet` has one, because it uses `compareTo`.
- `stripTrailingZeros()` would also make `ChargeKey` pass (`10.0` and `10.00` both become `1E+1`),
  but `new BigDecimal("100.00").stripTrailingZeros()` prints `1E+2`. Task 7 shows where that ends up.

---

## Task 5: Fix the VAT Rounding

### Before

Run `./demo --scenario vat`:

```
PER_LINE   POST /api/invoices/quote  {"vatRate":"0.20","vatRounding":"PER_LINE",...}
                  net      vat    gross
  Espresso       0.99      0.2     1.19
  Espresso       0.99      0.2     1.19
  Espresso       0.99      0.2     1.19
  invoice        2.97     0.59     3.56

Invoice      1 x  9.90 at 15%: VAT 1.49   (exactly 1.485)
Credit note  1 x -9.90 at 15%: VAT -1.48   (exactly -1.485)
Together:                      VAT 0.01

RESULT: LINES DO NOT ADD UP. With PER_LINE the VAT on the lines adds up to 0.6, the invoice says 0.59.
RESULT: RULE IGNORED. PER_LINE should give 0.60 and ON_TOTAL 0.59. The app gave 0.59 and 0.59.
RESULT: CREDIT NOTE DOES NOT CANCEL. The invoice has 1.49 of VAT, its credit note -1.48.
```

The `ON_TOTAL` table (not shown) is identical: the rule is ignored. Three bugs:

1. **The lines do not add up.** Every line is rounded (0.198 to 0.20), the invoice is not
   (0.594 to 0.59). The customer adds up the VAT on the receipt and gets 0.60.
2. **`Math.round` is not half up.** It is `floor(x + 0.5)`: `Math.round(148.5)` is 149, but
   `Math.round(-148.5)` is -148. The credit note gets 1 cent less VAT than the invoice it cancels.
3. **The double again.** `6.70 * 0.15` prints as `1.005`, but the double is `1.00499999999999989...`,
   so `* 100` is `100.49999999999999` and rounds to 1.00 instead of 1.01.

### Step 1: round with BigDecimal and the configured mode

In `VatCalculator`, replace `vat`:

```java
    public BigDecimal vat(BigDecimal net, BigDecimal vatRate) {
        return net.multiply(vatRate).setScale(2, roundingMode);
    }
```

`multiply` of two `BigDecimal`s is exact (`6.70 x 0.15 = 1.0050`). `setScale(2, mode)` is the one
place where it is rounded. `./check 5` prints 3 of 5, and the credit note now cancels the invoice.

### Step 2: one rule for the whole invoice

Replace `quote`:

```java
    public Quote quote(List<Line> lines, int discountPercent, BigDecimal vatRate, VatRounding rounding) {
        List<QuotedLine> quoted = new ArrayList<>();
        BigDecimal net = BigDecimal.ZERO;
        BigDecimal vatOfTheLines = BigDecimal.ZERO;
        for (Line line : lines) {
            BigDecimal lineNet = line.unitPrice().multiply(BigDecimal.valueOf(line.quantity()));
            lineNet = lineNet.subtract(InvoiceMath.percentOf(lineNet, discountPercent));
            net = net.add(lineNet);
            if (rounding == VatRounding.PER_LINE) {
                BigDecimal lineVat = vat(lineNet, vatRate);
                vatOfTheLines = vatOfTheLines.add(lineVat);
                quoted.add(new QuotedLine(line.description(), line.unitPrice(), line.quantity(),
                        lineNet, lineVat, lineNet.add(lineVat)));
            } else {
                quoted.add(new QuotedLine(line.description(), line.unitPrice(), line.quantity(), lineNet, null, null));
            }
        }
        BigDecimal vat = rounding == VatRounding.PER_LINE ? vatOfTheLines : vat(net, vatRate);
        return new Quote(quoted, net, vat, net.add(vat));
    }
```

`PER_LINE`: the invoice VAT **is** the sum of the rounded lines. `ON_TOTAL`: the VAT is rounded once
and the lines show none. The `stripTrailingZeros()` is gone too.

### After

Run `./demo --scenario vat`:

```
ON_TOTAL   POST /api/invoices/quote  {"vatRate":"0.20","vatRounding":"ON_TOTAL",...}
                  net      vat    gross
  Espresso       0.99        -        -
  Espresso       0.99        -        -
  Espresso       0.99        -        -
  invoice        2.97     0.59     3.56

Invoice      1 x  9.90 at 15%: VAT 1.49   (exactly 1.485)
Credit note  1 x -9.90 at 15%: VAT -1.49   (exactly -1.485)
Together:                      VAT 0.00

RESULT: OK. PER_LINE 0.60 (the lines add up), ON_TOTAL 0.59, and the credit note cancels the invoice exactly.
```

`./check 5` prints 5 of 5.

### Inspect: the rounding mode

`./demo --scenario vat --rounding-mode HALF_EVEN` gives the invoice 1.48 of VAT and the credit note
-1.48. `HALF_EVEN` rounds an exact half to the even neighbour: 1.485 to 1.48, 0.135 to 0.14. Half the
halves go down and half go up, so over many roundings the error averages out: banker's rounding.
`PER_LINE` gives 0.60 with both modes, because 0.198 is not a half.

Two decisions, both explicit: **how** (`billing.vat.rounding-mode`) and **where**
(`billing.vat.rounding`, or `vatRounding` in the request). A country's tax rules may decide both.
None allows an invoice whose lines do not add up to its total.

---

## Task 6: Split a Bill Without Losing a Cent, in Any Currency

### Before

```bash
./demo --scenario split
./demo --scenario split --amount 1000 --currency JPY
```

```
     200 {"currency":"EUR","amount":100.00,"people":3,"parts":[33.33,33.33,33.33],"partsInMinorUnits":[3333,3333,3333],"sumOfParts":99.99}
RESULT: OFF BY 0.01. The parts add up to 99.99, the bill is 100.00.

     200 {"currency":"JPY","amount":1000,"people":3,"parts":[333.33,333.33,333.33],"partsInMinorUnits":[33333,33333,33333],"sumOfParts":999.99}
RESULT: OFF BY 0.01. The parts add up to 999.99, the bill is 1000.
RESULT: WRONG DECIMALS. JPY has 0 decimals, but a part is 333.33.
```

Rounding each part on its own throws the remainder away. And 2 decimals is a euro fact: the yen has
no minor unit, the Bahraini dinar has 1,000 fils.

### Step 1: MinorUnits

Replace `MinorUnits.java`:

```java
package com.amigoscode.money.money;

import java.math.BigDecimal;
import java.util.Currency;

public final class MinorUnits {

    private MinorUnits() {
    }

    public static long toMinor(BigDecimal amount, Currency currency) {
        return amount.movePointRight(decimals(currency)).longValueExact();
    }

    public static BigDecimal fromMinor(long minor, Currency currency) {
        return BigDecimal.valueOf(minor, decimals(currency));
    }

    private static int decimals(Currency currency) {
        int decimals = currency.getDefaultFractionDigits();
        if (decimals < 0) {
            throw new IllegalArgumentException(currency.getCurrencyCode() + " is not a currency you can pay with");
        }
        return decimals;
    }
}
```

`Currency.getDefaultFractionDigits()` is 2 for EUR, 0 for JPY, 3 for BHD (and -1 for `XAU`, gold).
The old code did `(long) (amount.doubleValue() * 100)`: `19.99 * 100` is `1998.9999999999998`, so
1998. `./check 6` prints 3 of 7: the three `MinorUnits` tests pass.

### Step 2: BillSplitter

Replace `BillSplitter.java`:

```java
package com.amigoscode.money.split;

import com.amigoscode.money.money.MinorUnits;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Currency;
import java.util.List;

public final class BillSplitter {

    private BillSplitter() {
    }

    public static List<BigDecimal> split(BigDecimal amount, Currency currency, int people) {
        if (people < 1) {
            throw new IllegalArgumentException("people must be at least 1");
        }
        long total = MinorUnits.toMinor(amount, currency);
        long each = Math.floorDiv(total, people);
        long remainder = Math.floorMod(total, people);
        List<BigDecimal> parts = new ArrayList<>();
        for (int i = 0; i < people; i++) {
            long part = i < remainder ? each + 1 : each;
            parts.add(MinorUnits.fromMinor(part, currency));
        }
        return parts;
    }
}
```

10000 cents / 3 is 3333, remainder 1: the first person pays one cent more. Integer division says
exactly how many cents are left over. (`floorDiv` and `floorMod` keep it right for negative amounts.)

### After

```bash
./demo --scenario split --amount 1000 --currency JPY
./demo --scenario split --amount 10.000 --currency BHD
```

```
     200 {"currency":"JPY","amount":1000,"people":3,"parts":[334,333,333],"partsInMinorUnits":[334,333,333],"sumOfParts":1000}
RESULT: OK. 334 + 333 + 333 = 1000 JPY.
RESULT: OK. 3.334 + 3.333 + 3.333 = 10.000 BHD.
```

`./check 6` prints 7 of 7.

### Inspect: and 12.345 euros?

`./demo --scenario split --amount 12.345` answers `500 Internal Server Error`. `longValueExact()`
refused 1234.5 cents: the right decision in the wrong place, because the mistake is the client's.
Task 7 turns it into a 400.

---

## Task 7: Fix the JSON

### Before

Run `./demo --scenario json`:

```
Payment of "0.10":  "amount" is sent as a JSON number: 0.10
Payment of "12345678901234567.89":  "amount" on the wire: 12345678901234567.89
                                        JavaScript's JSON.parse reads: 12345678901234568
Quote of 80.00 + 25% VAT:  "gross" on the wire: 100.00
Payment of 0.30000000000000004 (what 0.1 + 0.2 gives in JavaScript): 201, stored in Postgres as 0.30

RESULT: MONEY AS JSON NUMBERS. A JavaScript client reads every JSON number as a 64-bit double.
RESULT: PRECISION LOST. 12345678901234567.89 was sent, a JavaScript client reads 12345678901234568.
RESULT: ACCEPTED 0.30000000000000004. The API took an amount with 17 decimals and stored 0.30.
```

In `start/` as it came, the server itself sent `"amount":1.2345678901234568E16`, and the run also
printed `RESULT: EXPONENT. The invoice total went out as 1E+2.`

- Jackson writes a `BigDecimal` as a JSON number with its scale. The server is right now, but JSON
  has one number type, and JavaScript reads it into a double.
- The `1E+2` came from the `stripTrailingZeros()` that Task 5 removed: Jackson writes
  `BigDecimal.toString()`, which uses an exponent when the scale is negative.
- A new payment answers `"refunded":0`: `BigDecimal.ZERO` has scale 0. The format of an amount
  should not depend on how it was computed.

### Step 1: AmountFormat

Create `src/main/java/com/amigoscode/money/money/AmountFormat.java`:

```java
package com.amigoscode.money.money;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Currency;

public final class AmountFormat {

    private AmountFormat() {
    }

    public static String format(BigDecimal amount, Currency currency) {
        if (amount == null) {
            return null;
        }
        return amount.setScale(currency.getDefaultFractionDigits(), RoundingMode.UNNECESSARY).toPlainString();
    }

    public static BigDecimal parse(BigDecimal amount, Currency currency, String field) {
        if (amount == null) {
            throw new IllegalArgumentException(field + " is required");
        }
        int decimals = currency.getDefaultFractionDigits();
        if (amount.stripTrailingZeros().scale() > decimals) {
            throw new IllegalArgumentException(field + " " + amount.toPlainString() + " has more decimals than "
                    + currency.getCurrencyCode() + " allows (" + decimals + ")");
        }
        return amount.setScale(decimals, RoundingMode.UNNECESSARY);
    }
}
```

`format` always gives the currency's decimals, and `toPlainString()` never uses an exponent. `parse`
accepts `"0.100"` (trailing zeros) and refuses `0.105`; `IllegalArgumentException` is already a 400
in `ApiExceptionHandler`.

### Step 2: PaymentController

Replace the two response records and the three methods:

```java
    public record PaymentResponse(long id, String amount, String refunded, String currency, PaymentStatus status) {

        static PaymentResponse from(Payment payment) {
            return new PaymentResponse(payment.getId(),
                    AmountFormat.format(payment.getAmount(), Payment.CURRENCY),
                    AmountFormat.format(payment.getRefunded(), Payment.CURRENCY),
                    Payment.CURRENCY.getCurrencyCode(), payment.getStatus());
        }
    }

    public record DailyTotalResponse(LocalDate date, int payments, String total, String currency, long payoutCents) {
    }
```

```java
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public PaymentResponse capture(@RequestBody PaymentRequest request) {
        BigDecimal amount = AmountFormat.parse(request.amount(), Payment.CURRENCY, "amount");
        return PaymentResponse.from(service.capture(amount));
    }
```

`refund` gets the same `AmountFormat.parse` line before `service.refund(id, amount)`. In
`dailyTotal`, pass `AmountFormat.format(total.total(), Payment.CURRENCY)` to `DailyTotalResponse`.
Import `com.amigoscode.money.money.AmountFormat`. The request keeps `BigDecimal amount`, so `"0.10"`
and `0.10` both work. `./check 7` prints 4 of 5: the quote still sends numbers.

### Step 3: InvoiceController and SplitController

In `InvoiceController`, the `BigDecimal` fields of `LineResponse` and `QuoteResponse` become
`String`. Check the prices that come in, and format the ones that go out:

```java
        List<VatCalculator.Line> lines = request.lines().stream()
                .map(line -> new VatCalculator.Line(line.description(),
                        AmountFormat.parse(line.unitPrice(), EUR, "unitPrice"), line.quantity()))
                .toList();

        VatCalculator.Quote quote = calculator.quote(lines, discount, request.vatRate(), rounding);

        List<LineResponse> quotedLines = quote.lines().stream()
                .map(line -> new LineResponse(line.description(), line.quantity(), money(line.unitPrice()),
                        money(line.net()), money(line.vat()), money(line.gross())))
                .toList();
        return new QuoteResponse(EUR.getCurrencyCode(), request.vatRate().toPlainString(), rounding,
                calculator.roundingMode(), discount, quotedLines, money(quote.net()), money(quote.vat()),
                money(quote.gross()));
    }

    private static String money(BigDecimal amount) {
        return AmountFormat.format(amount, EUR);
    }
```

In `SplitController`, `amount`, `parts` and `sumOfParts` in `SplitResponse` become `String` and
`List<String>`, and the method checks and formats with the bill's currency:

```java
        Currency currency = Currency.getInstance(request.currency());
        BigDecimal amount = AmountFormat.parse(request.amount(), currency, "amount");

        List<BigDecimal> parts = BillSplitter.split(amount, currency, request.people());

        BigDecimal sum = parts.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        return new SplitResponse(currency.getCurrencyCode(), AmountFormat.format(amount, currency), request.people(),
                parts.stream().map(part -> AmountFormat.format(part, currency)).toList(),
                parts.stream().map(part -> MinorUnits.toMinor(part, currency)).toList(),
                AmountFormat.format(sum, currency));
```

(The `if (amount == null)` check is gone: `parse` does it.) Import `AmountFormat` in both.

### After

Run `./demo --scenario json`:

```
     400 {"code":"BAD_REQUEST","message":"amount 0.30000000000000004 has more decimals than EUR allows (2)"}
Payment of "0.10":  "amount" is sent as a JSON string: "0.10"
Payment of "12345678901234567.89":  "amount" on the wire: "12345678901234567.89"
                                        JavaScript's JSON.parse reads: "12345678901234567.89" (a string: every digit kept)
Quote of 80.00 + 25% VAT:  "gross" on the wire: "100.00"

RESULT: OK. Money goes out as strings with 2 decimals, comes back exactly, and 0.30000000000000004 is refused with a 400.
```

`./demo --scenario split --amount 12.345` now ends in `RESULT: REFUSED. The split was answered with
400: amount 12.345 has more decimals than EUR allows (2)`, and `./check` prints 34 passes and no
failures.

### Inspect

`JSON.parse('{"a":100.00}').a` is `100` in JavaScript: the scale is gone even when the value is
right. The other safe shape is an integer of minor units with the currency, `{"amount":1999,
"currency":"EUR"}`: whole numbers are exact in a double up to 2^53, about 90 trillion euros in cents.

---

## Task 8: Compare and Choose

### Step 1 and 2: the summary, cause and fix

`./demo --scenario all` in `start/` as it came prints 13 `RESULT` lines; after every task, six lines
of `RESULT: OK`. Here is each problem, what caused it, and where you fixed it:

| RESULT | Caused by | Fixed in |
|---|---|---|
| OFF BY 0.01, DRIFT | `double` amounts and `(long) (total * 100)` | Task 2 |
| DRIFT IN POSTGRES | a `double precision` column | Task 2 |
| REFUND REFUSED | `10.0 + 9.99 > 19.99` in doubles | Task 2 |
| 4 TRAPS | `new BigDecimal(double)`, `equals`, a record key, `divide` without a scale | Task 4 |
| LINES DO NOT ADD UP, RULE IGNORED, CREDIT NOTE | rounding in two places, `Math.round` | Task 5 |
| OFF BY 0.01 (split) | rounding every part, a hard-coded 2 decimals | Task 6 |
| JSON NUMBERS, PRECISION LOST, EXPONENT, ACCEPTED | `BigDecimal` as a JSON number, no check of the scale | Task 7 |

### Step 3 and 4: long cents, and 4 decimals

With `long` cents, `Payment.amount` is a `long`, the column a `bigint`, the JSON `"amountMinor":1999`.
The total is plain `+`, safely. VAT and percentages still make fractions of a cent, so you still
decide where and how to round. Most payment provider APIs take amounts this way. For a money type that carries its currency, look at JSR 354 (`javax.money`) and
its reference implementation, Moneta.

Fuel at 1.7999 per litre: keep the price at scale 4 (`numeric(19,4)`), multiply exactly, and round
once to cents when you charge, with the mode the business chose. Rounding the price first, to 1.80,
would charge more on every litre.

### When to use which

| | `double` | `BigDecimal` | `long` minor units |
|---|---|---|---|
| Exact for 0.10 | No | Yes | Yes (10 cents) |
| Rounding | Hidden, binary | Explicit: scale + `RoundingMode` | Integer division: you handle the remainder |
| Speed and memory | Fastest | Slowest, an object per value | Fast, a primitive |
| Database | `double precision`: no | `numeric(19,2)` | `bigint` (+ currency) |
| JSON | A number: no | A string: `"19.99"` | An integer: `1999` |
| Use it for | Science, statistics. Never money | Prices, tax, interest, anything with a rate | Payment provider APIs, ledgers, high volume |

### How to say it in an interview

> "I never use `double` for money. A double is a binary fraction, so 0.10 cannot be stored
> exactly: 1,000 payments of 0.10 add up to 99.9999999999986, and a cast to cents makes that 99.99.
> In Java I use `BigDecimal`, built from a string or with `valueOf`, never from a double, and I
> compare with `compareTo`, because `equals` also compares the scale. Every division and every
> rounding gets an explicit scale and `RoundingMode`, and where to round, per line or on the total,
> is a business rule I write down and test. In Postgres the column is `numeric(19,2)`, not `real`
> or `double precision`, and I validate the scale in the API because `numeric` rounds silently. To
> split an amount I work in minor units and hand out the remainder one cent at a time, with the
> number of decimals from the currency. In JSON I send money as a string with the currency, or as
> an integer of minor units, because a JavaScript client reads every number as a double. If the
> system is high-volume or talks to payment providers, I store `long` minor units and a currency."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
