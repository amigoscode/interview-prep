# Guided Tasks — Ledger over HTTP

The same four tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/ledger-http` branch, in the order you build
it. Type it rather than paste it if you can: the point is to understand each line well enough to
explain it in an interview. Budget **about two hours** for the four tasks and the questions.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`, and use
Git Bash for the `git show` loop and the `curl` lines.

Times in the test output will differ on your machine. The test counts should match.

**Before you start (5 min)**

```bash
cd java/ledger-http
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1, Time elapsed: 0.821 s -- in com.amigoscode.ledgerhttp.LedgerAppTest
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
```

`appStartsAndStops` passes. The other test is the disabled starter test for Task 1.

**Bring in the ledger.** This project puts HTTP in front of the `Ledger` you built in the `ledger`
project. The skeleton's `Ledger.java` only throws `UnsupportedOperationException`, so every endpoint
would answer 500. Copy the five finished ledger files from the `solutions/ledger` branch. From
`java/ledger-http`:

```bash
git fetch origin
for f in Account AccountNotFoundException InsufficientFundsException Ledger TransferReceipt; do
  git show origin/solutions/ledger:java/ledger/src/main/java/com/amigoscode/ledger/$f.java \
    > src/main/java/com/amigoscode/ledger/$f.java
done
```

This guide uses those files, unchanged. They already include two fixes that matter over HTTP:
`transfer` rejects a missing account id, and the keyed transfer remembers only real attempts.
Tasks 2 and 4 show why. You can use your own finished ledger instead, but the HTTP code below needs
the same names (`AccountNotFoundException`, `InsufficientFundsException`, `TransferReceipt` and the
keyed `transfer(key, from, to, amount)`) and those two behaviours, or the tests will fail.

**Where things go.** The HTTP code goes in `src/main/java/com/amigoscode/ledgerhttp/LedgerApp.java`.
Tests go in `src/test/java/com/amigoscode/ledgerhttp/`. When a step says "add to the class", paste
the code inside the class, before its last `}`.

**Reading the test output.** Javalin logs a few `INFO` lines every time a test starts and stops a
server. Ignore them. Look for the `Tests run:` lines near the end: one per test class, then a total.

---

## Task 1: Accounts Endpoint (30 min)

**The idea:** the handler is a thin layer. It reads JSON, calls the ledger, and turns the answer
(or the exception) into a status code. It makes no decision about money.

### Step 1: the app

Replace the whole of `LedgerApp.java` with:

```java
package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.AccountNotFoundException;
import com.amigoscode.ledger.InsufficientFundsException;
import com.amigoscode.ledger.Ledger;
import com.amigoscode.ledger.TransferReceipt;
import com.fasterxml.jackson.core.JsonProcessingException;
import io.javalin.Javalin;
import io.javalin.http.Context;
import io.javalin.http.HttpStatus;

import java.math.BigDecimal;
import java.util.Map;

/**
 * The ledger behind HTTP, kept deliberately thin: parse, call the ledger, map the outcome to
 * a status code. Every rule about money lives in {@link Ledger}; if a rule shows up here it is
 * in the wrong place. Exceptions map to statuses in one spot so no handler repeats it.
 */
public final class LedgerApp {

    private final Ledger ledger;

    public LedgerApp(Ledger ledger) {
        this.ledger = ledger;
    }

    /** Build the app without starting it, so tests can start it on any port. */
    public Javalin javalin() {
        Javalin app = Javalin.create(config -> config.showJavalinBanner = false);

        app.post("/accounts", this::openAccount);
        app.get("/accounts/{id}", this::getAccount);

        app.exception(AccountNotFoundException.class, (e, ctx) -> error(ctx, HttpStatus.NOT_FOUND, e));
        app.exception(IllegalArgumentException.class, (e, ctx) -> error(ctx, HttpStatus.BAD_REQUEST, e));
        app.exception(NumberFormatException.class, (e, ctx) -> error(ctx, HttpStatus.BAD_REQUEST, e));
        // Not JSON, or the wrong shape: the client's fault, so 400, not a 500 with a stack trace.
        app.exception(JsonProcessingException.class,
            (e, ctx) -> ctx.status(HttpStatus.BAD_REQUEST).json(Map.of("error", "malformed request body")));
        return app;
    }

    public record OpenAccountRequest(String id, String openingBalance) { }
    public record AccountResponse(String id, String balance) { }

    private void openAccount(Context ctx) {
        OpenAccountRequest req = ctx.bodyAsClass(OpenAccountRequest.class);
        ledger.open(req.id(), money(req.openingBalance()));
        ctx.status(HttpStatus.CREATED).json(new AccountResponse(req.id(), ledger.balance(req.id()).toPlainString()));
    }

    private void getAccount(Context ctx) {
        String id = ctx.pathParam("id");
        ctx.json(new AccountResponse(id, ledger.balance(id).toPlainString()));
    }

    private static BigDecimal money(String value) {
        if (value == null) throw new IllegalArgumentException("amount is required");
        return new BigDecimal(value);
    }

    private static void error(Context ctx, HttpStatus status, Exception e) {
        ctx.status(status).json(Map.of("error", e.getMessage() == null ? status.getMessage() : e.getMessage()));
    }

    public static void main(String[] args) {
        Ledger ledger = new Ledger();
        ledger.open("A", new BigDecimal("100.00"));
        ledger.open("B", new BigDecimal("50.00"));
        new LedgerApp(ledger).javalin().start(7070);
        System.out.println("Try: curl -s localhost:7070/accounts/A");
    }
}
```

Line by line:

- `Javalin.create(...)` builds the server. `javalin()` does not start it, so a test can start it
  on any free port and `main` can start it on 7070.
- `app.post` and `app.get` connect a path to a handler. `{id}` is a path parameter, read with
  `ctx.pathParam("id")`.
- `app.exception(...)` is the **one place** where exceptions become status codes. The handlers
  never catch anything. `openAccount` calls `ledger.open`; if the id is taken, the ledger throws
  `IllegalArgumentException` and Javalin answers 400 for us.
- `NumberFormatException` is what `new BigDecimal("lots")` throws. Its own line makes it plain that
  a bad number is the client's mistake: 400.
- `JsonProcessingException` is what Jackson throws when the body is not JSON, or has the wrong
  shape (an object where a string should be). Without that line Javalin answers **500 Server
  Error** for a client's typo. A 500 says "our bug", and it wakes someone up at night.
- The records are the JSON shapes. Jackson reads the body into `OpenAccountRequest` and writes
  `AccountResponse` back out.
- **Money is a `String` in both records, never a number.** Many JSON clients (JavaScript, for one)
  read every number as a `double`, and `0.1 + 0.2` is not `0.3` in a `double`. As text, `"100.10"`
  reaches `new BigDecimal("100.10")` exactly. On the way out, `toPlainString()` turns
  `new BigDecimal("1E+3")` into `"1000"`; `toString()` would send `"1E+3"`.
- `money(null)` throws: a missing amount is a 400, not a `NullPointerException` (500).
- `main` opens accounts A and B so you have something to `curl`. `InsufficientFundsException` and
  `TransferReceipt` are imported for Tasks 2 and 4.

### Step 2: switch on the starter test

In `LedgerAppTest.java`, delete the line `@Disabled("story 1: remove this line to begin")`.

### Step 3: an end-to-end test

Create `LedgerAppEndToEndTest.java`:

```java
package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.Ledger;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/** Story 3, part two, and story 4: the real ledger behind the real server. */
class LedgerAppEndToEndTest {

    Javalin app;
    HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        app = new LedgerApp(new Ledger()).javalin().start(0);
    }

    @AfterEach
    void stop() {
        app.stop();
    }

    @Test
    void duplicateAccountIs400AndUnknownIs404() throws Exception {
        post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"1\"}", null);
        assertThat(post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"1\"}", null).statusCode()).isEqualTo(400);
        assertThat(get("/accounts/Z").statusCode()).isEqualTo(404);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String json, String idempotencyKey) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
        if (idempotencyKey != null) b.header("Idempotency-Key", idempotencyKey);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + app.port() + path);
    }
}
```

The real `Ledger` behind the real server. `start(0)` asks the operating system for a free port and
`app.port()` tells you which one it got, so the test never clashes with anything else on your
machine. The `post` helper takes an `idempotencyKey`; it stays `null` until Task 4.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.534 s -- in com.amigoscode.ledgerhttp.LedgerAppEndToEndTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.472 s -- in com.amigoscode.ledgerhttp.LedgerAppTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
```

3 tests: the two in `LedgerAppTest` and the new one.

### Try it with curl

Run `LedgerApp.main` from your IDE. In another terminal (`-w` prints the status code after the body):

```bash
curl -s -w ' %{http_code}\n' localhost:7070/accounts/A
curl -s -w ' %{http_code}\n' -X POST localhost:7070/accounts -H 'Content-Type: application/json' -d '{"id":"C","openingBalance":"25.50"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/accounts -H 'Content-Type: application/json' -d '{"id":"C","openingBalance":"25.50"}'
curl -s -w ' %{http_code}\n' localhost:7070/accounts/Z
curl -s -w ' %{http_code}\n' -X POST localhost:7070/accounts -H 'Content-Type: application/json' -d '{"id":"D","openingBalance":"-5"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/accounts -H 'Content-Type: application/json' -d '{"id":"D","openingBalance":"ten"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/accounts -H 'Content-Type: application/json' -d 'not json'
```

```
{"id":"A","balance":"100.00"} 200
{"id":"C","balance":"25.50"} 201
{"error":"account already exists: C"} 400
{"error":"no such account: Z"} 404
{"error":"opening balance must not be negative"} 400
{"error":"Character t is neither a decimal digit number, decimal point, nor \"e\" notation exponential mark."} 400
{"error":"malformed request body"} 400
```

Every error has a JSON body and the right code, and not one handler has a `try`. The negative
balance is refused by the ledger, not by the handler. Stop the app before you go on.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them, and they start the app on a free port themselves:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.335 s -- in com.amigoscode.ledgerhttp.Task1AccountsEndpointCheck
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Thin handler: parse, call the ledger, answer. The rules stay in the ledger.
- Exceptions become status codes in one place.
- Money travels as a string and is turned into `BigDecimal` at the door.
- A bad request is a 400. A 500 should only ever mean a bug on the server.

---

## Task 2: Transfers Endpoint (20 min)

**The idea:** the same pattern again. One new route, one new exception mapping, and no new rule in
the handler.

### Step 1: the route

In `LedgerApp.java`, make four additions.

In `javalin()`, below the `app.get(...)` line:

```java
        app.post("/transfers", this::transfer);
```

Below the `AccountNotFoundException` line:

```java
        app.exception(InsufficientFundsException.class, (e, ctx) -> error(ctx, HttpStatus.UNPROCESSABLE_CONTENT, e));
```

Between the two records:

```java
    public record TransferRequest(String from, String to, String amount) { }
```

And above `money(...)`:

```java
    private void transfer(Context ctx) {
        TransferRequest req = ctx.bodyAsClass(TransferRequest.class);
        ledger.transfer(req.from(), req.to(), money(req.amount()));
        ctx.json(Map.of("status", "ok"));
    }
```

Why three different codes:

| Status | Means | Here |
|---|---|---|
| 400 Bad Request | The request itself is wrong; sending it again will never work | `"lots"`, `-5`, a missing field, A to A |
| 404 Not Found | The thing you named does not exist | account Z |
| 422 Unprocessable Content | The request is fine, but the business says no right now | not enough money |

A 422 can succeed later, after a deposit. A 400 never will. A client needs to know the difference.

### Step 2: the tests

In `LedgerAppEndToEndTest.java`, add this test **above** `duplicateAccountIs400AndUnknownIs404`:

```java
    @Test
    void openTransferAndRead() throws Exception {
        assertThat(post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}", null).statusCode()).isEqualTo(201);
        assertThat(post("/accounts", "{\"id\":\"B\",\"openingBalance\":\"0\"}", null).statusCode()).isEqualTo(201);
        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}", null).statusCode()).isEqualTo(200);

        assertThat(get("/accounts/A").body()).contains("\"balance\":\"70.00\"");
        assertThat(get("/accounts/B").body()).contains("\"balance\":\"30.00\"");
    }
```

And this one **below** `duplicateAccountIs400AndUnknownIs404`, just above the helpers:

```java
    @Test
    void aMissingAccountIdIs400NotA500() throws Exception {
        post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}", null);

        assertThat(post("/transfers", "{\"to\":\"A\",\"amount\":\"1\"}", null).statusCode()).isEqualTo(400);
        assertThat(post("/transfers", "{\"from\":\"A\",\"amount\":\"1\"}", "req-11").statusCode()).isEqualTo(400);
    }
```

The second request already sends an `Idempotency-Key`. The app ignores it for now; in Task 4 it
makes sure the keyed route gives the same 400.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.532 s -- in com.amigoscode.ledgerhttp.LedgerAppEndToEndTest
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.453 s -- in com.amigoscode.ledgerhttp.LedgerAppTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
```

### Break it on purpose

What if a client leaves out `from`? Nothing in the handler checks it, and nothing should: the
ledger does, next to its other input rules. The ledger you copied starts `transfer` like this:

```java
    public void transfer(String fromId, String toId, BigDecimal amount) {
        requirePositive(amount);
        requireId(fromId);
        requireId(toId);
        if (fromId.equals(toId)) {
            throw new IllegalArgumentException("cannot transfer to the same account");
        }
```

(`requireId` is the private helper `open` uses too.) See what those two lines are worth: delete
them and run the tests.

```
[ERROR] Failures: 
[ERROR]   LedgerAppEndToEndTest.aMissingAccountIdIs400NotA500:53 
expected: 400
 but was: 500
[ERROR] Tests run: 5, Failures: 1, Errors: 0, Skipped: 0
```

The server log above it shows why:

```
[JettyServerThreadPool-38] WARN io.javalin.Javalin - Uncaught exception
java.lang.NullPointerException: Cannot invoke "String.equals(Object)" because "fromId" is null
	at com.amigoscode.ledger.Ledger.transfer(Ledger.java:62)
	at com.amigoscode.ledgerhttp.LedgerApp.transfer(LedgerApp.java:63)
```

Nothing told the client "you forgot `from`". It got a 500, as if the server were broken. Put the
two lines back.

### Try it with curl

Run `LedgerApp.main` again (A has 100.00, B has 50.00):

```bash
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"B","amount":"30.00"}'
curl -s -w ' %{http_code}\n' localhost:7070/accounts/A
curl -s -w ' %{http_code}\n' localhost:7070/accounts/B
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"B","amount":"500.00"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"Z","amount":"1.00"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"B","amount":"lots"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"B","amount":"-5"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"A","amount":"5"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"to":"B","amount":"5"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -d '{"from":"A","to":"B"}'
```

```
{"status":"ok"} 200
{"id":"A","balance":"70.00"} 200
{"id":"B","balance":"80.00"} 200
{"error":"insufficient funds in A"} 422
{"error":"no such account: Z"} 404
{"error":"Character l is neither a decimal digit number, decimal point, nor \"e\" notation exponential mark."} 400
{"error":"amount must be positive"} 400
{"error":"cannot transfer to the same account"} 400
{"error":"id must not be blank"} 400
{"error":"amount is required"} 400
```

Look at `transfer` again: it has no `if`. "Amount must be positive", "not the same account", "enough
money" and "account exists" all come from the ledger. That is the trap the interviewer is
watching for (see "Tips for Interviewers" in `INTERVIEW_TASKS.md`). Stop the app.

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.180 s -- in com.amigoscode.ledgerhttp.Task2TransfersEndpointCheck
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- 400, 404 and 422 tell the client three different things. Pick on purpose.
- Input rules live in the domain, so every caller (HTTP, a batch job, a test) gets them.
- Every `NullPointerException` a client can trigger is a 400 you forgot.

---

## Task 3: Handler Tests With Mockito (30 min)

**The idea:** the end-to-end tests prove the whole thing works. Now test the HTTP layer **alone**,
with a fake ledger. You check two things: the handler passes the right values to the ledger, and it
turns each answer from the ledger into the right status. You do **not** test the money rules
again: the ledger's own tests do that.

### Step 1: retire the starter test

Delete `LedgerAppTest.java`. Both its tests live on: every test below starts and stops the app, and
both new classes check the 404.

### Step 2: the handler tests

Create `LedgerAppHandlerTest.java`:

```java
package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.AccountNotFoundException;
import com.amigoscode.ledger.InsufficientFundsException;
import com.amigoscode.ledger.Ledger;
import com.amigoscode.ledger.TransferReceipt;
import io.javalin.Javalin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Story 3, part one: handlers against a mocked Ledger. This is the Mockito the interview asks
 * for: stub what the collaborator returns, verify what the handler passed to it, and never
 * test the ledger's rules twice.
 */
@ExtendWith(MockitoExtension.class)
class LedgerAppHandlerTest {

    @Mock Ledger ledger;
    Javalin app;
    HttpClient http = HttpClient.newHttpClient();

    @BeforeEach
    void start() {
        app = new LedgerApp(ledger).javalin().start(0);
    }

    @AfterEach
    void stop() {
        app.stop();
    }

    @Test
    void getAccountReturnsBalanceFromLedger() throws Exception {
        when(ledger.balance("A")).thenReturn(new BigDecimal("100.00"));

        HttpResponse<String> res = get("/accounts/A");

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"id\":\"A\"").contains("\"balance\":\"100.00\"");
    }

    @Test
    void moneyIsAPlainStringNeverScientificNotation() throws Exception {
        when(ledger.balance("A")).thenReturn(new BigDecimal("1E+3"));

        assertThat(get("/accounts/A").body()).contains("\"balance\":\"1000\"");
    }

    @Test
    void unknownAccountIs404() throws Exception {
        when(ledger.balance("nope")).thenThrow(new AccountNotFoundException("nope"));

        assertThat(get("/accounts/nope").statusCode()).isEqualTo(404);
    }

    @Test
    void openAccountCallsLedgerAndReturns201() throws Exception {
        when(ledger.balance("A")).thenReturn(new BigDecimal("100.00"));

        HttpResponse<String> res = post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}");

        assertThat(res.statusCode()).isEqualTo(201);
        verify(ledger).open("A", new BigDecimal("100.00"));
    }

    @Test
    void transferPassesArgumentsThrough() throws Exception {
        HttpResponse<String> res = post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}");

        assertThat(res.statusCode()).isEqualTo(200);
        verify(ledger).transfer("A", "B", new BigDecimal("30.00"));
    }

    @Test
    void transferToUnknownAccountIs404() throws Exception {
        doThrow(new AccountNotFoundException("Z")).when(ledger).transfer(eq("A"), eq("Z"), any());

        HttpResponse<String> res = post("/transfers", "{\"from\":\"A\",\"to\":\"Z\",\"amount\":\"1\"}");

        assertThat(res.statusCode()).isEqualTo(404);
        assertThat(res.body()).contains("no such account: Z");
    }

    @Test
    void insufficientFundsIs422() throws Exception {
        doThrow(new InsufficientFundsException("A")).when(ledger).transfer(eq("A"), eq("B"), any());

        HttpResponse<String> res = post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"999\"}");

        assertThat(res.statusCode()).isEqualTo(422);
        assertThat(res.body()).contains("insufficient funds");
    }

    @Test
    void badAmountIs400() throws Exception {
        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"lots\"}").statusCode()).isEqualTo(400);
        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"B\"}").statusCode()).isEqualTo(400);
    }

    @Test
    void ledgerRulesAreNotDuplicatedInTheHandler() throws Exception {
        // A negative amount reaches the ledger, which is where the rule lives; the handler only maps its answer.
        doThrow(new IllegalArgumentException("amount must be positive")).when(ledger).transfer(eq("A"), eq("B"), eq(new BigDecimal("-1")));

        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"-1\"}").statusCode()).isEqualTo(400);
    }

    @Test
    void malformedBodyIs400AndNeverReachesTheLedger() throws Exception {
        assertThat(post("/transfers", "not json").statusCode()).isEqualTo(400);
        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":{}}").statusCode()).isEqualTo(400);
        assertThat(post("/accounts", "").statusCode()).isEqualTo(400);
        verifyNoInteractions(ledger);
    }

    private HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String json) throws Exception {
        return post(path, json, null);
    }

    private HttpResponse<String> post(String path, String json, String idempotencyKey) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
        if (idempotencyKey != null) b.header("Idempotency-Key", idempotencyKey);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + app.port() + path);
    }
}
```

How it works:

- `@ExtendWith(MockitoExtension.class)` and `@Mock Ledger ledger` give each test a fresh fake
  `Ledger`. Every method returns `null` (or does nothing) until you tell it otherwise.
- **Stub** what the ledger returns: `when(ledger.balance("A")).thenReturn(...)`, or for a `void`
  method, `doThrow(...).when(ledger).transfer(...)`.
- **Verify** what the handler passed: `verify(ledger).transfer("A", "B", new BigDecimal("30.00"))`.
  If the handler swapped `from` and `to`, or lost the cents, this fails.
- `ledgerRulesAreNotDuplicatedInTheHandler` is the most important one. The mock throws "amount must
  be positive" for `-1`, exactly as the real ledger would. The test only checks that the handler
  maps it to 400. Where the rule lives is the ledger's business.
- `malformedBodyIs400AndNeverReachesTheLedger` ends with `verifyNoInteractions(ledger)`: a broken
  body must be stopped before anything touches money.
- `TransferReceipt` and the three-argument `post` helper are for Task 4.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.544 s -- in com.amigoscode.ledgerhttp.LedgerAppEndToEndTest
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.562 s -- in com.amigoscode.ledgerhttp.LedgerAppHandlerTest
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
```

13 tests: 3 end-to-end, 10 handler. The handler tests never open an account.

### Break it on purpose: a rule in the handler

The interviewer's trap is a rule copied into the handler. Fall into it. In `transfer`, right after
the `bodyAsClass` line, add:

```java
        if (new BigDecimal(req.amount()).signum() <= 0) throw new IllegalArgumentException("amount must be positive");
```

Run the tests:

```
[ERROR] Failures: 
[ERROR]   LedgerAppHandlerTest.badAmountIs400:116 
expected: 400
 but was: 500
[ERROR] Errors: 
[ERROR]   LedgerAppHandlerTest.ledgerRulesAreNotDuplicatedInTheHandler » UnnecessaryStubbing 
Unnecessary stubbings detected.
Clean & maintainable test code requires zero unnecessary code.
Following stubbings are unnecessary (click to navigate to relevant line of code):
  1. -> at com.amigoscode.ledgerhttp.LedgerAppHandlerTest.ledgerRulesAreNotDuplicatedInTheHandler(LedgerAppHandlerTest.java:122)
Please remove unnecessary stubbings or use 'lenient' strictness. More info: javadoc for UnnecessaryStubbingException class.
[ERROR] Tests run: 13, Failures: 1, Errors: 1, Skipped: 0
```

Two tests fail, for two different reasons.

- `ledgerRulesAreNotDuplicatedInTheHandler`: for `-1` the client still gets a 400, so a test that
  only checked the status would pass. Mockito catches it anyway. The stub for `-1` was never used,
  because the handler answered before it called the ledger. Mockito's **strict stubs** (the default
  with `MockitoExtension`) fail a test that sets up a stub nobody uses. So this test really says
  "the rule must not be in the handler".
- `badAmountIs400`: the copied rule brought a new bug with it. When the amount is missing,
  `new BigDecimal(null)` throws a `NullPointerException` before `money(...)` can say "amount is
  required". A 500.

A copied rule is one more place to get it wrong. Delete the line.

### Break it on purpose: no JSON mapping

Delete the `JsonProcessingException` mapping (the comment and the two lines under it) and run again:

```
[ERROR] Failures: 
[ERROR]   LedgerAppHandlerTest.malformedBodyIs400AndNeverReachesTheLedger:129 
expected: 400
 but was: 500
[ERROR] Tests run: 13, Failures: 1, Errors: 0, Skipped: 0
```

The first request gets a 500. Put it back.

### Check it

Your handler tests are the work in this task, and no check can grade them. The one check here is
the rule they must prove: a malformed body is 400 and never reaches the ledger.

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.324 s -- in com.amigoscode.ledgerhttp.Task3HandlerTestsCheck
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Stub what the collaborator returns. Verify what you passed to it.
- A mock test checks the layer under test, not the layer underneath.
- Strict stubs turn an unused stub into a failure, and that can prove a rule is *not* in the handler.
- `start(0)` plus `app.port()`: tests never fight over a port.

---

## Task 4: Idempotent Transfers Over HTTP (25 min)

**The idea:** a client sends a transfer, the network drops the answer, and the client sends it
again. Without protection, the money moves twice. The client puts a unique `Idempotency-Key` header
on the request. The same key always gets the first answer back, and the money moves once.

The ledger already does the hard part: `transfer(key, from, to, amount)` keeps a map from key to
`TransferReceipt`, and `computeIfAbsent` makes "look up the key, else transfer and remember" one
atomic step. Two retries racing each other still move the money once (the `ledger` project tests
that with eight threads).

### Step 1: the handler

In `LedgerApp.java`, replace the `transfer` method with:

```java
    /**
     * Story 4: an Idempotency-Key header routes through the ledger's keyed transfer, so a
     * retried request (a client that timed out and sent again) cannot move money twice. In
     * production that key-to-receipt map lives in Postgres or Redis with a TTL, not in memory.
     */
    private void transfer(Context ctx) {
        TransferRequest req = ctx.bodyAsClass(TransferRequest.class);
        String key = ctx.header("Idempotency-Key");
        if (key == null || key.isBlank()) {
            ledger.transfer(req.from(), req.to(), money(req.amount()));
            ctx.json(Map.of("status", "ok"));
            return;
        }
        TransferReceipt receipt = ledger.transfer(key, req.from(), req.to(), money(req.amount()));
        if (receipt.succeeded()) {
            ctx.json(Map.of("status", "ok", "idempotencyKey", key));
        } else {
            ctx.status(HttpStatus.UNPROCESSABLE_CONTENT).json(Map.of("error", receipt.reason(), "idempotencyKey", key));
        }
    }
```

No key (or a blank one): the plain transfer, as before. With a key: the keyed transfer. A failed
receipt is a 422 with the reason that was remembered.

Read the keyed transfer in the `Ledger.java` you copied. Nothing to change, but one line matters
for this task:

```java
    /**
     * Story 4, idempotency key. The first call with a key performs the transfer and records
     * the outcome; every later call with the same key returns that outcome without touching
     * balances. computeIfAbsent makes "check the key, then transfer" a single atomic step, so
     * two replays racing each other still move money once.
     *
     * <p>Only a transfer that was really attempted is remembered: success, or not enough money.
     * A bad request (bad amount, same account, unknown account) throws as it does without a
     * key, so the caller gets the same error either way, and computeIfAbsent stores nothing
     * when its function throws.
     */
    public TransferReceipt transfer(String idempotencyKey, String fromId, String toId, BigDecimal amount) {
        requireId(idempotencyKey);
        return receipts.computeIfAbsent(idempotencyKey, key -> {
            try {
                transfer(fromId, toId, amount);
                return TransferReceipt.success(key);
            } catch (InsufficientFundsException e) {
                return TransferReceipt.failure(key, e.getMessage());
            }
        });
    }
```

Look at the `catch`: it catches **only** `InsufficientFundsException`. That is the one failure that
is a real attempt: the request was fine and the ledger said no. A bad request (unknown account,
`-1`, A to A) is not caught, so it throws exactly as it does without a key, and the exception
mappings from Task 1 give it the same 404 or 400. `computeIfAbsent` stores nothing when its
function throws, so a retry after the client fixes its mistake really runs. This is what Stripe
does too: a request that fails validation is not saved against its key. You will see below what
happens when the `catch` is wider.

### Step 2: the end-to-end tests

In `LedgerAppEndToEndTest.java`, add these three below `duplicateAccountIs400AndUnknownIs404`:

```java
    @Test
    void idempotencyKeyStopsARetriedTransferFromMovingMoneyTwice() throws Exception {
        post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}", null);
        post("/accounts", "{\"id\":\"B\",\"openingBalance\":\"0\"}", null);

        String body = "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}";
        assertThat(post("/transfers", body, "req-42").statusCode()).isEqualTo(200);
        assertThat(post("/transfers", body, "req-42").statusCode()).isEqualTo(200); // the client retried
        assertThat(post("/transfers", body, "req-42").statusCode()).isEqualTo(200);

        assertThat(get("/accounts/A").body()).contains("\"balance\":\"70.00\"");
        assertThat(get("/accounts/B").body()).contains("\"balance\":\"30.00\"");
    }

    @Test
    void aFailedKeyedTransferReplaysItsFailure() throws Exception {
        post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"10.00\"}", null);
        post("/accounts", "{\"id\":\"B\",\"openingBalance\":\"0\"}", null);

        String body = "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}";
        assertThat(post("/transfers", body, "req-7").statusCode()).isEqualTo(422);
        // A now has 60.00, enough for the transfer, so only the remembered answer can still say 422.
        post("/accounts", "{\"id\":\"C\",\"openingBalance\":\"50.00\"}", null);
        assertThat(post("/transfers", "{\"from\":\"C\",\"to\":\"A\",\"amount\":\"50.00\"}", null).statusCode()).isEqualTo(200);
        assertThat(post("/transfers", body, "req-7").statusCode()).isEqualTo(422); // still the first answer

        assertThat(get("/accounts/A").body()).contains("\"balance\":\"60.00\"");
        assertThat(get("/accounts/B").body()).contains("\"balance\":\"0\"");
    }

    @Test
    void aKeyedTransferKeepsTheStatusCodesAndRemembersOnlyRealAttempts() throws Exception {
        post("/accounts", "{\"id\":\"A\",\"openingBalance\":\"100.00\"}", null);

        String body = "{\"from\":\"A\",\"to\":\"Z\",\"amount\":\"30.00\"}";
        assertThat(post("/transfers", body, "req-9").statusCode()).isEqualTo(404); // same as without a key
        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"Z\",\"amount\":\"-1\"}", "req-10").statusCode()).isEqualTo(400);

        // Nothing was attempted, so nothing was remembered: once Z exists, the retry goes through.
        post("/accounts", "{\"id\":\"Z\",\"openingBalance\":\"0\"}", null);
        assertThat(post("/transfers", body, "req-9").statusCode()).isEqualTo(200);
        assertThat(get("/accounts/Z").body()).contains("\"balance\":\"30.00\"");
    }
```

Look at the middle one closely. A starts with 10.00 and the keyed transfer of 30.00 fails. Then C
sends A **50.00**, so A has 60.00: enough. Only a remembered answer can still say 422 now. If C sent
less, say 0.01, A would still be short and the replay would fail for the plain reason, with or
without a key. The test would pass even if idempotency did not exist.

### Step 3: the handler tests

In `LedgerAppHandlerTest.java`, add these three below `malformedBodyIs400AndNeverReachesTheLedger`:

```java
    @Test
    void idempotencyKeyGoesToTheKeyedTransfer() throws Exception {
        when(ledger.transfer("req-1", "A", "B", new BigDecimal("30.00"))).thenReturn(new TransferReceipt("req-1", true, null));

        HttpResponse<String> res = post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}", "req-1");

        assertThat(res.statusCode()).isEqualTo(200);
        assertThat(res.body()).contains("\"idempotencyKey\":\"req-1\"");
    }

    @Test
    void aRememberedFailureIs422WithItsReason() throws Exception {
        when(ledger.transfer("req-2", "A", "B", new BigDecimal("999")))
            .thenReturn(new TransferReceipt("req-2", false, "insufficient funds in A"));

        HttpResponse<String> res = post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"999\"}", "req-2");

        assertThat(res.statusCode()).isEqualTo(422);
        assertThat(res.body()).contains("insufficient funds in A");
    }

    @Test
    void aBlankKeyMeansNoKey() throws Exception {
        assertThat(post("/transfers", "{\"from\":\"A\",\"to\":\"B\",\"amount\":\"30.00\"}", " ").statusCode()).isEqualTo(200);
        verify(ledger).transfer("A", "B", new BigDecimal("30.00"));
    }
```

`TransferReceipt` is a public record, so the test builds one with its constructor.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.622 s -- in com.amigoscode.ledgerhttp.LedgerAppEndToEndTest
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.624 s -- in com.amigoscode.ledgerhttp.LedgerAppHandlerTest
[INFO] Tests run: 19, Failures: 0, Errors: 0, Skipped: 0
```

19 tests: 6 end-to-end, 13 handler. You now have exactly the `solutions/ledger-http` code.

### Break it on purpose

**Remember every failure.** An earlier version of `solutions/ledger` turned every failure into a
receipt. In `Ledger.java`, widen the `catch` to what it had:

```java
            } catch (InsufficientFundsException | AccountNotFoundException | IllegalArgumentException e) {
```

```
[ERROR] Failures: 
[ERROR]   LedgerAppEndToEndTest.aKeyedTransferKeepsTheStatusCodesAndRemembersOnlyRealAttempts:84 
expected: 404
 but was: 422
[ERROR]   LedgerAppEndToEndTest.aMissingAccountIdIs400NotA500:98 
expected: 400
 but was: 422
[ERROR] Tests run: 19, Failures: 2, Errors: 0, Skipped: 0
```

With a key, the unknown account came back as **422**, not 404, and the missing `from` as 422, not
400. The same request got a different status depending on a header. Worse, that 422 would be
remembered for ever, for a request that never moved money. Put `catch (InsufficientFundsException e)`
back.

**No idempotency at all.** In the keyed `transfer`, change
`receipts.computeIfAbsent(idempotencyKey, key -> {` to
`receipts.compute(idempotencyKey, (key, old) -> {`. `compute` runs the transfer on every call:

```
[ERROR] Failures: 
[ERROR]   LedgerAppEndToEndTest.aFailedKeyedTransferReplaysItsFailure:73 
expected: 422
 but was: 200
[ERROR]   LedgerAppEndToEndTest.idempotencyKeyStopsARetriedTransferFromMovingMoneyTwice:59 
Expecting actual:
  "{"id":"A","balance":"10.00"}"
to contain:
  ""balance":"70.00"" 
[ERROR] Tests run: 19, Failures: 2, Errors: 0, Skipped: 0
```

Both idempotency tests fail. The three identical requests moved 90.00 out of A, not 30.00: A has
10.00. And the replay of `req-7` now succeeds, because by then A has enough money. (We ran this same
change against a version of that test where C sent A only 0.01. That version stayed green.) Put `computeIfAbsent` back.

### Try it with curl

Run `LedgerApp.main` again:

```bash
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -H 'Idempotency-Key: req-1' -d '{"from":"A","to":"B","amount":"30.00"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -H 'Idempotency-Key: req-1' -d '{"from":"A","to":"B","amount":"30.00"}'
curl -s -w ' %{http_code}\n' localhost:7070/accounts/A
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -H 'Idempotency-Key: req-2' -d '{"from":"A","to":"B","amount":"500.00"}'
curl -s -w ' %{http_code}\n' -X POST localhost:7070/transfers -H 'Content-Type: application/json' -H 'Idempotency-Key: req-3' -d '{"from":"A","to":"Z","amount":"1.00"}'
```

```
{"status":"ok","idempotencyKey":"req-1"} 200
{"status":"ok","idempotencyKey":"req-1"} 200
{"id":"A","balance":"70.00"} 200
{"idempotencyKey":"req-2","error":"insufficient funds in A"} 422
{"error":"no such account: Z"} 404
```

(The order of the keys inside each JSON body can change from run to run: `Map.of` does not keep
an order. The values are what matter.)

Two requests, one debit: A has 70.00. The failure keeps its 422, and the unknown account keeps its
404.

### Where does the key map live in production?

Not in memory. A restart forgets every key, and a second instance behind a load balancer has its
own map, so a retry that lands on the other instance moves the money again. Store the key in the
same Postgres database as the balances, in the **same transaction** as the transfer, with a unique
constraint on the key: two racing retries cannot both insert it. Or use Redis (`SET key value NX
EX 86400`). Either way give keys a TTL, for example 24 hours: a client retries within seconds or
minutes, not next month.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.014 s -- in com.amigoscode.ledgerhttp.Task4IdempotentTransfersCheck
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- The client makes the key; the server remembers the first answer for that key.
- Remember real outcomes, not bad requests, and keep the status codes the same with or without a key.
- "Check the key, then act" must be one atomic step: `computeIfAbsent` here, a unique constraint in
  a database.
- A test for "replays the failure" must change the world so that only the replay can explain the
  result.

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). Say the answers out loud
until they come without notes.

**Why is the ledger's own locking enough here, and when would it stop being enough?**
Javalin runs each request on a thread from Jetty's pool, so requests do run at the same time. They
all call the **same** `Ledger` object, and its locks (one per account, taken in id order) and its
`ConcurrentHashMap`s are shared by every thread in the process. So one process is safe. It stops
being enough with **two instances behind a load balancer**: each has its own `Ledger` in its own
memory, with its own balances, locks and key map. Then the balances and the keys must move to one
shared place, usually the database, and the locking with them: `SELECT ... FOR UPDATE` or a
one-statement conditional `UPDATE` (see the `sql-transfer` project), plus a unique constraint on
the idempotency key.

**Where does validation belong: handler, service or domain?**
Split it by kind. The **handler** checks the *shape*: is the body JSON, are the fields there, does
the amount parse as a number. That is about HTTP and JSON, and it ends in a 400. The **domain** owns
the *rules*: amount must be positive, no transfer to the same account, enough money, the account
must exist. Those must hold for every caller, so they live in `Ledger`, once. A **service** layer, if
you have one, coordinates: it opens the transaction, calls the domain, and publishes events. It does
not invent rules either. Ask yourself: "if a batch job called the ledger instead of HTTP, would the
rule still have to apply?" If yes, it belongs in the domain.

**What would you log, and what would you put on a dashboard?**
Log one line per transfer: a request id, the idempotency key, from, to, amount, the outcome
(ok, insufficient funds, not found, bad request), whether it was a replay, and how long it took. Do
not log full request bodies or personal data. On the dashboard: requests per second by endpoint and
status code, latency p50, p95 and p99, the 5xx rate (should be zero: every 5xx is a bug), the 422
rate, the replay rate (a jump means clients are timing out and retrying), and the time spent
waiting for account locks. Alert on the 5xx rate and on p99 latency.

**"A user says transfers are slow." Where do you look first?**
At the dashboard, to make it concrete: is p99 high for everyone, or for one user? Is it every
endpoint, or only `/transfers`? Then follow the clue:

- Only transfers touching one account: a **hot account**. Every transfer on it waits for the same
  lock. Look at lock wait time, or take a thread dump (`jstack <pid>`) and count the threads parked
  on a `ReentrantLock`.
- Every endpoint slow: the process. Is Jetty's thread pool full? Is the garbage collector running
  all the time? Is the CPU maxed out?
- Fast in your server's own timing but slow for the user: the network, a proxy, or the client
  retrying after timeouts (the replay rate will show it).

Measure before you change anything: `curl -w '%{time_total}\n'` against the endpoint is a fine
first check.

---

## Going Further

Concept projects that take these ideas further, in Spring Boot with a real database:

- [REST and error handling](../concepts/junior-mid/05-rest-and-error-handling/): status codes and
  one place to map errors, in Spring
- [Thread safety](../concepts/junior-mid/06-thread-safety/): shared state in a server that handles
  requests on many threads
- [Idempotency](../concepts/junior-mid/08-idempotency/): idempotency keys stored in Postgres, and
  what happens when a retry arrives while the first request is still running
- [Money as double](../concepts/junior-mid/13-money-as-double/): why money is a string or minor
  units on the wire and `BigDecimal` in the code

One thing this solution does not do, worth trying on your own: send the **same key with a different
body** (a different amount). Today the first answer comes back, as if nothing were wrong. Stripe
answers with an error instead, because the client has a bug. Store a hash of the body with the
receipt and answer 422 when it does not match.
