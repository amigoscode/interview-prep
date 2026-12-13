# Interview Tasks — Error Handling

> **In `start/`, `./check` FAILS on purpose: 12 of 40 checks pass.** Tasks 2, 4, 5 and 6 turn the
> other 28 green. Tasks 1, 3 and 7 are inspection tasks: you run things, look, and answer questions.

Do the tasks in order: later tasks build on earlier ones. A green test tells you the fix works, the
inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change `OrderRepository`,
the constructors of `OrderService` and `OrderController`, or the class name `ApiExceptionHandler`:
the unit tests build the application by hand from exactly those. Do not fix the bug in
`OrderService.averageTotal`: it is the one real 500 you need.

---

## Task 1: See Five Client Mistakes Become 500s (10 min)

**Story:** *The mobile app shipped last week. Since then the on-call engineer has been paged every
night, and every time it was a customer typing something wrong. The mobile team says the app shows
"the server is down, try again later" for a typo in an order number. The security team has found
class names and SQL in API responses. Before you change anything, reproduce all of it.*

**Steps:**
1. `docker compose up -d`, then `./demo`. Five mistakes, all made by the client. Which status code
   did each get? What does each body tell a stranger about the server? What went into the log?
2. `./demo --scenario duplicate`. A valid order whose reference is already taken. Find the SQL
   statement and the constraint name in the response.
3. `./inspect`. How many of the 13 answers are right? Which mistakes does Spring itself know about
   (find the exception class names in the bodies of step 1)?
4. Open `ApiExceptionHandler`. Why does a body that is not JSON answer 500, when Spring knows it is
   a 400?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can say who has to act on a 4xx, and who on a 5xx
- [ ] You can name three things in these bodies that should never leave the server
- [ ] You can explain why a catch-all handler turned Spring's 400s into 500s
- [ ] You can say what an ERROR in the log should mean to the team

---

## Task 2: The Right Status Code for Every Error (25 min)

**Story:** *Make every mistake answer with the status code that says whose mistake it is, in one
standard shape, and with nothing from the inside of the server. A real bug must still be a 500.*

**Acceptance Criteria** (`./check 2`)
- [ ] `GET /api/orders/999` returns 404 as `application/problem+json`, with `title`, `status` and a
      `detail` that names the order — `ErrorHandlingIT.missingOrderIsNotFound`,
      `ErrorMappingTest.unknownOrderIsNotFound`
- [ ] Cancelling a shipped order returns 409 and the order stays SHIPPED
      — `ErrorHandlingIT.cancellingShippedIsConflict`, `ErrorMappingTest.cancellingShippedIsConflict`
- [ ] `?status=DONE` and `/api/orders/abc` return 400 — `ErrorHandlingIT.unknownStatusFilterIsBadRequest`,
      `ErrorHandlingIT.idThatIsNotANumberIsBadRequest`
- [ ] A body that is not JSON and an unknown product return 400, and nothing is saved
      — `ErrorHandlingIT.brokenJsonIsBadRequest`, `ErrorHandlingIT.unknownProductIsBadRequest`,
      `ErrorMappingTest.brokenJsonIsBadRequest`
- [ ] JSON sent as `text/plain` returns 415 — `ErrorHandlingIT.wrongContentTypeIsUnsupported`
- [ ] `DELETE /api/orders` returns 405 with an `Allow` header
      — `ErrorHandlingIT.wrongMethodIsMethodNotAllowed`
- [ ] `GET /api/nope` returns 404 — `ErrorHandlingIT.unknownPathIsNotFound`
- [ ] Every one of those is `application/problem+json`, and no 4xx body shows a class name, a stack
      trace or SQL — `ErrorHandlingIT.errorBodiesDoNotLeak`
- [ ] The real bug returns 500 as `application/problem+json` and says nothing about the inside
      — `ErrorHandlingIT.realBugIsAServerErrorThatSaysNothing`
- [ ] `./demo` prints `RESULT: OK`

**Hints:**
- Spring already knows that a body it cannot read is a 400 and a wrong method is a 405. What is
  stopping it from saying so?
- `ResponseEntityExceptionHandler` is a base class made for exactly this
- `ProblemDetail.forStatusAndDetail(...)`. An `@ExceptionHandler` method may return a
  `ProblemDetail` directly
- `orElseThrow()` with no argument throws `NoSuchElementException`. Throw an exception of your own
- Do not map `IllegalStateException` to 409 for the whole application. Why not?
- A `@RequestParam` can be an enum. Spring converts it, and knows what to answer when it cannot
- Keep one handler for `Exception`. What should its body say?

---

## Task 3: Inspect — The Error Responses (15 min)

**Story:** *One handler class, and most of the answers are right. Find out how much of that you
wrote, and how much Spring did.*

**Steps:**
1. `./demo`. Compare the five bodies with Task 1. Which fields does every body have? What is the
   `Content-Type`?
2. `./inspect`. Which rows are right that you wrote no code for? Who answered them?
3. `./inspect --bodies`. Read the body of row 8 (a product that does not exist). Before Task 2 it
   listed the products that do exist. Which is better for the client? Which is safer?
4. In `ApiExceptionHandler`, delete ` extends ResponseEntityExceptionHandler`. Run `./inspect`. What
   happened to rows 2 to 8, and why? Now add `spring.mvc.problemdetails.enabled=true` to
   `application.properties` and run it again. What changed, and why? **Put both back.**
5. Rows 9, 10, 11 and 13 are still wrong. Which task fixes which?
6. Pick the status code: (a) the body is not JSON, (b) the JSON is fine but the quantity is -5,
   (c) the order does not exist, (d) the order exists but has been shipped. Some teams answer (b)
   with 422. What is the argument?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can name the five standard fields of a `ProblemDetail` and say which RFC defines it
- [ ] You can explain what `ResponseEntityExceptionHandler` does for you
- [ ] You can say what `spring.mvc.problemdetails.enabled` does, and when Spring Boot ignores it
- [ ] You can explain the danger of `@ExceptionHandler(Exception.class)` and why you still keep one
- [ ] You can say when to use 400, 404, 409 and 422

---

## Task 4: Validation That Runs, Nested Objects and Lists Included (25 min)

**Story:** *The warehouse has an order with no postcode, for -5 keyboards, with a total of -210.00.
`Address` clearly says `@NotBlank postcode`, and `OrderLine` says `@Positive quantity`. Find out why
nobody checked, fix it, and tell the client exactly which fields are wrong.*

**Acceptance Criteria** (`./check 4`)
- [ ] No customer and a blank reference return 400 that names both, and nothing is saved
      — `ValidationIT.topLevelRulesAreChecked`
- [ ] A blank postcode and a line with quantity -5 return 400 that names `address.postcode` and
      `lines[1].quantity` — `ValidationIT.nestedRulesAreChecked`
- [ ] The 400 is `application/problem+json`, and `errors` lists **every** invalid field as
      `{"field": ..., "message": ...}`, sorted by field — `ValidationIT.everyInvalidFieldIsListed`
- [ ] No address and an empty list of lines return 400 that names `address` and `lines`
      — `ValidationIT.addressAndLinesAreRequired`
- [ ] The 400 shows no class names and no rejected object — `ValidationIT.validationErrorDoesNotLeak`
- [ ] A blank customer, and a line with no product, are 400s that name the field (the line used to
      be a 500) — `ValidationTest.blankCustomerIsRejected`, `ValidationTest.lineWithoutProductIsRejected`
- [ ] A valid order is still accepted — `ValidationTest.validOrderIsAccepted` (already passing)
- [ ] `./demo --scenario validation` prints `RESULT: OK`

**Hints:**
- An annotation on a field is only a note. Something has to be told to read it
- After the one-word fix, run the demo again before you write anything else. Was the order saved?
- The validator does not go inside a field unless that field says so. That includes the elements of
  a `List`
- `ResponseEntityExceptionHandler` has a method per Spring exception that you can override. The one
  you want is `handleMethodArgumentNotValid`
- `ProblemDetail.setProperty("errors", ...)` adds a field of your own to the body

---

## Task 5: A Duplicate Reference Is a 409 (15 min)

**Story:** *A customer's purchasing system sent the same order twice, with the same reference. The
second one failed, which is right. But it answered 500, the purchasing system retried it all night,
and before Task 2 the body showed our SQL and the name of the constraint. A duplicate is the
client's conflict, not our bug.*

**Acceptance Criteria** (`./check 5`)
- [ ] A new order with reference PO-1001 returns 409 as `application/problem+json`, the detail names
      PO-1001, and nothing is saved — `DuplicateReferenceIT.reusedReferenceIsConflict`,
      `DuplicateReferenceTest.duplicateReferenceIsConflict`
- [ ] The 409 shows no SQL, no constraint name and no class name
      — `DuplicateReferenceIT.conflictShowsNoSql`
- [ ] A new reference still gets 201 — `DuplicateReferenceIT.newReferenceIsAccepted` (already
      passing)
- [ ] `./demo --scenario duplicate` prints `RESULT: OK`

**Hints:**
- What does `save()` throw when Postgres refuses the insert? Read the log in the demo
- Catch it where you know what it means, and throw an exception of your own
- Do not answer with `e.getMessage()`. Write the detail yourself
- Why not check "does this reference exist?" before saving, and skip the constraint?
- Why not map every `DataIntegrityViolationException` in the application to 409?

---

## Task 6: Log the 5xx With Context, Not the 4xx (15 min)

**Story:** *A customer phones support: the reporting screen showed "Something went wrong". Support
opens the log and finds a hundred ERRORs that night, most of them typos, and no way to tell which
one was this customer's. Make the log useful: nothing at ERROR for a client mistake, and for a real
bug, one entry that the customer's complaint can be matched to.*

**Acceptance Criteria** (`./check 6`)
- [ ] A 500 is logged once, at ERROR, with the method, the path and the stack trace
      — `LoggingTest.serverErrorIsLoggedOnceWithTheRequest`
- [ ] The 500 body has an `errorId`, and the ERROR in the log has the same id
      — `LoggingTest.serverErrorHasAnIdInTheBodyAndTheLog`, `LoggingIT.realBugCanBeFoundInTheLog`
- [ ] A 404, a 400 and a 409 write nothing at ERROR and no stack trace
      — `LoggingTest.clientMistakesAreNotLoggedAsErrors` (passing since Task 2: keep it that way)
- [ ] `./demo --scenario bug` prints `RESULT: OK`
- [ ] `./check` prints 40 passes and no failures

**Hints:**
- An `@ExceptionHandler` method can take the `HttpServletRequest` as a parameter
- SLF4J: placeholders `{}` first, the exception as the last argument, and the stack trace is logged
- A random UUID is a fine id. Where else must it go?

---

## Task 7: The Error Map and the Log (15 min)

**Story:** *"How do you handle errors in your API?" Draw the map, show the log, and say what it
buys the people who call you and the people who run it.*

**Steps:**
1. `./inspect`. All 13 probes should be right. `./inspect --log`: which requests write anything to
   the log at all, at which level, and from which logger?
2. Write down one line per status code this API returns for an error: the code, its name, when it
   is returned, and who produces it (you or Spring). There are six.
3. Row 11 still writes two WARN lines. Who writes them? Is that a problem?
4. Before Task 2 an error body was `{"error", "message", "trace"}`. Describe the error-handling code
   a client had to write then, and the code it writes now.
5. A request fails with 500. What does the client see, what does the log see, and how does support
   get from one to the other?
6. Your alerting fires on "more than 10 ERRORs in 5 minutes". What did that mean in `start/`? What
   does it mean now?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can draw the error part of the status-code map from memory
- [ ] You can say what a client gains from one error format
- [ ] You can say what belongs in an error body and what belongs only in the log
- [ ] You can give the 90-second answer to "how do you handle errors in a Spring REST API?"

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- How do you handle errors in a Spring REST API? (One `@RestControllerAdvice` class. It extends
  `ResponseEntityExceptionHandler`, so Spring's own exceptions keep their correct codes: 400, 404,
  405, 415. I add an `@ExceptionHandler` for each exception of my own domain: not found is 404, a
  state conflict or a duplicate is 409. Validation is a 400 that lists every invalid field. Every
  error has the same shape, RFC 9457 `ProblemDetail`, sent as `application/problem+json`. One last
  handler for `Exception` answers 500 with no details and an error id, and logs the stack trace
  with the same id. Class names, SQL and stack traces never go to the client.)
- Why not `@ExceptionHandler(Exception.class)` and return 500 for everything? (It also catches the
  exceptions Spring throws for bad requests, so a typo in a URL becomes "the server is broken". The
  client cannot tell its own mistake from an outage, retries what can never work, and your alerts
  fire for nothing. A catch-all is fine as the last line of defence, after the specific handlers.)
- What does `spring.mvc.problemdetails.enabled` do? (In Spring Boot 4 it is still off by default.
  When on, Boot registers its own `ResponseEntityExceptionHandler` subclass, ordered first, so
  Spring's exceptions answer as `ProblemDetail`. It backs off as soon as you have your own subclass
  of `ResponseEntityExceptionHandler`. It does nothing for your own exceptions.)
- 400, 404, 409 or 422? (400: the request itself is wrong, it cannot be read or a value is invalid.
  404: the URL names something that does not exist. 409: the request is fine, but the current state
  does not allow it: a shipped order, a reference that is taken. 422 is used by some APIs for "valid
  JSON, invalid content"; 400 is just as correct. Pick one and be consistent.)
- Why did validation not run? (The constraint annotations do nothing by themselves. For a
  `@RequestBody` Spring validates only when the parameter has `@Valid` or `@Validated`. And the
  validator only goes inside a nested object, or into the elements of a list, when that field is
  marked `@Valid` too.)
- This endpoint returns a 500 with a NullPointerException. How do you find the bug? (Reproduce it
  with the exact request. Read the stack trace from the top down to the first line of our own code.
  Ask which value was null and who was supposed to set it. If the client sent something wrong, the
  fix is validation and a 4xx, not a null check that hides it. Then write the test that would have
  caught it.)
- A unique constraint fails. What should the client get? (409 Conflict, with a detail you wrote:
  "an order with reference PO-1001 already exists". Not the exception message, which has SQL and
  the constraint name in it. Keep the constraint even if you check first: two requests can both pass
  the check, and only the database sees both.)
- What do you log for a 4xx, and for a 5xx? (A 4xx is the client's mistake and normal traffic:
  nothing, or one line at INFO without a stack trace. A 5xx is ours: once, at ERROR, with the
  method, the path, the stack trace and an id that the client also gets. Alerts go on ERROR, so
  ERROR must mean "somebody on our side has to look".)

## Tips for Interviewers

- Start with "a customer types an order id that does not exist, what do they get?" and listen for
  404 and for who decides it. Then ask what a 500 tells the client.
- In Task 2, watch whether the candidate deletes the catch-all or keeps it as a last resort. Ask
  what the body of a real 500 should contain and where the stack trace goes.
- A candidate who maps `IllegalStateException` or `NoSuchElementException` globally has fixed the
  test and created the next bug. Ask what else throws those.
- In Task 4 the first `@Valid` is found quickly. The follow-up that separates levels: "the postcode
  is still blank and the order was saved. Why?" Then: "the form has three wrong fields. What does
  the client get back?"
- In Task 5, a candidate who writes `existsByReference` first and skips the constraint has a race.
  Ask what happens when two requests arrive at the same time
  ([`11-constraints-and-races`](../11-constraints-and-races/)).
- In Task 6, ask "support has a screenshot of the error. How do they find it in the log?" An answer
  with an id that is in both is the senior one.
- For senior candidates: tracing ids (`traceparent`) instead of a home-made `errorId`, what a
  gateway adds, and where `type` URIs in `ProblemDetail` start to pay off.
