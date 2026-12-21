# Protection Platform — Live Coding Practice

A small two-service codebase from the life insurance world, for a **75-minute live technical
exercise**: you clone a repo you have never seen, share your screen, and add features and tests with
two engineers watching, as in the round UnderwriteMe runs for junior software engineers. The code is
our own and is not any company's interview exercise; it is modelled on the product the role works
on.

What the round grades, in the company's own words: clean, modular code with a clear separation
between domain logic and technical concerns; a pragmatic, incremental approach; a well-structured,
purposeful automated test suite. It cares more about how you think and collaborate than about
finishing.

## The business in two minutes

A financial adviser is helping a client buy **protection insurance**: life cover (pays out on
death) or critical illness cover (pays out on a serious diagnosis). Instead of filling in nine
insurers' forms, the adviser fills in **one application** and gets every insurer's **underwritten**
answer at once: accepted at a price, accepted with a **loading** (a percentage on top, for example
for high blood pressure), **referred** (an underwriter needs medical evidence first),
**postponed** (not now) or **declined**.

Two services make that happen:

| Module | What it is | Can you change it? |
|---|---|---|
| `rules-engine/` | The **Underwriting Rules Engine**. Given one applicant and one insurer, it decides and returns the standard monthly price. Another team owns it. | **No.** Read it, don't edit it. |
| `quote-service/` | The **Protection Platform** service advisers call. It sends the application to every insurer on the panel and returns the answers. | **Yes**: this is where you work. |

## Tech Stack

- **Java 21** (compiled for 21; any JDK from 21 up runs it)
- **Spring Boot 3.5**, Spring Web, `RestClient`
- **JUnit 5, AssertJ, Mockito** (from `spring-boot-starter-test`)
- **Gradle** with the wrapper included, two modules
- No database, no Docker, no cloud

Don't add libraries or frameworks, and don't change the build: everything you need is already
there.

## Getting Started

```bash
./gradlew build                     # compiles both modules and runs the tests
./gradlew :rules-engine:bootRun     # terminal 1: rules engine on http://localhost:8090
./gradlew :quote-service:bootRun    # terminal 2: quote service on http://localhost:8080
```

Then send an application ([`requests.http`](requests.http) has ready-made ones for IntelliJ's HTTP
client):

```bash
curl -s localhost:8080/quotes -H 'Content-Type: application/json' -d '{
  "applicant": {"name": "Sam Taylor", "dateOfBirth": "1990-03-15", "smoker": false,
                "heightCm": 178, "weightKg": 76},
  "cover": {"type": "LIFE", "sumAssured": 250000, "termYears": 25},
  "disclosures": ["HIGH_BLOOD_PRESSURE"]
}'
```

`disclosures` are the conditions the applicant told us about: `ASTHMA`, `TYPE_2_DIABETES`,
`HIGH_BLOOD_PRESSURE`, `CANCER_LAST_5_YEARS`, `HEART_ATTACK`.

To see an insurer go down, start the engine with
`./gradlew :rules-engine:bootRun --args='--rules-engine.unavailable-insurers=summit'`.

In IntelliJ: File, Open, pick the `protection-platform` folder (it imports as a Gradle project).
Turn off Copilot and any AI assistant: the round forbids them, so practise without.

## The Rules Engine API

`POST http://localhost:8090/decisions`, one call per insurer:

```json
{ "insurerId": "northwind", "age": 36, "smoker": false, "heightCm": 178, "weightKg": 76,
  "coverType": "LIFE", "sumAssured": 250000, "termYears": 25, "disclosures": ["ASTHMA"] }
```

```json
{ "insurerId": "northwind", "outcome": "ACCEPT", "loadingPercent": 25,
  "standardMonthlyPremium": 12.50, "reasons": ["High blood pressure: +25%"] }
```

- `outcome` is `ACCEPT`, `REFER`, `POSTPONE` or `DECLINE`
- The customer pays `standardMonthlyPremium` plus `loadingPercent` percent of it
- `REFER` comes with the standard price (if the medical evidence comes back clean); `POSTPONE` and
  `DECLINE` come with no price
- The engine trusts the `age` it is sent: working it out is the caller's job
- `404` for an unknown insurer, `503` when that insurer's rules are unavailable

## The Exercise

- **Challenge:** [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). The stories and acceptance criteria,
  one at a time, as the interviewers would give them, plus the interviewers' run sheet and scorecard.
  **75 minutes.**
- **Guided:** [`TASKS_GUIDED.md`](TASKS_GUIDED.md). The same tasks step by step, milestone by
  milestone: the code, the tests and why. About two hours.

Practise the habit the round looks for: small milestones, each ending with green tests and a
commit, and say out loud what you are doing and why.

## Check Your Work

`checks/` holds the official checks: the worked solution's tests, one folder per task. They start
the quote service against a stand-in rules engine and talk to it over HTTP only, so they do not care
how you organise the code inside. They stay out of `./gradlew build`; write your own tests first,
then:

```bash
./gradlew :quote-service:test -Pcheck=1     # or 2, 3, 4
./gradlew :quote-service:test -Pcheck=all
```

On the starting code, 4 of the 16 checks pass (three for Task 1 and one for Task 4 that passes
only because the endpoint doesn't exist yet).

## Solution

A complete, tested solution is on the `solutions/protection-platform` branch:

```bash
git diff main solutions/protection-platform -- java/protection-platform
```
