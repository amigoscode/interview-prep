# Testing With a Real Database — Testcontainers Instead of H2 and Mocks

> **In `start/`, `./check` FAILS on purpose: 9 of 24 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5, 6 and 7 turn the other 15 green.

A bookshop's test suite is green. Every test passes, in a few seconds, with no Docker. Then the code
goes to production on Postgres and four things break on the first day: the "top rated" page shows a
book nobody has reviewed at number 1, adding an audiobook fails, subscribing to the newsletter
fails for everyone, and a shelf lists its books in a different order after somebody rates one.

The tests ran on H2, a database that pretends to be Postgres, and on a hand-written fake. This
project lets you watch your own tests say GREEN while production says BROKEN, then move the tests
onto a real Postgres with Testcontainers, keep them fast, and keep them from tripping over each
other.

It answers the interview questions students most often get wrong:

- "How do you test your repository layer? Why not H2?"
- "What is Testcontainers? How do you stop it from making the test suite slow?"
- "`@DataJpaTest` or `@SpringBootTest`? What does `@DataJpaTest` do with your database?"
- "Is a mock of the repository enough? When is a fake fine?"
- "Your test is `@Transactional`, so it rolls back. Is the database clean after it?"
- "A test passes on its own and fails in the full suite. Why?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring Data JPA (**Hibernate 7**), Flyway
- **PostgreSQL 17** in Docker
- JUnit 6 (Jupiter), AssertJ, **Testcontainers 2**, H2 (in `start/`, as the tests use it; in both folders,
  for the checks that compare it with Postgres)

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # the "production" Postgres, on port 5456
./demo                    # your tests say GREEN, production says BROKEN
./check                   # 9 of 24 pass: that is your starting point
```

The first run downloads Maven, the dependencies and the Postgres image, so it takes a few minutes.

When you are finished: `docker compose down -v`.

## The three tools

### `./demo` — your tests next to production

Runs your test suite, one line per test, and shows which database each test class used. Then it
starts the real application on the Postgres from `compose.yaml` (emptied first, then built by the
Flyway migrations, as in production) and tries the same four features. The last line is the
verdict:

```
RESULT: YOUR TESTS SAY GREEN, PRODUCTION SAYS BROKEN. 8 of 8 tests pass, and 4 of 4 features are broken on Postgres.
```

### `./inspect` — what your tests really did

Runs your test suite once with a recorder attached and prints what happened underneath: the
database each test class talked to (H2 or Postgres, and its URL), where each schema came from
(Flyway or Hibernate), how many Postgres containers and Spring contexts were started and how long
each context took to start, and the rows left in the tables after the last test.

### `./check` — are the acceptance criteria met?

`./check 2` runs the checks for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same checks the usual Maven way.

**Never edit, delete or disable anything under `check/`.**

## Two kinds of test in this project

This project is about **your tests**, so it has two layers. Keep them apart:

| | Your test suite | The acceptance checks |
|---|---|---|
| Where | `src/test/java/com/amigoscode/realdb/` (everything except `check/`) | `src/test/java/com/amigoscode/realdb/check/` |
| Who writes it | You. In `start/` it runs on H2 and a fake, and it is green | Given. You never change it |
| Run by | `./mvnw test`, `./demo`, `./inspect` | `./check`, `./mvnw verify` |

The checks ask two kinds of question.

**"Production: ..."** checks run the code in `src/main` with its Flyway migrations against the
checks' own Postgres container. They do not look at your tests. They tell you the code works.

**"Your suite: ..."** checks run your test classes through the JUnit launcher, the same way an IDE
does, and judge the suite itself:

- **Which database did it use?** A Spring test listener, registered in
  `src/test/resources/META-INF/spring.factories`, notes for every test class the Spring context it
  got, the database behind it (product, URL, Postgres's server id), and whether its schema has a
  `flyway_schema_history` table. Counting distinct server ids counts containers; counting distinct
  contexts counts context starts. Nothing is timed.
- **Would it catch the bug?** The check puts one bug from `start/` back into the fixed code and runs
  your suite again. Three bugs are repository queries: the checks wrap `BookRepository` and
  `SubscriberRepository` in your test contexts, and while a bug is switched on, `findTopRated`,
  `findByShelf` or `subscribe` runs the `start/` SQL. The fourth adds a constraint that rejects
  `AUDIOBOOK` to any database your tests built with Flyway, as if V2 had never run. Your suite
  "catches" the bug if a test that is green without it turns red with it. A test only counts if it
  is also green when the suite runs a second time without the bug, so a test that breaks for some
  other reason cannot catch anything by accident. This is called mutation testing.
- **Is every test independent?** Your suite runs A to Z, then Z to A, then every test on its own,
  then with every id sequence moved on by 1000 just before each test. A test may not change its
  result between these runs.

The wrappers do nothing during `./mvnw test`: only a check switches a bug on. They are the same for
every test class, so they never stop two of your classes from sharing a Spring context. Because the
checks call them by name, **do not rename `findTopRated`, `findByShelf` or `subscribe`**, and keep
the test class names `BookRepositoryTest` and `SubscriptionServiceTest`.

## The code

```
start/src/main/java/com/amigoscode/realdb/
├── catalogue/
│   ├── Book.java                   the entity: title, format, rating (null = no reviews), shelf
│   ├── Format.java                 PAPERBACK, HARDCOVER, EBOOK, AUDIOBOOK (new)
│   ├── BookRepository.java         findTopRated, findByShelf. TWO BUGS ARE HERE
│   ├── CatalogueService.java       add, rate, top rated, shelf
│   └── CatalogueController.java    /api/books, /api/shelves/{shelf}
└── subscription/
    ├── SubscriberRepository.java   subscribe: one INSERT ... ON CONFLICT. A BUG IS HERE
    └── SubscriptionService.java    checks the address, then subscribes
start/src/main/resources/db/migration/
└── V1__create_catalogue.sql        the real schema. A MIGRATION IS MISSING

start/src/test/java/com/amigoscode/realdb/     YOUR TEST SUITE
├── catalogue/
│   ├── BookRepositoryTest.java     @DataJpaTest on H2
│   ├── ShelfTest.java              @DataJpaTest on H2, with one extra property
│   └── CatalogueApiTest.java       @SpringBootTest over HTTP, H2 in PostgreSQL mode, @Transactional
├── subscription/
│   ├── SubscriptionServiceTest.java  unit tests with...
│   └── FakeSubscriberRepository.java ...an in-memory fake
└── check/                          the acceptance checks and ./demo, ./inspect. Never edit
```

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same eight tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: green on H2, broken on Postgres | `./check 1` (passes: it documents the differences) |
| 2 | Run the repository tests on Postgres, fix what they find | `./check 2` |
| 3 | Inspect: which database did your test really use? | `./check 3` (passes: it documents what `@DataJpaTest` does) |
| 4 | Replace the fake where it hides the SQL | `./check 4` |
| 5 | One container, one context per kind of test | `./check 5` |
| 6 | Tests that own their data: the `@Transactional` trap | `./check 6` |
| 7 | Order you can rely on | `./check 7` |
| 8 | Compare, and the test pyramid | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 24 of 24.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**Four bugs that H2 and the fake hide.** Each one was confirmed on H2 2.4 and Postgres 17.

| Bug | On H2 / the fake | On Postgres | Fix |
|---|---|---|---|
| `order by rating desc` | NULLs sort last: unrated books at the bottom | NULLs sort first in DESC: an unrated book is number 1 | `order by b.rating desc nulls last, b.id` |
| `AUDIOBOOK` added to the enum, not to the schema | Hibernate builds the H2 schema from the enum, so it accepts it | V1's check constraint rejects it | `V2__allow_audiobooks.sql` |
| `on conflict (email) do nothing` | H2 cannot even parse it, so the service was tested with a fake that "worked" | No unique index matches `(email)`: the index is on `lower(email)`. Every subscribe fails | `on conflict (lower(email)) do nothing` |
| `findByShelf` with no `ORDER BY` | Rows come back in primary key order | An UPDATE writes the row's new version after the others: the updated book comes back last | `order by b.addedAt, b.id` |

**The tests.**

- One Postgres container for the whole run: a static field in an abstract `PostgresTest` that every
  database test extends, started once, with `@ServiceConnection`. The schema comes from the Flyway
  migrations.
- `@DataJpaTest` keeps a `@ServiceConnection` container. A URL from `application.properties` it
  replaces with an embedded H2 unless you add `@AutoConfigureTestDatabase(replace = NONE)`.
- Same container, same configuration in every class: 2 Spring contexts (one `@DataJpaTest`, one
  `@SpringBootTest`) instead of one per class.
- The fake stays for the service's own logic; the SQL gets a `@DataJpaTest` on Postgres.
- No `@Transactional` on the HTTP test: the server commits on its own thread. Every test starts by
  truncating the tables, and asserts on ids it got back, never on `1`.
- An order you rely on is an `ORDER BY` you wrote, and a test that updates a row before reading.

</details>
