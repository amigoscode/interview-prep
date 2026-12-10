# Rate Limiter — Live Coding Practice

A favourite live-coding task across the industry. It tests the same two things as the
ledger, a small stateful domain and correctness under many threads, plus one new skill: making
time-dependent code testable by injecting a `Clock`.

Two ways to work through it:

- **Challenge:** [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). The stories and acceptance criteria
  only; you design the code and the tests. Time box: **30 minutes**, as in a real interview.
- **Guided:** [`TASKS_GUIDED.md`](TASKS_GUIDED.md). The same four tasks, step by step: the code,
  the tests, the output you should see and why. About an hour and a half.


## Tech Stack

- **Java 21**, **JUnit 5, Mockito 5, AssertJ 3**, Maven wrapper. No Spring, no database.

## Getting Started

- JDK 21+
- `./mvnw test`. The first real test is `@Disabled("story 1: remove this line to begin")`.

## How the Interview Runs

One user story at a time. Open [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), cover everything
below the current task, start a timer.

## Solution

`git checkout solutions/rate-limiter` then `./mvnw test`.

Reset to the skeleton: `git checkout main -- java/rate-limiter`.
