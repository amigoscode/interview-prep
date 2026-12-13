# Backend Concepts

Small Spring Boot projects that each teach one concept interviewers keep asking about. Every project
is **broken first**: you run it, watch the problem happen on your own machine, fix it, then inspect
what your fix changed.

These are for learning a concept step by step. The timed live-coding rounds are in the other folders
under [`java/`](../).

## Projects

| # | Track | Project | You watch this go wrong |
|---|---|---|---|
| 01 | Junior / mid | [@Transactional](junior-mid/01-transactional/) | A transfer fails and the money is gone from the sender |
| 02 | Junior / mid | [Fetch types and N+1](junior-mid/02-fetch-types-n-plus-one/) | One request runs 201 SQL statements |
| 03 | Junior / mid | [Indexes](junior-mid/03-indexes/) | Postgres reads 1,000,000 rows to return 1 |
| 04 | Junior / mid | [SQL traps and slow queries](junior-mid/04-sql-traps-and-slow-queries/) | A report silently drops every customer without a paid order |
| 05 | Junior / mid | [REST API design](junior-mid/05-rest-api-design/) | A link checker sends 3 GETs and 3 orders are cancelled |
| 06 | Junior / mid | [Error handling](junior-mid/06-error-handling/) | Five client mistakes get five 500s with a stack trace, and five ERRORs in the log |
| 07 | Junior / mid | [Thread safety](junior-mid/07-thread-safety/) | 1,000 requests are answered, the counter says 915 |
| 08 | Junior / mid | [Locking](junior-mid/08-locking/) | Two buyers both get the last item in stock |
| 09 | Junior / mid | [Idempotency](junior-mid/09-idempotency/) | One payment is retried and the customer is charged twice |
| 10 | Junior / mid | [Isolation levels](junior-mid/10-isolation-levels/) | A bank statement whose lines add up to 1000 and whose total says 1100 |
| 11 | Junior / mid | [Constraints and races](junior-mid/11-constraints-and-races/) | Two signups with the same email both succeed |
| 12 | Junior / mid | [Pagination](junior-mid/12-pagination/) | Page 5,000 reads 100,000 rows to return 20 |
| 13 | Junior / mid | [Caching with Redis](junior-mid/13-caching-with-redis/) | 20 requests for the same product, 20 calls to the slow source |
| 14 | Junior / mid | [Money as double](junior-mid/14-money-as-double/) | 1,000 payments of 0.10 add up to 100.00 and 99.99 is paid out |
| 15 | Junior / mid | [Authorisation and JWT](junior-mid/15-authorisation-and-jwt/) | Merchant A reads merchant B's invoices by changing the id in the URL |
| 16 | Junior / mid | [equals and hashCode](junior-mid/16-equals-and-hashcode/) | An item goes into a set, its quantity changes, and the set can no longer find it |
| 17 | Junior / mid | [Batch writes](junior-mid/17-batch-writes/) | Importing 10,000 rows takes 10,000 round trips to the database |
| 18 | Junior / mid | [Testing with a real database](junior-mid/18-testing-with-a-real-database/) | Every test is green and 4 of 4 features are broken on Postgres |
| 19 | Junior / mid | [Virtual threads](junior-mid/19-virtual-threads/) | 200 slow requests, at most 20 in flight; the rest wait in a queue |
| 01 | Messaging | [Kafka keys and ordering](messaging/01-kafka-keys-and-ordering/) | After a deploy, about half of 100 orders reach shipping out of order: SHIPPED before PAID |
| 02 | Messaging | [Offsets and delivery guarantees](messaging/02-offsets-and-delivery-guarantees/) | The consumer crashes mid-batch and 70 of 100 payments are never credited, with no lag in sight |
| 03 | Messaging | [Retries and dead-letter topics](messaging/03-retries-and-dead-letter-topics/) | One poison event, and 170 good orders wait behind it while it is retried thousands of times a second |
| 04 | Messaging | [Transactional outbox](messaging/04-transactional-outbox/) | Kafka goes down for five seconds and 20 of 100 orders are saved but never invoiced |
| 05 | Messaging | [SQS visibility timeout](messaging/05-sqs-visibility-timeout/) | 20 jobs sent, 20 messages deleted, 17 e-mails sent: 3 jobs are gone |
| 06 | Messaging | [SQS dead-letter queues and FIFO](messaging/06-sqs-dead-letter-queues-and-fifo/) | One malformed event comes back every second for ever and the dead-letter queue stays empty |
| 01 | Senior | [Zero-downtime migrations](senior/01-zero-downtime-migrations/) | A column is renamed and the still-running old version fails 50 of 50 requests during the deploy |
| 02 | Senior | [Timeouts, retries and circuit breakers](senior/02-timeouts-retries-circuit-breakers/) | The provider stops answering, and so does your service: 10 of 10 threads stuck, health silent |
| 03 | Senior | [Rate limiting](senior/03-rate-limiting/) | One API key sends 500 requests, all are served, and everyone else waits 3 seconds for a 20 ms quote |
| 04 | Senior | [Scheduled jobs on many instances](senior/04-scheduled-jobs-on-many-instances/) | Three instances run the 09:00 job and 50 overdue invoices get 150 reminders |
| 05 | Senior | [Connection pool exhaustion](senior/05-connection-pool-exhaustion/) | 10 checkouts wait on a slow payment provider and the product list fails 20 of 20 |
| 06 | Senior | [Observability and correlation IDs](senior/06-observability-and-correlation-ids/) | 50 orders at once, one fails, and 0 of 448 log lines say which request they belong to |

The numbers are the suggested order within each track. Each project stands on its own, so you can start anywhere.

Three tracks: `junior-mid/` (the everyday Spring and database questions), `messaging/` (Kafka and SQS,
step by step) and `senior/` (running a service in production). More are planned.

## How every project is laid out

```
<project>/
├── README.md             what it teaches, how to run it
├── INTERVIEW_TASKS.md    challenge mode: story, acceptance criteria, hints
├── TASKS_GUIDED.md       the same tasks, step by step, with explanations and expected output
├── start/                the broken project. You work here
└── solution/             the same project, fixed
```

`start/` and `solution/` are each a complete project with their own Maven wrapper and
`compose.yaml`.

## The three commands

Run them from inside `start/` (or `solution/`).

| What | macOS / Linux | Windows |
|---|---|---|
| See the problem, or see it gone | `./demo` | `.\demo` |
| Look inside the database while it runs | `./inspect` | `.\inspect` |
| Check a task's acceptance criteria | `./check 2` | `.\check 2` |

## What you need

- **JDK 25**
- **Docker** (Docker Desktop on macOS and Windows, Docker Engine on Linux), running (not needed for Thread safety)

Nothing else. No local Postgres, no `psql`, no global Maven.

## The rhythm of every project

1. **See it break.** Run the demo and read the evidence. No code yet.
2. **Fix it.** The task's acceptance criteria are tests that ship with the project.
3. **Inspect the fix.** Follow the steps and answer the questions: what does the database do now?
4. Repeat for each alternative fix, then compare them.

## Continuous integration

`.github/workflows/concepts.yml` runs on every change under `java/concepts/`. For each project in
[`ci-projects.json`](ci-projects.json) it proves that `start/` fails with exactly the documented
number of passing checks, and that `solution/` passes all of them. When you add a project, or change
how many checks one has, update that file.
