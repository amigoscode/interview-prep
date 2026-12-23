# Tenancy Application: Take-Home or Live Round

> **On `main`, `./mvnw test` FAILS on purpose, with exactly 4 failures in
> `ApplicationServiceTest$SendToTenantsTest`.** That is Part 1 of the exercise, not a broken checkout.

A small plain-Java codebase for a UK lettings workflow. A letting agent creates an application to
rent a flat, adds the tenants, and sends it to them. Each tenant then submits their referencing
details (income, employer, previous address). Once every tenant has done that, the application goes
to an external referencing agency, and every tenant is told the outcome.

The exercise has four parts in the shape many product companies use for their domain take-homes:
fix failing validation tests, fix a workflow bug that has no tests, pick one extension and build it
with tests, then extend the design for a new requirement. It tests reading code before changing it,
date boundaries, state machines, idempotency, test doubles you write yourself, and open/closed
design. Time box: **90 minutes** live, or about **2 hours** as a take-home.

## Tech Stack

- **Java 21**, **JUnit 5, AssertJ 3**, Maven wrapper. No Spring, no database, no mocking library: the
  test doubles are small hand-written classes.

## Getting Started

- JDK 21+
- `./mvnw test`. Expected result on `main`: **`Tests run: 22, Failures: 4, Errors: 0, Skipped: 0`**.
- Start in `src/main/java/com/amigoscode/tenancy/service/ApplicationService.java`. Its Javadoc is the
  spec the tests encode.

## The Domain

| Rule | Where |
|---|---|
| An application can only be sent while it is a DRAFT and has at least one tenant | `sendToTenants` |
| The holding deposit was paid no more than 15 days ago (day 15 is allowed, day 16 is not) | `sendToTenants` |
| Every tenant has a valid email address, not shared with another tenant | `sendToTenants` |
| Every tenant is at least 18 on the move-in date | `sendToTenants` |
| Each tenant then submits annual income, employer and previous address | `submitReferencingDetails` |
| Referencing runs once **every** tenant has submitted | `submitReferencingDetails` |
| Passed: every tenant gets "sign your tenancy". Failed: every tenant gets "unsuccessful" | `notifyOutcome` |

The 15-day window comes from real UK lettings law: a landlord must agree the tenancy within 15 days
of taking a holding deposit, unless both sides agree otherwise.

```
src/main/java/com/amigoscode/tenancy/
├── domain/
│   ├── TenancyApplication.java   the aggregate: tenants, dates, rent, status
│   ├── Tenant.java               a tenant and (once submitted) their referencing details
│   ├── TenantId.java
│   ├── ReferencingDetails.java   income, employer, previous address
│   └── ApplicationStatus.java    DRAFT / SENT
├── port/
│   ├── EmailSender.java          invite, sign tenancy, unsuccessful
│   ├── ReferencingService.java   the external referencing agency (billed per call)
│   └── ReferencingOutcome.java   PASSED / FAILED
└── service/
    ├── ApplicationService.java   start here
    ├── SendResult.java           sealed: Sent or Rejected(problems)
    └── Problem.java
```

## How the Interview Runs

One part at a time. Open [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), cover everything below the
current part, start a timer. Run the tests and read the failures out loud before you touch the code.

## Solution

`git checkout solutions/tenancy-application` then `./mvnw test` (all green). `SOLUTION.md` on that
branch explains every fix, all four Part 3 options and the Part 4 design, with model answers to the
follow-up questions.

Reset to the skeleton: `git checkout main -- java/tenancy-application`.
