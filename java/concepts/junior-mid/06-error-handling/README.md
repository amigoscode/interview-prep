# Error Handling

> **In `start/`, `./check` FAILS on purpose: 12 of 40 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5 and 6 turn the other 28 green.

The orders API from [`05-rest-api-design`](../05-rest-api-design/) has a mobile app now, and the
mobile team is unhappy. A customer types an order number that does not exist and the app says "the
server is down". **Five client mistakes. Five 500s, each with a stack trace in the body. Five
ERRORs in the log, and the on-call phone rings for every one.**

The cause is one "catch everything" handler. This project lets you watch it, then build error
handling the way an interviewer expects: the right 4xx for each mistake, Spring's own errors in the
same `ProblemDetail` shape, validation that also checks nested objects and lists, a unique
constraint that becomes a 409 instead of SQL in a 500, and a log that has what the team needs for a
real bug and nothing for a typo.

It answers the interview questions students get most often about errors in a REST API:

- "How do you handle errors in a Spring REST API?"
- "This endpoint returns a 500. Find out why and fix it."
- "400, 404, 409 or 422?"
- "Your `@NotBlank` is ignored. Why?"
- "What goes in an error response, and what goes only in the log?"

## Tech Stack

- **Java 25**, **Spring Boot 4** (Spring Framework 7), Spring MVC, Spring Data JPA (Hibernate),
  Bean Validation
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, MockMvc, Testcontainers, Logback

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Postgres on port 5458
./demo                    # five client mistakes, five 500s
./check                   # 12 of 40 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Starts the real application, resets the database to the same five orders, sends real HTTP requests
and prints each request, each response (status line, the headers that matter, the body), **what the
application wrote to its log** while handling it, and what changed in the database. It ends with a
`RESULT:` line.

```
./demo                          five client mistakes: status code, body and log (the default)
./demo --scenario validation    an order with a blank postcode and a line of -5 keyboards
./demo --scenario duplicate     a second order with a reference that is already used
./demo --scenario bug           a real bug: what the client gets, what the log gets
./demo --help
```

### `./inspect` — the whole error contract at once

13 probe requests: every mistake a client can make with this API (an id that does not exist, an id
that is not a number, a URL that does not exist, the wrong method, a body that is not JSON, the
wrong content type, invalid fields, a reference that is taken...) and one real bug. For each: the
status code it got, the one it should get, the type of the body, and the strongest thing it wrote
to the log.

```
./inspect                 the table
./inspect --bodies        also print every response body
./inspect --log           also print every log entry each request caused
```

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way: the `*Test` classes are unit tests (no
Spring context, no database), the `*IT` classes start the real application against a real Postgres
in Testcontainers and talk to it over HTTP. The Task 6 tests catch what the application logs and
look at it.

The tests are the acceptance criteria. **Never edit, delete or disable a test.**

## The code

```
start/src/main/java/com/amigoscode/errors/
├── ApiExceptionHandler.java     "one place for all errors". Most of the problems start here
├── order/
│   ├── OrderController.java     list, read, create, cancel, and the average total for a report
│   ├── OrderService.java        loads, creates, cancels. averageTotal has a real bug: leave it
│   ├── Order.java, Line.java    the entity and its lines, and the rule for cancelling
│   ├── OrderRequest.java        the body of POST /api/orders, with its rules
│   ├── Address.java             part of the request, with rules of its own
│   ├── OrderLine.java           one line of the request, with rules of its own
│   ├── OrderResponse.java       what a client sees
│   └── OrderRepository.java     four methods. Leave it as it is
└── demo/                        the demo and inspect tools. Nothing to change here
```

The places to change are marked `TODO Task N`. The package is `com.amigoscode.errors`.

`GET /api/orders/average-total?status=CANCELLED` divides 0 by 0, because there are no cancelled
orders. That bug stays in, in `solution/` too: it is the one request that must answer 500, so you
can see what a real server error should look like.

Three things must stay as they are, because the unit tests build the application by hand:
`OrderRepository`, the constructor `OrderService(OrderRepository)` and the constructor
`OrderController(OrderService)`. `ApiExceptionHandler` must keep its name and a constructor without
arguments.

Every run of `./demo`, `./inspect` and every test starts from the same five orders
(`src/main/resources/seed.sql`). The column `reference` is unique.

| id | reference | customer | lines | total | status |
|---|---|---|---|---|---|
| 1 | PO-1001 | Maria Jones | 1 x MONITOR | 200.00 | PENDING |
| 2 | PO-1002 | Ahmed Khan | 2 x KEYBOARD | 100.00 | PENDING |
| 3 | PO-1003 | Sofia Rossi | 3 x MOUSE | 60.00 | PAID |
| 4 | PO-1004 | Liam Brown | 2 x MONITOR, 1 x KEYBOARD | 450.00 | PAID |
| 5 | PO-1005 | Chen Wei | 1 x KEYBOARD | 50.00 | SHIPPED |

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same seven tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See five client mistakes become 500s | you answer questions |
| 2 | Fix: the right status code for every error, as `ProblemDetail` | `./check 2` |
| 3 | Inspect: the error responses | you answer questions |
| 4 | Fix: validation that runs, nested objects and lists included | `./check 4` |
| 5 | Fix: a duplicate reference is a 409, and no SQL leaves the server | `./check 5` |
| 6 | Fix: log the 5xx with context, not the 4xx | `./check 6` |
| 7 | The error map and the log | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 40 passes and
no failures.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the problems and the fixes</summary>

**Every error is a 500 that shows internals (Task 2).** `ApiExceptionHandler` catches `Exception`
and answers 500 with the class name and stack frames. That swallows the exceptions Spring throws for
a bad request, which Spring would have turned into 400, 404, 405 and 415 on its own. The fix:
extend `ResponseEntityExceptionHandler`, map `OrderNotFoundException` to 404 and
`OrderStateException` to 409, answer with `ProblemDetail` (`application/problem+json`), and keep one
last handler that answers 500 with no details.

**Validation never runs (Task 4).** The controller parameter has no `@Valid`, so nobody checks the
rules. Adding it is not enough: the rules inside `Address` and inside each `OrderLine` are only
checked when the fields that hold them have `@Valid` too (`List<@Valid OrderLine>`). Then make the
400 list every invalid field, with paths such as `address.postcode` and `lines[1].quantity`.

**A unique constraint is a 500 with SQL in it (Task 5).** A second order with reference PO-1001
makes Postgres refuse the insert, and the `DataIntegrityViolationException` (with the SQL and the
constraint name in its message) reached the client. Catch it where you know what it means, throw
`DuplicateReferenceException`, and map that to 409 with a detail you wrote yourself.

**The log cries wolf and still does not help (Task 6).** Every typo was an ERROR with a stack
trace, and the one real bug was an ERROR with no request and nothing the client could quote. Log
4xx as nothing (or at most INFO), and log a 5xx once, at ERROR, with the method, the path, the
stack trace and an `errorId` that also goes into the response body.

</details>
