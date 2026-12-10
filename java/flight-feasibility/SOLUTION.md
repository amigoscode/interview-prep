# Flight Feasibility: Worked Solution

Read this after your own attempt. The code is the answer to the coded tasks; this file is the
answer to everything the brief leaves open, plus the discussion questions in
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

The brief is ambiguous on purpose. Below, every gap has the reading this solution chose, why, and
the alternatives. None of the alternatives is wrong. What matters in the interview is that you
noticed, chose, said so, and pinned it with a test.

## The interpretations

| Question | This solution | Why | Alternatives |
|---|---|---|---|
| Which band is exactly 150 passengers in? | The 12,000 km band. | The brief says "150 passengers or fewer". This one is not really open; it is the most often misread line. | None defensible. Writing `< 150` is a bug. |
| Is a distance exactly at a limit allowed (12,000, 8,000, 3,000 km)? | Yes. Only a distance strictly over the limit breaks the rule. | "Cannot exceed" and "not exceed" mean "at most". | Treat the limit as forbidden for a safety margin. Then say so, and pin it. |
| Is a flight of exactly 9,000 km "long-distance"? | No. | "Longer than 9,000 km" is strict. | Inclusive, if the business says "9,000 and over". |
| "Between 06:00 and 14:00": are 06:00 and 14:00 allowed? | Yes, both ends included. | In everyday and timetable use "between 6 and 2" includes both. A departure slot at 14:00 sharp would surprise nobody. | Half-open `[06:00, 14:00)`, the usual shape for time ranges in code. Strongest alternative. |
| "Before 15:00": is 15:00 allowed? | No. 14:59:59 is the last allowed time. | "Before" is strict. | Inclusive, if the business means "by 15:00". |
| What does "travelling west" mean? | The shortest way from departure to arrival has a westward part: the longitude difference, normalised into (-180, 180], is negative. | It is the sign of the east-west part of the initial great-circle bearing, so the two ways of computing it agree. Barcelona to London is west, Tokyo to Los Angeles is east. | (a) Raw `arrivalLon < departureLon` (wrong across the antimeridian). (b) "Mostly west": initial bearing between 225 and 315 degrees. Then Barcelona to London (initial bearing about 352) is not westbound, which contradicts Task 12. (c) Use the rhumb line. Same sign as ours. |
| Due north or south? | Not westbound. | No westward movement at all. | None defensible. |
| Exactly 180 degrees of longitude apart? | East. | Both ways round are the same length; normalising into (-180, 180] gives +180. Picked for determinism. | West. Either is fine if it is deterministic and tested. |
| Departure or arrival at a pole? | Not westbound. | Longitude means nothing there: from a pole every direction is south, towards one every direction is north. | Reject polar flights. |
| What timezone is `takeOffTime` in? | Wall-clock time at the departure airport, compared as given. | That is how an airport curfew or slot window works, and the brief gives no zone. | (a) UTC, as ICAO flight plans file times. (b) Change the contract to an `OffsetDateTime` or add an IATA code and look the zone up. Both are contract changes to agree with the client first. |
| One violation or all of them? | All of them, one message per broken condition. | The brief asks for "a list of feedback messages"; an operator fixing a plan wants every problem at once. | None defensible for the rules. Only the next question is open. |
| Are the two westbound conditions one rule or two? | Two violations: "too late" and "too far" each get a message and a code. | The operator has to know which condition failed (Task 6), and Task 13 wants a code per violation. | One message naming both conditions. Acceptable if it is explicit. |
| Rounding the distance? | Never before comparing. Messages show one decimal. | Rounding first moves the boundaries (12,000.4 would pass). | Round down to whole km for the comparison, as some operators do. |
| Is an infeasible flight an error? | No: `200` with `feasible: false`. | The request was understood and answered; "no" is the answer. `400` means "I could not understand you". | `422 Unprocessable Content`: arguable, but it makes clients treat a valid answer as a failure and the brief asks for a verdict. |

## What was built, task by task

| Task | Where | Tests |
|---|---|---|
| 1. Haversine distance | `HaversineDistanceCalculator`, `Coordinates` | `Task1HaversineDistanceTest` |
| 2. Maximum range | `rule/MaximumRangeRule` | `Task2MaximumRangeRuleTest` (exact boundaries), `FlightFeasibilityApiTest.Task2MaximumRange` |
| 3. Endpoint | `FlightPlanController`, `FeasibilityService`, `FeasibilityResponse` | `FlightFeasibilityApiTest.Task3Endpoint`, `Task7FeasibilityServiceTest` |
| 4. Logging | `FlightPlanController` (SLF4J) | `Task4LoggingTest` |
| 5. Long-distance window | `rule/LongDistanceTakeOffWindowRule` | `Task5LongDistanceWindowRuleTest`, `FlightFeasibilityApiTest.Task5LongDistanceTakeOffWindow` |
| 6. Westbound | `rule/WestboundRule` | `Task6WestboundRuleTest`, `FlightFeasibilityApiTest.Task6Westbound` |
| 7. Extensibility | `rule/FeasibilityRule`, `AssessedFlight`, `FeasibilityService` | `Task7FeasibilityServiceTest`, `Task7ExtensibilityApiTest` |
| 8. Validation | `FlightPlanRequest` constraints, `ApiExceptionHandler` | `FlightFeasibilityApiTest.Task8Validation` |
| 9. Bad requests vs infeasible flights | `ApiExceptionHandler` | `FlightFeasibilityApiTest.Task9BadInput`, `Task9ServerErrorApiTest` |
| 10. A new rule, live | `rule/NightCurfewRule` (option 1), off by default | `Task10NightCurfewRuleTest`, `Task10NightCurfewApiTest` |
| 11. Configurable limits | `rule/FlightRulesProperties`, `application.yml` | `Task11ConfigurableLimitsTest` |
| 12. Travelling west, correctly | `FlightDirection` | `Task12FlightDirectionTest`, `FlightFeasibilityApiTest.Task12TravellingWest` |
| 13. Machine-readable feedback | `RuleViolation`, `FeedbackMessages`, `messages*.properties`, `FeedbackLocaleConfiguration` | `FlightFeasibilityApiTest.Task13MachineReadableFeedback`, `Task13FeedbackMessagesTest`, `Task13FeedbackLocaleTest` |

The HTTP tests (`FlightFeasibilityApiTest`) only use flights at least 50 km and one minute away
from a limit, so they hold under any reading of the boundaries. The exact boundaries are pinned in
the rule unit tests, where a distance of exactly 12,000 km can actually be built. Over HTTP you
cannot choose coordinates that land on 12,000.000 km.

## The request flow

```
POST /api/flights/feasibility
  -> @Valid FlightPlanRequest           400 + field errors if invalid (Task 8)
  -> FlightPlan (domain, non-null)
  -> FeasibilityService
       distance once -> AssessedFlight(plan, distanceKm, westbound)
       every FeasibilityRule bean, in @Order -> List<RuleViolation(code, args)>
  -> FeedbackMessages: code + args + locale -> sentence (Task 13)
  -> 200 { feasible, feedback[], violations[{code, message}] }
```

## Discussion answers

**Task 1. How accurate is Haversine?** It assumes a sphere. Against the WGS-84 ellipsoid
(Vincenty) the error is up to about 0.5%, so roughly 60 km on a 12,000 km flight. A real flight is
longer than the great circle anyway (airways, winds, holding). The brief asks for Haversine and its
limits are thousands of km apart, so it is good enough. It is not good enough to plan fuel with,
and a flight within a few tens of km of a limit should not be planned to the kilometre. Other
traps: integer division, rounding too early, and `asin` of a value a hair above 1 for antipodal
points, which gives `NaN`. The calculator clamps it.

**Task 3. Why is an infeasible flight a `200` and not a `400`?** `4xx` says the client sent
something wrong. A well-formed plan that breaks a rule is a successful answer to "is this
feasible?". With a `400` a client cannot tell "your JSON is broken" from "your flight is too long".
`422` is the closest arguable alternative; it still makes clients treat the normal "no" as a failure.

**Task 4. Why `{}` placeholders?** Concatenation builds the string even when the level is off.
Placeholders format only if the line is logged, and keep the template constant, which log tools
group by. Worth logging: the flight number on each assessment (`info`), the verdict and codes
(`debug`), and every `5xx` with its stack trace (the container does that). Never log: credentials,
tokens or personal data. There is none here; passenger names would be. Log injection is real too:
`flightNumber` is user input, so validation limits it to letters and digits, and a CR/LF cannot end
up in the log.

**Task 7. The trade-off accepted.** Each rule is a class behind `FeasibilityRule`, and Spring
injects them all into the service as a `List`. Adding a rule is one class plus a line of wording in
`messages.properties`; no rule or service changes. The cost:

- Indirection. You cannot see every rule by reading one method; you have to find the
  implementations.
- Order. Spring sorts the list by `@Order`, and the feedback order is the rule order. Without
  `@Order` the order follows bean registration, which follows classpath scanning: stable in
  practice, but not a contract. Task 13 makes it client-visible, so every rule has an `@Order`.
- Rules are independent. A rule that depends on another (for example "skip this if the flight is
  already out of range") does not fit this shape without a priority or short-circuit concept.

"Isn't an interface overkill for three rules?" The brief itself says "maintainable and easy to
extend", and Task 10 is the test of it. With `if` blocks in one method every new rule edits the
same method and the same test class. With the interface, a new rule cannot break an old one.

**Task 8. Why boxed types?** With a primitive `double`, a missing `departureLatitude` deserialises
to `0.0`, a real point on the equator, and the API answers about the wrong flight. Boxed, a missing
field is `null` and fails `@NotNull`. Same for `passengers`: a primitive `0` would be reported as
"must be positive", which hides that the field is missing. The error body is an RFC 9457
`ProblemDetail` with an `errors` map, one entry per field, every field at once.

**Task 9. What is wrong with `@ExceptionHandler(Exception.class)`?** It turns real bugs into tidy
responses. Usually nothing gets logged, the status is often wrong (a `400` for a
`NullPointerException`), and it can shadow Spring's own correct answers (`405`, `415`). This
solution extends `ResponseEntityExceptionHandler`, overrides only the two `400` cases, and leaves
everything else alone: a genuine bug is a `500`, logged with its stack trace, with nothing internal
in the body (`Task9ServerErrorApiTest`). For `"25:99"`, the `400` names the field but never echoes
Jackson's message, which contains class names.

**Task 10. Which rule, and what to watch.** Option 1, the curfew, is implemented as
`NightCurfewRule`: one class, no other file touched. It is switched off by default
(`flight.rules.night-curfew.enabled`), so the API still answers the brief as written. The window
spans midnight, so the condition is `!t.isBefore(23:00) || !t.isAfter(05:00)`. The tempting `&&`
version is never true, and the `02:00` test catches it. "Between" includes both ends, the same
reading as the long-distance window. Options 2 and 3 are the same shape: one `@Component`, one
`@Order`, one message line.

**Task 11. "Without a deploy" is still a restart.** `@ConfigurationProperties` on a validated
record: a negative distance, a missing section, `"soon"` as a time, or an earliest take-off after
the latest all stop the application at startup. Changing a value needs a restart, not a rebuild.
Changing limits at runtime (a database or config server, `@RefreshScope`) costs you a reload path,
thread-safety for the values, an audit trail of who changed a safety limit, and tests for "the
limit changed mid-request". Should the rules themselves be configurable? Thresholds yes; rule
logic no. Once the config can express arbitrary conditions you have written a rules engine with no
tests and no types.

**Task 12. Naive vs correct.** The naive `arrivalLon < departureLon` is right for every route
that does not cross the antimeridian, which is most of Europe and the Americas. It is wrong for the
Pacific: Tokyo to Los Angeles would be "westbound", and fail as too long and too late. The correct
version is three lines: normalise the difference into (-180, 180] and test the sign. That equals
the sign of the initial great-circle bearing's east-west part, so no trigonometry is needed. Poles
and same-meridian flights are decided explicitly (see the table). Shipping the naive version with a
comment is fine for a system that only ever sees European routes. It is not fine here, because
the input is any coordinate on Earth and the fix is cheap.

**Task 13. Codes, rollout and translation.** Each violation now has a stable `code` (for example
`WESTBOUND_TAKE_OFF_TOO_LATE`), and the response gained a `violations` list of `{code, message}`.
The change is additive: `feasible` and `feedback` are byte-for-byte what they were, so a client
that ignores unknown fields is unaffected, and `feedback[i] == violations[i].message`. Rollout:
ship the additive field, tell the string-matching team to switch to `code`, and only after that is
done, if ever, deprecate `feedback` (or put a `v2` media type or path in front of a breaking
change). Codes are `String` constants declared in each rule, not a central enum, so a new rule
still touches no shared file. Translation: rules emit a code and arguments, never a sentence.
`FeedbackMessages` resolves them through Spring's `MessageSource` with the request's
`Accept-Language`, limited to the languages there are files for (English and Spanish). Anything
else gets English, with English number formatting too, so nobody gets an English sentence with
French separators. A new language is a new `messages_xx.properties` file and one line in
`FeedbackLocaleConfiguration`. The order of violations is the `@Order` of the rules, the same on
every request, which matters now that clients index into the list.
