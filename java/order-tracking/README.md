# Order Tracking — Live Coding Practice

A food delivery platform consumes a stream of order events and has to answer "what state is this
order in?", "which zones are running late?" and "which restaurants are busiest?". It tests a small
state machine, the realities of a message stream (duplicates, out-of-order delivery), sliding
windows over time with an injected `Clock`, and correctness under many consumer threads. Delivery
Hero's own engineering writing says tests must cover duplicated and out-of-order messages, and a
2026 bar-raiser round was described as "a simple stream-processing style problem, data
continuously coming in".

Two ways to work through it:

- **Challenge:** [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). The stories and acceptance criteria
  only; you design the code and the tests. Time box: **45 minutes**, as in the interview.
- **Guided:** [`TASKS_GUIDED.md`](TASKS_GUIDED.md). The same five tasks, step by step: the code,
  the tests, the output you should see and why. About two hours.

## Tech Stack

- **Java 21**, **JUnit 5, Mockito 5, AssertJ 3**, Maven wrapper. No Spring, no database, no Kafka.

## Getting Started

- JDK 21+
- `./mvnw test`. The first real test is `@Disabled("story 1: remove this line to begin")`.

## Check Your Work

`checks/` holds the official checks: the worked solution's own tests, one folder per task. They
stay out of `./mvnw test` so they don't give the answers away. Write your own tests first, then:

```bash
./mvnw test -Dcheck=1      # the checks for Task 1 (2 to 5 for the others)
./mvnw test -Dcheck=all    # every check
```

The checks call the skeleton's `OrderTracker`, `OrderEvent` and `OrderDetails`, plus
`canTransitionTo` and `canReach` on `OrderState` and the exceptions listed under "What the checks
expect" at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

## How the Interview Runs

One user story at a time. Open [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), cover everything
below the current task, start a timer.

## Solution

`git checkout solutions/order-tracking` then `./mvnw test`.

Reset to the skeleton: `git checkout main -- java/order-tracking`.
