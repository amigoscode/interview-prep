# Guided Tasks — Error Handling

The same seven tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

The output below is copied from real runs. Line numbers in stack frames, the number of stack-trace
lines, an `errorId` and the order of the `[PASS]` lines will differ on your machine. Status codes,
bodies and the `RESULT` line should match. Long output is cut with `...`.

**Before you start**

```bash
cd start
docker compose up -d
```

Every run of `./demo` and `./inspect` puts the database back to the same five orders: 1 and 2 are
PENDING, 3 and 4 are PAID, 5 is SHIPPED. Their references are PO-1001 to PO-1005.

---

## Task 1: See Five Client Mistakes Become 500s

No code in this task. You are collecting evidence.

```bash
./demo
```

Five requests, each with a mistake made by the client. The first:

```
1. An order that does not exist
  -> GET /api/orders/999
  <- 500 Internal Server Error
     Content-Type: application/json
     {
       "error": "java.util.NoSuchElementException",
       "message": "No value present",
       "trace": [
         "java.base/java.util.Optional.orElseThrow(Optional.java:377)",
         "com.amigoscode.errors.order.OrderService.get(OrderService.java:25)",
         "java.base/jdk.internal.reflect.DirectMethodHandleAccessor.invoke(DirectMethodHandleAccessor.java:104)"
       ]
     }

  In the log:
     ERROR c.a.errors.ApiExceptionHandler: Request failed (+ stack trace, 58 lines)
```

And the summary at the end:

```
  1. An order that does not exist                  got 500   should be 404   WRONG  LEAKS INTERNALS  LOGGED AS ERROR
  2. A body that is not JSON (it stops halfway)    got 500   should be 400   WRONG  LEAKS INTERNALS  LOGGED AS ERROR
  3. A product the shop does not sell              got 500   should be 400   WRONG  LEAKS INTERNALS  LOGGED AS ERROR
  4. A status that does not exist, in the filter   got 500   should be 400   WRONG  LEAKS INTERNALS  LOGGED AS ERROR
  5. Cancelling an order that was already shipped  got 500   should be 409   WRONG  LEAKS INTERNALS  LOGGED AS ERROR

RESULT: 5 client mistakes. 5 got the wrong status code. 5 bodies show internals. 5 are not application/problem+json.
        5 wrote an ERROR to the log.
```

Three separate problems:

- **The wrong code.** A 500 tells the client "we are broken, try again later". The mobile app shows
  "the server is down" for a typo. A client library retries a request that can never work.
- **The leak.** The body tells a stranger the package names, the framework, which line of which
  file failed and the Java version. A map for an attacker, noise for everybody else.
- **The log.** Every typo is an ERROR with a 58-line stack trace. If alerts fire on ERROR, the
  on-call engineer is woken for customers' mistakes, learns to ignore the alert, and misses the real
  outage.

### SQL in the response

```bash
./demo --scenario duplicate
```

```
  -> POST /api/orders
     { ..., "reference": "PO-1001", ... }
  <- 500 Internal Server Error
     Content-Type: application/json
     {
       "error": "org.springframework.dao.DataIntegrityViolationException",
       "message": "could not execute statement [ERROR: duplicate key value violates unique constraint \"orders_reference_key\"\n  Detail: Key (reference)=(PO-1001) already exists.] [insert into orders (city,customer,postcode,reference,status,street,total) values (?,?,?,?,?,?,?)]; SQL [insert into orders ...]; constraint [orders_reference_key]",
       ...
```

The table name, every column, the constraint name and the database. All from one request with a
reference that was already used.

### Where it comes from

`ApiExceptionHandler`:

```java
@ExceptionHandler(Exception.class)
public ResponseEntity<Map<String, Object>> handle(Exception e) {
    log.error("Request failed", e);
    ... error = class name, message = e.getMessage(), trace = 3 stack frames ...
    return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(body);
}
```

It catches **every** exception and answers 500. Three kinds of exception arrive here:

1. **Spring's own**, thrown before your code even runs: `HttpMessageNotReadableException` (the body
   cannot be read), `HttpRequestMethodNotSupportedException` (wrong method),
   `NoResourceFoundException` (no such URL). Spring knows the right status code for each of them.
   This handler takes them away before Spring can answer.
2. **Java's**, thrown by code that did not think about the unhappy path: `NoSuchElementException`
   from `orElseThrow()`, `IllegalArgumentException` from `OrderStatus.valueOf("DONE")`.
3. **The domain's and the database's**: `IllegalStateException` from `Order.cancel()`,
   `DataIntegrityViolationException` from the unique reference.

`./inspect` runs 13 probe requests, one per kind of mistake plus one real bug. It prints
`0 of 13 answers are right.`

**Who has to act:** on a 4xx the client (the same request will fail again), on a 5xx the server's
team (the client may try again later). Every row of the demo is a 4xx dressed up as a 5xx.

---

## Task 2: The Right Status Code for Every Error

**The idea:** a status code tells the client who has to fix the problem, and one standard body
shape lets it read every error the same way. `./check 2` prints 0 of 14 before you start.

### Step 1: two exceptions that say what happened

Create `order/OrderNotFoundException.java`:

```java
package com.amigoscode.errors.order;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(long id) {
        super("Order " + id + " does not exist");
    }
}
```

Create `order/OrderStateException.java`:

```java
package com.amigoscode.errors.order;

public class OrderStateException extends RuntimeException {

    public OrderStateException(String message) {
        super(message);
    }
}
```

Why your own classes? You are about to say "this exception means 404". Said about
`NoSuchElementException`, every empty `Optional` in any library would become "404 Not Found". Same
for `IllegalStateException` and 409. An exception you map to a status must mean one thing.

### Step 2: throw them

In `OrderService`, delete the `TODO Task 2` comment and change `get`:

```java
public Order get(long id) {
    return orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
}
```

In `Order.cancel()`, delete the `TODO Task 2` comment and throw the new exception:

```java
if (status == OrderStatus.SHIPPED) {
    throw new OrderStateException("Order " + id + " is SHIPPED and cannot be cancelled");
}
```

### Step 3: let Spring convert the status filter

In `OrderController`, delete the `TODO Task 2` comment and change `list`:

```java
@GetMapping
public List<OrderResponse> list(@RequestParam(required = false) OrderStatus status) {
    return service.list(status).stream().map(OrderResponse::from).toList();
}
```

The parameter is an `OrderStatus` now. Spring converts `?status=PAID` for you, and when it cannot
(`?status=DONE`) it throws `MethodArgumentTypeMismatchException`, which it knows is a 400.

### Step 4: the handler

Replace the whole of `ApiExceptionHandler`:

```java
package com.amigoscode.errors;

import com.amigoscode.errors.order.OrderNotFoundException;
import com.amigoscode.errors.order.OrderStateException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(OrderNotFoundException.class)
    public ProblemDetail notFound(OrderNotFoundException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, e.getMessage());
        problem.setTitle("Order not found");
        return problem;
    }

    @ExceptionHandler(OrderStateException.class)
    public ProblemDetail conflict(OrderStateException e) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
        problem.setTitle("Order state conflict");
        return problem;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail unexpected(Exception e) {
        log.error("Unexpected error", e);
        return ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong on our side. It was not your request.");
    }
}
```

Four things to notice:

- **`extends ResponseEntityExceptionHandler`.** That base class has a handler for every exception
  Spring MVC throws itself, with the right status code, answering in `ProblemDetail` format. A
  handler for a specific exception always wins over the handler for `Exception`, so the catch-all
  no longer swallows them.
- **`ProblemDetail`** is Spring's class for RFC 9457, "Problem Details for HTTP APIs": one standard
  JSON shape for errors, sent as `application/problem+json`. When an `@ExceptionHandler` returns
  one, Spring takes the HTTP status from it and sets the content type.
- **Two handlers for your own exceptions.** The only part Spring could not have known.
- **The catch-all stays, last.** A real bug must still be a 500. Its body says nothing about the
  inside of the server, and the stack trace goes to the log. (Task 6 makes that log entry useful.)

### After

```bash
./demo
```

```
1. An order that does not exist
  -> GET /api/orders/999
  <- 404 Not Found
     Content-Type: application/problem+json
     {
       "detail": "Order 999 does not exist",
       "instance": "/api/orders/999",
       "status": 404,
       "title": "Order not found"
     }

  In the log: nothing

2. A body that is not JSON (it stops halfway)
  ...
  <- 400 Bad Request
     Content-Type: application/problem+json
     { "detail": "Failed to read request", "instance": "/api/orders", "status": 400, "title": "Bad Request" }
...
  1. An order that does not exist                  got 404   should be 404   ok     no leak          no error logged
  2. A body that is not JSON (it stops halfway)    got 400   should be 400   ok     no leak          no error logged
  3. A product the shop does not sell              got 400   should be 400   ok     no leak          no error logged
  4. A status that does not exist, in the filter   got 400   should be 400   ok     no leak          no error logged
  5. Cancelling an order that was already shipped  got 409   should be 409   ok     no leak          no error logged

RESULT: OK. 5 client mistakes, 5 answers in the 4xx range, all application/problem+json,
        no internals, nothing logged as an error.
```

`./check 2` prints 14 of 14. Notice that nothing is logged any more for these five: nobody wrote a
log line for a 404, and the base class does not log at ERROR.

---

## Task 3: Inspect — The Error Responses

### Step 1: the shape

Every body has the same four fields:

| Field | What it is | Example |
|---|---|---|
| `status` | the HTTP status code, repeated in the body | `404` |
| `title` | a short name for this kind of problem. The same for every occurrence | `"Order not found"` |
| `detail` | what happened this time, for a person to read | `"Order 999 does not exist"` |
| `instance` | which request it happened on | `"/api/orders/999"` |

RFC 9457 defines a fifth, `type`: a URI that identifies the kind of problem, for programs to
compare. Spring leaves it out while it has the default value `about:blank` ("no more specific type
than the status code"). In a larger API you would set it, for example
`https://api.shop.example/problems/order-not-found`, and clients would switch on it. The
`Content-Type` alone, `application/problem+json`, tells a client "this is an error in the standard
shape" before it parses anything.

### Step 2: the answers you did not write

```bash
./inspect
```

```
  #   THE CLIENT...                                REQUEST                                         GOT  SHOULD BE  BODY TYPE     LOGGED         VERDICT
  --  -------------------------------------------  ----------------------------------------------  ---  ---------  ------------  -------------  -------
  1   reads an order that does not exist           GET /api/orders/999                             404  404        problem+json  -              ok
  2   uses an id that is not a number              GET /api/orders/abc                             400  400        problem+json  -              ok
  3   filters by a status that does not exist      GET /api/orders?status=DONE                     400  400        problem+json  -              ok
  4   asks for a URL that does not exist           GET /api/nope                                   404  404        problem+json  -              ok
  5   uses a method the URL does not have          DELETE /api/orders                              405  405        problem+json  WARN           ok
  6   sends a body that is not JSON                POST /api/orders                                400  400        problem+json  -              ok
  7   sends JSON as text/plain                     POST /api/orders                                415  415        problem+json  -              ok
  8   orders a product that does not exist         POST /api/orders                                400  400        problem+json  -              ok
  9   leaves out the customer and the address      POST /api/orders                                500  400        problem+json  ERROR + trace  WRONG: wrong status; 4xx logged as ERROR; does not name customer
  10  sends a blank postcode and a quantity of -5  POST /api/orders                                201  400        json          -              WRONG: wrong status; does not name address.postcode
  11  reuses a reference (PO-1001)                 POST /api/orders                                500  409        problem+json  ERROR + trace  WRONG: wrong status; 4xx logged as ERROR
  12  cancels a shipped order                      POST /api/orders/5/cancel                       409  409        problem+json  -              ok
  13  hits a real bug in the server                GET /api/orders/average-total?status=CANCELLED  500  500        problem+json  ERROR + trace  WRONG: no errorId

  9 of 13 answers are right.
```

0 of 13 when you started. Rows 2 to 8 are answered by `ResponseEntityExceptionHandler`. You wrote
code for rows 1 and 12 only. The WARN on row 5 is Spring's `PageNotFound` logger, which the base
class uses for a wrong method: a warning, not an error. Rows 9 and 10 are Task 4, row 11 is Task 5,
row 13 is Task 6.

### Step 3: how much to tell

`./inspect --bodies`. Body 8, the product that does not exist, now says only
`"detail": "Failed to read request"`. Before Task 2 the message listed
`[MONITOR, MOUSE, KEYBOARD]`, which helped the client, next to a Java class name, which did not.
Spring's default says little because it cannot know which parts of an exception message are safe.

For a **public** API, say little by default, then add back on purpose what helps: you could
override `handleHttpMessageNotReadable` and write `"product must be one of KEYBOARD, MOUSE,
MONITOR"` yourself. **Never** forward `e.getMessage()` of an exception you did not write: today a
class name, tomorrow a SQL statement.

### Step 4: what the base class does, and what Spring Boot can do instead

Try it. In `ApiExceptionHandler` delete ` extends ResponseEntityExceptionHandler`, then
`./inspect`:

```
  2   uses an id that is not a number              GET /api/orders/abc                             500  400        problem+json  ERROR + trace  WRONG: wrong status; 4xx logged as ERROR
  3   filters by a status that does not exist      GET /api/orders?status=DONE                     500  400        problem+json  ERROR + trace  WRONG: wrong status; 4xx logged as ERROR
  4   asks for a URL that does not exist           GET /api/nope                                   500  404        problem+json  ERROR + trace  WRONG: wrong status; 4xx logged as ERROR
  5   uses a method the URL does not have          DELETE /api/orders                              500  405        problem+json  ERROR + trace  WRONG: wrong status; 4xx logged as ERROR; no Allow header
  ...
  2 of 13 answers are right.
```

Rows 2 to 8 are 500 again, and logged as ERROR. Your `@ExceptionHandler(Exception.class)` is now
the only handler that matches Spring's exceptions, so it takes all of them. That is the whole
lesson about catch-all handlers: dangerous **alone**, useful **last**.

Now, still without `extends`, add one line to `src/main/resources/application.properties`:

```
spring.mvc.problemdetails.enabled=true
```

`./inspect` prints `9 of 13 answers are right.` again: rows 2 to 8 are back. Spring Boot 4 still
has this property, and it is still `false` by default. When it is on, Boot registers its own
`ProblemDetailsExceptionHandler`, a `@ControllerAdvice` that extends
`ResponseEntityExceptionHandler`, with `@Order(0)` so it is asked before your advice. It is
`@ConditionalOnMissingBean(ResponseEntityExceptionHandler.class)`: the moment you extend the base
class yourself, Boot's backs off. It knows nothing about your own exceptions.

So there are two ways to get Spring's errors right: the property, or your own subclass. Once you
need to change one of Spring's answers (Task 4 does), you need the subclass.

**Put both back**: restore ` extends ResponseEntityExceptionHandler` and delete the property line.

### Step 5: which code for which mistake

| Situation | Code | Why |
|---|---|---|
| The body is not JSON, or a value has the wrong type | 400 Bad Request | The server cannot even read the request |
| The JSON is fine, the quantity is -5 | 400 Bad Request | The request breaks a rule about its content. Some APIs use 422 Unprocessable Content here, to separate "cannot read it" from "read it, will not accept it". Both are correct. Pick one for the whole API |
| The order does not exist | 404 Not Found | The URL names nothing |
| The order exists, but has been shipped | 409 Conflict | The request is fine; the current state of the resource does not allow it. The same request would have worked yesterday |

The test for 409: would the identical request succeed if the resource were in another state? Then
it is not the client's request that is wrong, it is the timing.

---

## Task 4: Validation That Runs, Nested Objects and Lists Included

### Before

```bash
./demo --scenario validation
```

```
A client sends an order with a blank postcode, and a second line for -5 keyboards.
Address says @NotBlank postcode. OrderLine says @Positive quantity.

  -> POST /api/orders
     {
       ...
       "address": {"street": "8 Queen Square", "city": "Bath", "postcode": ""},
       "lines": [
         {"product": "MOUSE", "quantity": 2},
         {"product": "KEYBOARD", "quantity": -5}
       ]
     }
  <- 201 Created
  ...
  In the database:
     order 6  NEW ROW: reference=PO-2001 customer='Nina Patel' postcode='' lines=[2 x MOUSE, -5 x KEYBOARD] total=-210.00

RESULT: INVALID ORDER SAVED. Status 201. An order with no postcode, for -5 keyboards,
        with a total of -210.00.
```

The rules are all there: in `OrderRequest`, in `Address` (`@NotBlank` on every field) and in
`OrderLine` (`@NotNull product`, `@Positive quantity`). Nobody reads them.

### Step 1: one word

In `OrderController`, delete the `TODO Task 4` comment and add `@Valid` (import
`jakarta.validation.Valid`):

```java
@PostMapping
public ResponseEntity<OrderResponse> create(@Valid @RequestBody OrderRequest request) {
```

`@RequestBody` means "turn the JSON into an `OrderRequest`". It does not mean "and check it".
`@Valid` asks the validator to read the rules.

### Look before you go on

`./demo --scenario validation` again: `<- 201 Created` and `RESULT: INVALID ORDER SAVED`. Still
saved. Now `./inspect`: row 9 (no customer, no address) has changed from 500 to 400. So
validation runs, but only one level deep. The validator checked `@NotNull address` (it is there)
and `@NotEmpty lines` (it has two lines) and stopped. **Bean Validation does not go inside a field
unless that field is marked `@Valid`.** That is called cascading, and it is off by default, for a
nested object and for the elements of a list alike.

### Step 2: go inside

In `OrderRequest`, delete the `TODO Task 4` line from the comment, import
`jakarta.validation.Valid`, and mark the two fields:

```java
public record OrderRequest(
        @NotBlank String customer,
        @NotBlank @Size(max = 20) String reference,
        @NotNull @Valid Address address,
        @NotEmpty List<@NotNull @Valid OrderLine> lines) {
}
```

`@Valid` on `address` checks the rules in `Address`. On a list, the annotation goes on the type
argument, `List<@Valid OrderLine>`, so that each element is checked. `@NotNull` there refuses a
`null` in the list.

`./demo --scenario validation`:

```
  <- 400 Bad Request
     Content-Type: application/problem+json
     {
       "detail": "Invalid request content.",
       "instance": "/api/orders",
       "status": 400,
       "title": "Bad Request"
     }
  ...
RESULT: NOT THERE YET. Nothing was saved, but the answer is 400 and the body does not name address.postcode and lines[1].quantity.
```

Nothing is saved: Spring validated the body, threw `MethodArgumentNotValidException`, and the base
class from Task 2 turned it into a 400. But "Invalid request content." Which content? The client's
form has a dozen fields and no idea which to mark in red.

### Step 3: name the fields

`ResponseEntityExceptionHandler` has one `protected` method per Spring exception, so that you can
change a single answer. Add this to `ApiExceptionHandler`, above the catch-all:

```java
public record InvalidField(String field, String message) {
}

@Override
protected ResponseEntity<Object> handleMethodArgumentNotValid(
        MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
    List<InvalidField> errors = e.getBindingResult().getFieldErrors().stream()
            .map(error -> new InvalidField(error.getField(), error.getDefaultMessage()))
            .sorted(Comparator.comparing(InvalidField::field))
            .toList();
    ProblemDetail problem = e.getBody();
    problem.setTitle("Validation failed");
    problem.setDetail(errors.size() + (errors.size() == 1 ? " field is invalid" : " fields are invalid"));
    problem.setProperty("errors", errors);
    return handleExceptionInternal(e, problem, headers, status, request);
}
```

New imports: `java.util.Comparator`, `java.util.List`, `org.springframework.http.HttpHeaders`,
`org.springframework.http.HttpStatusCode`, `org.springframework.http.ResponseEntity`,
`org.springframework.web.bind.MethodArgumentNotValidException`,
`org.springframework.web.context.request.WebRequest`.

- `e.getBody()` is the `ProblemDetail` Spring already prepared (status 400). You add to it.
- `error.getField()` is the **path** of the field: `address.postcode`, `lines[1].quantity`. The
  client can map it straight to its form.
- `setProperty("errors", ...)` adds a field of your own. RFC 9457 calls these extension members.
- Sorted by field name, because the validator reports in no fixed order. Only the field and the
  message go out: not the rejected value, not the class name.

### After

```
  <- 400 Bad Request
     Content-Type: application/problem+json
     {
       "detail": "2 fields are invalid",
       "instance": "/api/orders",
       "status": 400,
       "title": "Validation failed",
       "errors": [
         {
           "field": "address.postcode",
           "message": "must not be blank"
         },
         {
           "field": "lines[1].quantity",
           "message": "must be greater than 0"
         }
       ]
     }

  In the log: nothing

  In the database: nothing changed

RESULT: OK. 400, nothing saved, and the body names both nested fields: address.postcode and lines[1].quantity.
```

`./check 4` prints 8 of 8. Report every invalid field in one answer: a client with three wrong
fields should need one round trip, not three.

> **A side effect worth seeing.** Before this task, a line with no product was a 500: the
> `NullPointerException` came from `Order.addLine`, which works out the total with
> `product.price()`. Row 9 of `./inspect` was a 500 too: `address.street()` on a missing address.
> Now both are 400s that name the field. The NPE was never the bug. The bug was that an invalid request got as
> far as the code that assumed a valid one. When you are asked to "fix the NPE", ask first who let
> the null in.

---

## Task 5: A Duplicate Reference Is a 409

### Before

In Task 1 a reused reference answered 500 with the SQL in the body. Since Task 2 the body is safe,
but the code is still wrong:

```bash
./demo --scenario duplicate
```

```
  <- 500 Internal Server Error
     Content-Type: application/problem+json
     {
       "detail": "Something went wrong on our side. It was not your request.",
       ...
     }

  In the log:
     WARN  o.h.o.jdbc.error: HHH000247: ErrorCode: 0, SQLState: 23505
     WARN  o.h.o.jdbc.error: ERROR: duplicate key value violates unique constraint "orders_reference_key"
     ERROR c.a.errors.ApiExceptionHandler: Unexpected error (+ stack trace, 137 lines)

RESULT: WRONG STATUS: 500, should be 409. The detail does not name the reference.
```

"It was not your request" is false: it was. Postgres refused the insert because of the unique
constraint on `reference`, Hibernate reported it, and Spring Data translated it into
`DataIntegrityViolationException`. Nothing is broken. The client asked for something that conflicts
with what already exists, and the purchasing system that sent it will retry a 500 forever.

### Step 1: an exception that says what happened

Create `order/DuplicateReferenceException.java`:

```java
package com.amigoscode.errors.order;

public class DuplicateReferenceException extends RuntimeException {

    public DuplicateReferenceException(String reference) {
        super("An order with reference " + reference + " already exists");
    }
}
```

### Step 2: translate where you know what it means

In `OrderService.create`, delete the `TODO Task 5` comment and wrap the save (import
`org.springframework.dao.DataIntegrityViolationException`):

```java
try {
    return orders.save(order);
} catch (DataIntegrityViolationException e) {
    throw new DuplicateReferenceException(request.reference());
}
```

Why here? The service knows that saving a new order can break exactly one constraint a valid
request can reach: the unique reference (validation has already checked the other columns). The
id is `IDENTITY`, so Hibernate sends the `INSERT` inside `save()` and the exception comes out
there. One level up, in the handler, a `DataIntegrityViolationException` could be anything: a
`NOT NULL` you forgot to validate, a foreign key. Mapping all of them to 409 would turn bugs into
"your fault".

### Step 3: map it

In `ApiExceptionHandler` (import `com.amigoscode.errors.order.DuplicateReferenceException`):

```java
@ExceptionHandler(DuplicateReferenceException.class)
public ProblemDetail duplicate(DuplicateReferenceException e) {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
    problem.setTitle("Duplicate reference");
    return problem;
}
```

`e.getMessage()` is safe **here** because you wrote that message in step 1. Never forward the
message of the `DataIntegrityViolationException` itself.

### After

```
  <- 409 Conflict
     Content-Type: application/problem+json
     {
       "detail": "An order with reference PO-1001 already exists",
       "instance": "/api/orders",
       "status": 409,
       "title": "Duplicate reference"
     }

  In the log:
     WARN  o.h.o.jdbc.error: HHH000247: ErrorCode: 0, SQLState: 23505
     WARN  o.h.o.jdbc.error: ERROR: duplicate key value violates unique constraint "orders_reference_key"

  In the database: nothing changed

RESULT: OK. 409 Conflict, the detail names the reference, and no SQL left the server.
```

`./check 5` prints 4 of 4. The two WARN lines come from Hibernate 7 (logger
`org.hibernate.orm.jdbc.error`), not from you. Hibernate logs every SQL error it sees, at WARN.
That is acceptable for a 409: it is not an ERROR, and it would help if the constraint ever fired
for a reason you did not expect.

### Why not check first?

`existsByReference(...)` before the insert gives the same 409 most of the time. But two requests
with the same reference can both pass the check before either inserts. Only the database sees both,
so the constraint stays and its exception must be handled anyway. The race itself is
[`11-constraints-and-races`](../11-constraints-and-races/).

---

## Task 6: Log the 5xx With Context, Not the 4xx

### Before

```bash
./demo --scenario bug
```

```
  -> GET /api/orders/average-total?status=CANCELLED
  <- 500 Internal Server Error
     Content-Type: application/problem+json
     {
       "detail": "Something went wrong on our side. It was not your request.",
       "instance": "/api/orders/average-total",
       "status": 500,
       "title": "Internal Server Error"
     }

  In the log:
     ERROR c.a.errors.ApiExceptionHandler: Unexpected error (+ stack trace, 61 lines)

RESULT: NOT THERE YET. The log line does not say which request failed; the body has no errorId.
```

There are no cancelled orders, and `averageTotal` divides by the count: a real bug, and this time
500 is the right answer. The body is fine. The log is not good enough: "Unexpected error" and a
stack trace, with nothing that says which request it was, and nothing that links it to the
screenshot the customer sends to support.

`./check 6` prints 1 of 4: the one that passes, "a 404, a 400 and a 409 write nothing at ERROR",
has passed since Task 2. Your handlers for 4xx log nothing, and that is on purpose.

### Step 1: an id, the request, once

In `ApiExceptionHandler`, replace the catch-all:

```java
@ExceptionHandler(Exception.class)
public ProblemDetail unexpected(Exception e, HttpServletRequest request) {
    String errorId = UUID.randomUUID().toString();
    log.error("Unexpected error {} on {} {}", errorId, request.getMethod(), request.getRequestURI(), e);
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
            "Something went wrong on our side. It was not your request.");
    problem.setProperty("errorId", errorId);
    return problem;
}
```

Imports: `jakarta.servlet.http.HttpServletRequest`, `java.util.UUID`.

- An `@ExceptionHandler` method may take the request as a parameter, like a controller method.
- SLF4J fills the three `{}` and, because the last argument is an exception with no `{}` left for
  it, logs it with its stack trace.
- The same `errorId` goes to the client. It reveals nothing, and it is the one thing a customer can
  read out to support.

### After

```
  <- 500 Internal Server Error
     Content-Type: application/problem+json
     {
       "detail": "Something went wrong on our side. It was not your request.",
       "instance": "/api/orders/average-total",
       "status": 500,
       "title": "Internal Server Error",
       "errorId": "02543ba3-1054-4c26-a51c-cff3825a0e0e"
     }

  In the log:
     ERROR c.a.errors.ApiExceptionHandler: Unexpected error 02543ba3-1054-4c26-a51c-cff3825a0e0e on GET /api/orders/average-total (+ stack trace, 61 lines)

RESULT: OK. 500 with no internals. One ERROR in the log with the request and the stack trace,
        and errorId 02543ba3-1054-4c26-a51c-cff3825a0e0e in both, so support can find it.
```

`./check 6` prints 4 of 4, and `./check` should now print 40 passes and no failures. Its five
blocks end in `10 of 10 pass`, `14 of 14 pass`, `8 of 8 pass`, `4 of 4 pass` and `4 of 4 pass`.

### How the tests read the log

`LoggingTest` and `LoggingIT` attach a small Logback appender (`support/Logs.java`), send the
requests, and assert on what arrived: how many ERRORs, their message, whether a stack trace is
attached. It is cheap, and it keeps "ERROR means a real problem" true as the code changes.

### The rules

| | 4xx (the client's mistake) | 5xx (ours) |
|---|---|---|
| Level | nothing, or INFO / DEBUG | ERROR |
| Stack trace | no | yes, once |
| Context | if anything, method and path | method, path, error id; a trace id if you have one |
| In the body | what the client must fix | an error id, nothing else from inside |
| Alert | no (maybe on an unusual rate) | yes |

In a real system the id is often the trace id from your tracing setup (the `traceparent` header,
or a value in the logging MDC) rather than a fresh UUID. Same idea: one value in the response and
in every log line of that request.

---

## Task 7: The Error Map and the Log

### Step 1: everything at once

```bash
./inspect --log
```

The table says `13 of 13 answers are right.` The log entries are short:

```
  5. DELETE /api/orders  ->  405 Method Not Allowed
     log: WARN  o.s.w.servlet.PageNotFound: Request method 'DELETE' is not supported
  11. POST /api/orders  ->  409 Conflict
     log: WARN  o.h.o.jdbc.error: HHH000247: ErrorCode: 0, SQLState: 23505
     log: WARN  o.h.o.jdbc.error: ERROR: duplicate key value violates unique constraint "orders_reference_key"
  13. GET /api/orders/average-total?status=CANCELLED  ->  500 Internal Server Error
     log: ERROR c.a.errors.ApiExceptionHandler: Unexpected error 0f2daffd-... on GET /api/orders/average-total (+ stack trace, 61 lines)
```

Every other request logs nothing. Of twelve client mistakes, two leave a WARN written by the
framework. The one real bug is the only ERROR. In `start/`, twelve of the 13 were ERRORs.

### Step 2: the map

Six status codes for errors. Together with the success codes of
[`05-rest-api-design`](../05-rest-api-design/) (200, 201, 204) this is the whole vocabulary.

| Code | Name | This API returns it when | Who wrote it |
|---|---|---|---|
| 400 | Bad Request | The body cannot be read, a value has the wrong type, or validation failed (then `errors` lists the fields) | Spring, and you for `errors` |
| 404 | Not Found | No order with that id, or no such URL | you, and Spring for unknown URLs |
| 405 | Method Not Allowed | The URL exists, the method does not. `Allow` lists what works | Spring |
| 409 | Conflict | The request is fine, the state does not allow it: a shipped order, a reference that is taken | you |
| 415 | Unsupported Media Type | The body is not `application/json` | Spring |
| 500 | Internal Server Error | A bug. An `errorId` in the body, the details in the log | you |

Codes this API would need next in a real system: 401 (who are you?), 403 (you may not do this),
429 (too many requests), 503 (down for maintenance, try later).

### Step 3: what one error format buys the client

When you started, a client had to handle `{"error", "message", "trace"}` with a 500 for every
failure. It could not tell its own mistake from an outage, so the only safe code was "something
failed, show a generic message". Now:

```
if the Content-Type is application/problem+json:
    read status, title, detail
    if there is an "errors" list: mark those fields in the form
    if there is an "errorId": show it, so the user can quote it
4xx: show the detail to the user, do not retry
5xx: say "try again later", retry with a pause
```

Written once, it works for every endpoint, including the ones added next year. Forms show errors
next to fields. Monitoring works: 4xx is the clients' problem, 5xx is yours. Nothing internal
leaves the server, because the shape has no place for a stack trace. And it is a standard (RFC
9457), so tools and libraries already know it.

### Step 4: from the customer to the log

The customer sees "Something went wrong" and an `errorId`. Support searches the log for that id and
finds one ERROR, with the method, the path and the stack trace. The developer reads the trace down
to `OrderService.averageTotal` and sees the division. Without the id, support has a time and a
hundred entries.

### Step 5: what an alert means now

"More than 10 ERRORs in 5 minutes" fired in `start/` whenever a client sent ten bad requests. Now
it fires when the server fails ten times. That is the point of logging 4xx below ERROR: the alert
means something again.

### How to say it in an interview

"How do you handle errors in a Spring REST API?"

> "With one `@RestControllerAdvice` that extends `ResponseEntityExceptionHandler`, so the
> exceptions Spring throws itself keep their correct codes: 400 for a body it cannot read or a
> parameter of the wrong type, 404, 405, 415. I add one `@ExceptionHandler` per exception of my own
> domain: not found is 404, a state conflict or a duplicate is 409. I translate a unique-constraint
> violation into my own exception where I know what it means, and never send its message. For
> validation I put `@Valid` on the request body and on nested objects and list elements, and return
> a 400 that lists every invalid field by path. All errors share one shape, RFC 9457
> `ProblemDetail`, as `application/problem+json`. A last handler for `Exception` returns a 500 with
> an error id and logs the stack trace once, at ERROR, with the request and the same id. Client
> mistakes are not logged as errors. The rule behind it: 4xx when the client has to fix something,
> 5xx when we do, and never a class name, SQL or a stack trace in a response."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
