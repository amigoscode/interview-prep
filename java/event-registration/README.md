# Event Registration — Live Coding Practice

Build the core of an event booking system: validate participants against event requirements,
enforce capacity, manage a first-in-first-out waitlist, and promote the next participant when a
place becomes available. It tests state transitions, validation, ordering, and careful handling of
duplicates. Time box: **35 minutes**.

## Tech Stack

- **Java 21**, **JUnit 5, AssertJ 3**, Maven wrapper. No Spring, no database.

## Getting Started

- JDK 21+
- `./mvnw test`. The first real test is `@Disabled("story 1: remove this line to begin")`.

## Check Your Work

`checks/` holds the official checks: the worked solution's own tests, one folder per task. They
stay out of `./mvnw test` so they don't give the answers away. Write your own tests first, then:

```bash
./mvnw test -Dcheck=1      # the checks for Task 1 (2, 3 and 4 for the others)
./mvnw test -Dcheck=all    # every check
```

The checks call only the four methods already in the skeleton. Each task's checks pass with just
that task done: the Task 3 checks watch waitlist positions, and the Task 4 checks confirm who was
promoted. [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md) lists the few rules the checks pin down and the
open ones they leave alone.

## How the Interview Runs

One user story at a time. Open [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), cover everything
below the current task, start a timer. Talk through the data structures and return values first,
then write the code and tests.

## Solution

`git checkout solutions/event-registration` then `./mvnw test`. `SOLUTION.md` on that branch has
the interpretations it chose, the waitlist traces and model answers to the follow-up questions.

Reset to the skeleton: `git checkout main -- java/event-registration`.
