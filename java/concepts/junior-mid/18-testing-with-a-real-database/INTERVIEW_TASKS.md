# Interview Tasks — Testing With a Real Database

> **In `start/`, `./check` FAILS on purpose: 9 of 24 checks pass.** Tasks 2, 4, 5, 6 and 7 turn the
> other 15 green. Tasks 1 and 3 have checks that pass from the start: they document how H2,
> Postgres and `@DataJpaTest` behave. Task 8 is an inspection task: you run things, look, and answer
> questions.

Do the tasks in order. A green test only tells you something if it can go red. In every task you
first make your tests see the problem, then fix the code, then look at what your tests actually did.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit anything under `check/`. Do not rename `findTopRated`,
`findByShelf`, `subscribe`, `BookRepositoryTest` or `SubscriptionServiceTest`: the checks use those
names. Read "Two kinds of test in this project" in the [README](README.md) first: here the checks
judge your tests, not only your code.

---

## Task 1: See It Break (10 min)

**Story:** *The suite is green, CI is green, the release went out. On day one: the "top rated" page
shows a book with no reviews at number 1, audiobooks cannot be added, nobody can subscribe to the
newsletter, and shelves come back in a strange order. Before you change anything, find out why the
tests did not notice.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many tests pass? How many features work in
   production?
2. Read the database table in the demo output. Which database did each test class use? Which test
   used no database at all?
3. For each broken feature, find the test that is supposed to cover it. What does that test do, and
   why is it green?
4. Open `catalogue/BookRepositoryTest`. Its `@DataJpaTest` turns Flyway off. Why? What builds the
   tables instead?
5. `./check 1`. Each check runs the same SQL on H2 and on Postgres. Write down the three
   differences.

**Acceptance Criteria** (`./check 1`, already passing: these checks document the differences)
- [ ] You can say which database each of your test classes ran on
- [ ] You can name, for each of the four bugs, why the test was green
- [ ] You can explain why "H2 in PostgreSQL mode" is not Postgres

**Hints:**
- Postgres sorts NULL as the largest value
- `SubscriptionServiceTest` never sends any SQL anywhere
- Where does the `CHECK` constraint on `book.format` live? Where does the H2 schema come from?

---

## Task 2: Run the Repository Tests on Postgres (20 min)

**Story:** *Make `BookRepositoryTest` run against the database production uses, with the schema
production uses. Then fix whatever it finds.*

**Acceptance Criteria** (`./check 2`)
- [ ] Production: top rated lists the best rated books first, never an unrated one ahead of them
- [ ] Production: an `AUDIOBOOK` can be added
- [ ] `BookRepositoryTest` runs on PostgreSQL, not H2
- [ ] Its schema comes from the Flyway migrations, not from Hibernate
- [ ] Your suite catches the top rated bug: with the `start/` query put back, a test fails
- [ ] Your suite catches the missing migration: with `AUDIOBOOK` rejected again, a test fails
- [ ] `./demo` shows your tests turn red before your fix and green after it

**Hints:**
- Testcontainers starts a throwaway Postgres in Docker. Boot's `@ServiceConnection` on the container
  field tells Spring where it is: no URL to write
- Remove the properties that turned Flyway off and told Hibernate to create the tables
- Make the tests red first, then fix the code: a query in `BookRepository` and a new migration file.
  Never edit `V1`: it has already run in production

---

## Task 3: Inspect Which Database Your Test Really Used (10 min)

**Story:** *"The test was supposed to use Postgres" is a sentence people say after an incident. Prove
which database each test talks to, and find out what `@DataJpaTest` does on its own.*

**Steps:**
1. `./inspect`. For each test class: which database, which URL, and where did its schema come from?
2. In `start/` as you received it, `BookRepositoryTest` had no URL at all, and
   `application.properties` points at Postgres on port 5456. Yet it ran on H2. Who replaced it?
3. In `BookRepositoryTest`, comment out `@ServiceConnection` (keep the container) and run
   `./inspect`. What happened, and what is the error? Put it back.
4. `./check 3`. Write down the three rules it documents.
5. Contexts: how many Spring contexts did your suite start? Which classes used which?

**Acceptance Criteria** (`./check 3`, already passing: these checks document Spring Boot's behaviour)
- [ ] You can say when `@DataJpaTest` swaps your DataSource for an embedded database, and how to stop it
- [ ] You can explain the difference between `@ServiceConnection` and `@DynamicPropertySource`
- [ ] You can say what a `@DataJpaTest` loads, compared with a `@SpringBootTest`

---

## Task 4: Replace the Fake Where It Hides the SQL (15 min)

**Story:** *`subscribe` is one `INSERT ... ON CONFLICT`. H2 cannot run it, so someone tested the
service with a fake instead. The fake does what we believe the SQL does. Find out what it really
does.*

**Acceptance Criteria** (`./check 4`)
- [ ] Production: `ann@example.com` then `Ann@Example.COM` gives one subscriber and
      `ALREADY_SUBSCRIBED`, with no error
- [ ] Your suite catches the `ON CONFLICT` bug: with the `start/` SQL put back, a test fails
- [ ] `SubscriptionServiceTest` still tests the service's logic with the fake, with no Spring and no
      database (already passing: keep it that way)

**Hints:**
- A new `@DataJpaTest`, `SubscriberRepositoryTest`, on Postgres, calling `subscribe` directly
- Read the unique index in `V1__create_catalogue.sql`. `ON CONFLICT (...)` must name exactly what an
  index is built on
- Which tests in `SubscriptionServiceTest` are about the service, and which pretend to be about SQL?

---

## Task 5: One Container, One Context per Kind of Test (20 min)

**Story:** *The suite now runs on Postgres and takes noticeably longer. Every new test class that
copies the container lines adds another container and another Spring context. Make the whole suite
share one of each kind.*

**Steps before you change anything:**
1. `./inspect`. How many Postgres servers did your suite talk to? How many Spring contexts did it
   start, and how long did each take?
2. `BookRepositoryTest` and `ShelfTest` are both `@DataJpaTest`. Why do they get different contexts?

**Acceptance Criteria** (`./check 5`)
- [ ] Every Spring test runs on PostgreSQL: no H2 left, including `ShelfTest` and `CatalogueApiTest`
- [ ] One Postgres container for the whole run
- [ ] At most 2 Spring contexts: one for the `@DataJpaTest` classes, one for `@SpringBootTest`
- [ ] Inspect again: what changed in the numbers?

**Hints:**
- An abstract base class with the container as a static field, started in a static block
- Spring caches a context by its whole configuration: properties, `@Import`, `@MockitoBean`,
  `@ActiveProfiles`, `@DirtiesContext`, the container fields. Anything different is a new context
- `@DirtiesContext` throws away the context. Does it throw away the rows in the container?
- Expect some tests to go red when they share a database. That is Task 6

---

## Task 6: Tests That Own Their Data (20 min)

**Story:** *Since the suite shares one database, `CatalogueApiTest` and `ShelfTest` fail, depending on
what ran before them. `CatalogueApiTest` is `@Transactional`, "so it rolls back". Find out what it
really rolls back.*

**Acceptance Criteria** (`./check 6`)
- [ ] Every test that passes in the full run also passes on its own
- [ ] Every test gives the same result with classes and methods from Z to A (passes in `start/`,
      where every class had a database of its own; sharing one in Task 5 breaks it)
- [ ] No test depends on the value of a generated id: the suite stays green with every id sequence
      moved on by 1000 before each test
- [ ] `./check` baseline is green again

**Hints:**
- Try the obvious fix first: in `listsTheShelf`, save the books with `BookRepository` instead of
  relying on `addsABook`. Run it. Where did your books go?
- The HTTP request is handled on a server thread, in its own transaction
- Rolled back data is gone. Is a rolled back id given back?
- Clean before each test, not after: then any test can run first

---

## Task 7: Order You Can Rely On (10 min)

**Story:** *A shelf must list its books in the order they were added. `ShelfTest` says it does. It
says so on Postgres too. Make it prove it.*

**Acceptance Criteria** (`./check 7`)
- [ ] Production: a shelf keeps its order after one of its books is rated
- [ ] Your suite catches the missing `ORDER BY`: with the `start/` query put back, a test fails

**Hints:**
- Make the test red first. What does Postgres do to a row on UPDATE?
- `findByShelf` is a derived query. What does it put after `where`?

---

## Task 8: Compare, and the Test Pyramid (10 min)

**Story:** *"How would you test this service?" is the interview question. Collect the evidence, then
answer it.*

**Steps:**
1. `./demo`. Compare with Task 1, line by line.
2. `./inspect`. Compare containers, contexts and start-up times with Task 5 step 1.
3. Which of your tests need Docker? Which do not? How long does each kind take?
4. Look at the rows left behind after the last test. Why are there any?
5. Your CI has no Docker. What are your options?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can say which tests should use a fake, which a real database, and which the whole app
- [ ] You can explain how the suite starts one container and keeps Spring's context cache warm
- [ ] You can say when an in-memory database is acceptable

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- Why not test the repository on H2? (H2 is a different database. Its "PostgreSQL mode" copies some
  syntax, not the behaviour: here it sorts NULLs differently, returns rows in a different order,
  cannot parse the real migration or `ON CONFLICT (...)`, and its schema came from Hibernate instead
  of the migrations. A green test on H2 proves the code works on H2.)
- What is Testcontainers? (A library that starts real services, here Postgres, in throwaway Docker
  containers from a test, and removes them afterwards. The test talks to the same database version
  as production, built by the same migrations.)
- How does Spring Boot find the container? (`@ServiceConnection` on the container field: Boot reads
  the URL, user and password from it. The older way is `@DynamicPropertySource`, a static method
  that registers `spring.datasource.url` and friends from the container.)
- What does `@DataJpaTest` do to your database? (It is a slice: only JPA, repositories, Flyway and a
  DataSource, and every test in a transaction that is rolled back. In Spring Boot 4 it replaces a
  DataSource whose URL comes from ordinary properties with an embedded database if one is on the
  classpath. It keeps a `@ServiceConnection` container or a `@DynamicPropertySource` URL. Use
  `@AutoConfigureTestDatabase(replace = NONE)` to keep any URL.)
- Your suite takes 3 minutes because of containers. What do you do? (One container per JVM: a static
  field started once, shared by every test class, not a JUnit `@Container` per class. Keep the test
  configuration identical across classes so Spring's context cache reuses contexts: no stray
  properties, no `@MockitoBean` in one class only, no `@DirtiesContext`. Locally,
  `testcontainers.reuse.enable=true` can keep a container between runs; never rely on it in CI.)
- Is a mock of the repository enough? (For the service's logic, yes, and a hand-written fake is often
  clearer. For the repository itself, no: a mock or fake does what you believe the SQL does. Queries,
  constraints, migrations and transactions need the real database.)
- Your test is `@Transactional`, so it rolls back. Is the database clean? (Only of what ran in that
  transaction. An HTTP call to the running server, an `@Async` method or a `REQUIRES_NEW` runs in
  another transaction and commits. And the server cannot see what the test wrote in its own
  uncommitted transaction. Sequences are not rolled back either.)
- A test passes alone and fails in the suite, or the other way round. Why? (It shares state with
  another test: rows one left behind, rows one created that the other needs, or an id it assumes.
  Each test should create its own data and start from a known state, for example by truncating the
  tables before it runs.)
- Why not assert `id == 1`? (Ids come from a sequence. Rollbacks do not give them back, other tests
  use them, a reused database continues where it was. Assert on the id the code returned.)
- Why did the order change after an UPDATE? (Without `ORDER BY` the database returns rows in whatever
  order is cheapest. In Postgres an UPDATE writes a new version of the row, usually after the
  others, so a plain scan returns it last. SQL promises no order without `ORDER BY`.)
- When is an in-memory database acceptable? (When the code under test does not depend on the
  database: plain CRUD in a prototype, or a library that must run on several databases and is tested
  on each. Not when production runs on a specific database with its own SQL, types and constraints.)
- What does the test pyramid look like for a Spring service? (Many fast unit tests for logic, with
  fakes. A layer of integration tests on the real database for repositories, queries, migrations and
  transactions. A few end-to-end tests through HTTP. Docker is a requirement for the middle layer, on
  laptops and in CI.)

## Tips for Interviewers

- The most common answer is "I use H2 for tests". Ask what Postgres-specific SQL, types or constraints
  the service uses, and how H2 would know about them.
- Ask the candidate to predict `./demo` in Task 1 before running it. A strong candidate expects the
  NULL ordering problem before seeing it.
- Watch Task 4. A candidate who deletes the fake test has missed the point: the fake is right for the
  logic, wrong for the SQL.
- Task 5 separates levels. A junior adds `@Container` to every class. A mid-level candidate shares one
  container. A strong one explains why two `@DataJpaTest` classes got two contexts, and what
  `@DirtiesContext` does not clean.
- In Task 6, ask why the `@Transactional` HTTP test could not see its own rows. A candidate who
  answers "the server runs in another thread with its own transaction" understands what a test
  transaction is.
- For senior candidates: how do you run this in CI without Docker-in-Docker, and how do you keep a
  suite of 2,000 integration tests under five minutes?
