# Interview Practice Repository

A collection of hands-on coding interview projects organized by language. Each project is a self-contained codebase with intentional issues, gaps, and areas for improvement — giving interviewers realistic scenarios to test candidates.

## How It Works

1. **Interviewer** picks a project and 1-2 tasks from its `INTERVIEW_TASKS.md`
2. **Candidate** clones the repo, explores the codebase (~10 min)
3. **Live coding** — candidate works through the assigned tasks while explaining their thought process

## Projects

| Language | Project | Stack | Status |
|----------|---------|-------|--------|
| Java | [Bookstore API](java/bookstore-api/) | Spring Boot 4, Java 25, H2, JPA | Done |
| Java | [Todo API](java/todo-api/) | Spring Boot 4, Java 25, H2, JPA | Done |
| Java | [Delivery Food System](java/delivery-food-system/) | Spring Boot 3.4, Java 21, MongoDB, Kafka | Done |
| Java | [Flight Feasibility API](java/flight-feasibility/) | Spring Boot 4, Java 25, Maven | Done |
| Java | [Ledger](java/ledger/) | Plain Java 21, JUnit 5, Mockito, no Spring | Done |
| Java | [Load Balancer](java/load-balancer/) | Plain Java 21, JUnit 5 | Done |
| Java | [URL Shortener](java/url-shortener/) | Plain Java 21, JUnit 5 | Done |
| Java | [Rate Limiter](java/rate-limiter/) | Plain Java 21, JUnit 5 | Done |
| Java | [SQL Transfer](java/sql-transfer/) | Plain Java 21, JDBC, H2 in-memory | Done |
| Java | [Ledger over HTTP](java/ledger-http/) | Plain Java 21, Javalin, Mockito | Done |
| Java | [String Drills](java/string-drills/) | Plain Java 21, JUnit 5 | Done |
| Java | [Array Drills](java/array-drills/) | Plain Java 21, JUnit 5 | Done |
| Java | [Data Structure Drills](java/data-structure-drills/) | Plain Java 21, JUnit 5 | Done |
| Java | [Order Tracking](java/order-tracking/) | Plain Java 21, JUnit 5 | Done |
| Java | [Order API](java/order-api/) | Spring Boot 4, Java 25 | Done |
| Java | [Rider Dispatch](java/rider-dispatch/) | Plain Java 21, JUnit 5 | Done |
| Java | [Event Registration](java/event-registration/) | Plain Java 21, JUnit 5 | Done |
| Java | [Fix the Service](java/fix-the-service/) | Plain Java 21, JUnit 5 | Done |
| Java | [Karat Drills](java/karat-drills/) | Plain Java 21, JUnit 5 | Done |
| Java | [Secret Storage](java/secret-storage/) | Spring Boot 4, Java 25, Docker | Done |
| Java | [Payment Transaction Review](java/payment-transaction-review/) | Spring Boot 3.5, Java 25, Gradle, JPA, Flyway, Kafka, JWT | Done |
| Java | [Protection Platform](java/protection-platform/) | Spring Boot 3.5, Java 21, Gradle (two modules), RestClient | Done |
| Java | [Tenancy Application](java/tenancy-application/) | Plain Java 21, JUnit 5, AssertJ | Done |

> **Note on formats:** most projects hand the candidate a working codebase with intentional issues to
> find and fix. **Flight Feasibility** is different — it is *build from scratch* against a real,
> deliberately ambiguous assessment brief, with only the HTTP contract provided.
>
> **Ledger, Load Balancer, URL Shortener, Rate Limiter, SQL Transfer and Ledger over HTTP** are a
> third format: timed live-coding exercises in the style of fintech backend interviews (own IDE, no
> Spring, no AI, user stories revealed one at a time, then concurrency and database questions). Each
> is a standalone plain-Java project with a compiling skeleton on `main` and a complete, tested
> solution on `solutions/<project>`, for example `solutions/ledger`.

> **Secret Storage** is a take-home security case followed by a 15-minute presentation and Q&A. The
> code change is small; the assessment is the reasoning about local development, CI/CD and
> production. A reference fix and write-up are on `solutions/secret-storage`.
>
> **Delivery Hero prep:** String Drills, Array Drills, Data Structure Drills, Order Tracking, Order API,
> Rider Dispatch and Fix the Service practise the questions reported in Delivery Hero's technical round (and
> at its brands Glovo, talabat and foodpanda). They use the same live-coding format, with solutions on
> `solutions/<project>`. **Fix the Service** starts with 4 failing tests on purpose. See
> [java/DELIVERY_HERO.md](java/DELIVERY_HERO.md) for every question mapped to its exercise.

> **Payment Transaction Review** is a live code review in the style of payments companies' senior
> backend rounds: a runnable transaction API with 36 planted defects (security, money, concurrency,
> transactions, Kafka) to review out loud as a colleague's pull request, then one fix and one
> extension. The run sheet, ranked answer key and scorecard are in its `INTERVIEW_TASKS.md`.

> **Protection Platform** is a 75-minute live round in the style of UnderwriteMe's junior software
> engineer interview: clone a two-service Gradle repo, leave the Underwriting Rules Engine alone, and
> add features and tests to the quote service while two interviewers watch. Four stories revealed one
> at a time (a date bug, a quote comparison with a mid-task change, an insurer outage, save and
> continue), each with milestones, plus the interviewers' run sheet and scorecard. Graded on domain
> vs technical separation, small incremental steps and purposeful tests. Solution on
> `solutions/protection-platform`.

> **Tenancy Application** is a four-part domain exercise (take-home or 90-minute live round) on a UK
> lettings workflow: fix 4 failing validation tests (date and email boundaries), fix a workflow bug
> that has no tests (referencing runs before every tenant has submitted), pick one of four extensions
> (idempotency, locking, a guarantor rule, a tenant dropping out), then add per-tenant notification
> channels without a `switch`. Solution, with all four extensions, on `solutions/tenancy-application`.

> **Karat prep:** **Karat Drills** rebuilds 19 real Karat coding questions (Java + React skillset, 2026
> question bank) as one package each: a small back-office system with one failing test to fix, then two
> functions to add against a spec with the tests provided, like the real screen. Solutions on
> `solutions/karat-drills`. The theory half of the screen, every question answered, is in
> [java/KARAT.md](java/KARAT.md).

> **Backend concepts:** [java/concepts/](java/concepts/) is a different kind of project: not a timed
> round, but one concept taught step by step. Each is broken first (you run it and watch the problem
> happen), has challenge tasks and a guided version, tests as acceptance criteria, and `start/` and
> `solution/` folders side by side. Three tracks: junior/mid (19 projects, from `01-transactional` to
> `19-virtual-threads`), messaging (Kafka and SQS, 6 projects) and senior (6 projects): see the
> [list](java/concepts/README.md).

## Structure

```
interview-prep/
├── java/
│   ├── bookstore-api/
│   ├── todo-api/
│   ├── delivery-food-system/
│   ├── flight-feasibility/
│   ├── ledger/
│   ├── load-balancer/
│   ├── url-shortener/
│   ├── rate-limiter/
│   ├── sql-transfer/
│   ├── ledger-http/
│   ├── string-drills/
│   ├── array-drills/
│   ├── data-structure-drills/
│   ├── order-tracking/
│   ├── order-api/
│   ├── rider-dispatch/
│   ├── event-registration/
│   ├── fix-the-service/
│   ├── karat-drills/
│   ├── secret-storage/
│   ├── payment-transaction-review/
│   ├── protection-platform/
│   ├── tenancy-application/
│   ├── concepts/
│   │   ├── junior-mid/          (01-transactional ... 19-virtual-threads)
│   │   ├── messaging/           (01-kafka-keys-and-ordering ... 06-sqs-dead-letter-queues-and-fifo)
│   │   └── senior/              (01-zero-downtime-migrations ... 06-observability-and-correlation-ids)
│   ├── DELIVERY_HERO.md
│   └── KARAT.md
├── python/
└── typescript/
```

## Each Project Contains

- **README.md** — setup instructions, endpoints, architecture overview
- **INTERVIEW_TASKS.md** — tasks organized by level (Junior / Mid / Senior) with descriptions, acceptance criteria, hints, and time estimates
- **Working codebase** — with intentional issues baked in for candidates to find and fix

## Running a Project

Each project is self-contained. Navigate to its directory and follow the README:

```bash
cd java/bookstore-api
./mvnw spring-boot:run
```

## Tips for Interviewers

- Let candidates **explore the codebase for 10 minutes** before assigning tasks
- Pick **1-2 tasks** matching the candidate's level
- Encourage candidates to **talk through their approach** before coding
- For senior candidates, focus on **trade-off discussions** as much as implementation
- Each project has a reference implementation candidates can learn from
