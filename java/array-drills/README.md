# Array Drills — Live Coding Practice

Five short array and collections problems of the kind Delivery Hero puts in its one-hour CoderPad
round: largest, second largest and kth largest; maximum subarray (Kadane); index pairs that sum to
K; a binary search over sorted order timestamps; and the rider's final destination with a
`HashSet`, rewritten with streams and `Collectors`. None is hard on its own. What the round tests
is whether you pin down the spec before typing (duplicates? empty input? what if there is no
answer?), state the complexity out loud, and then prove it with tests. Time box: **50 minutes**
for all five. The real round gives you one problem, so for a one-hour mock the interviewer picks
two or three tasks and leaves time for the questions at the end.


## Tech Stack

- **Java 21**, **JUnit 5, AssertJ 3**, Maven wrapper. No Spring, no database.

## Getting Started

- JDK 21+
- `./mvnw test`. The first real test is `@Disabled("story 1: remove this line to begin")`.

## Check Your Work

`checks/` holds the official checks: the worked solution's own tests, one folder per drill. They
stay out of `./mvnw test` so they don't give the answers away. Write your own tests first, then:

```bash
./mvnw test -Dcheck=largest-elements   # the checks for Task 1
./mvnw test -Dcheck=all                # every check
```

The folders are `largest-elements` (Task 1), `max-subarray` (Task 2), `pair-sum` (Task 3),
`order-timeline` (Task 4), `destination-city` (Task 5 and its streams rewrite) and `zone-stats`
(Task 5, Follow-up 2). The checks call only the classes and methods already in the skeleton. The
stretch goals are checked too, in their own group, so they fail until you build them. The few
details the tasks leave open are listed under "What the checks expect" in
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

A check that runs longer than 10 seconds fails, so an endless loop or a deadlock shows up as a
failure instead of a build that never ends.

## How the Interview Runs

One user story at a time. Open [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), cover everything
below the current task, start a timer. Talk through the approach and its complexity first, then
write the code, then the tests.

## Solution

`git checkout solutions/array-drills` then `./mvnw test`.

Reset to the skeleton: `git checkout main -- java/array-drills`.
