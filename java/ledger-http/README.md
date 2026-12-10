# Ledger over HTTP — Live Coding Practice

The classic fintech take-home: *"a money transfer app with a REST API, in memory, no Spring, must
handle concurrency"*. This project uses **Javalin**, a small Spring-free HTTP library, so nothing
hides the code you wrote. It is also the natural place to show **Mockito**:
the HTTP handlers are tested against a mocked `Ledger`.

**Do `ledger` first.** This project ships the same `Ledger` skeleton in
`src/main/java/com/amigoscode/ledger`; copy your finished ledger over it (or check out
`solutions/ledger` and copy from there). With the skeleton in place every endpoint
returns 500.

Two ways to work through it (optional):

- **Challenge:** [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). The stories and acceptance criteria
  only; you design the code and the tests. Budget one evening.
- **Guided:** [`TASKS_GUIDED.md`](TASKS_GUIDED.md). The same four tasks, step by step: the code,
  the tests, the output you should see and why. About two hours.


## Tech Stack

- **Java 21**
- **Javalin 6** with Jackson for JSON
- **JUnit 5, Mockito 5, AssertJ 3**, Maven wrapper
- No Spring, no database

## Getting Started

- JDK 21+
- `./mvnw test`. `appStartsAndStops` is green; the first real test is
  `@Disabled("story 1: remove this line to begin")`.
- Run it: `LedgerApp.main` from the IDE, then `curl -s localhost:7070/accounts/A`

## Check Your Work

`checks/` holds the official checks: the worked solution's own tests, one folder per task. They
stay out of `./mvnw test` so they don't give the answers away. Write your own tests first, then:

```bash
./mvnw test -Dcheck=1      # the checks for Task 1 (2, 3 and 4 for the others)
./mvnw test -Dcheck=all    # every check
```

The checks start your app with `new LedgerApp(ledger).javalin()`, on a free port on 127.0.0.1.
Most of them use a mocked `Ledger`, the rest your real one. They expect the JSON fields and status
codes in each task, plus the few names listed under "What the checks expect" in
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

## Solution

`git checkout solutions/ledger-http` then `./mvnw test`. The branch includes the finished
ledger it depends on.

Reset to the skeleton: `git checkout main -- java/ledger-http`.
