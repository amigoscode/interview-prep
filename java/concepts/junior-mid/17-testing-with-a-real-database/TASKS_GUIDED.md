# Guided Tasks — Testing With a Real Database

The same eight tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Ports, ids, server ids and timings will differ on your machine. The test names, the counts and the
`RESULT` line should match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See It Break

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

### What you should see

```
1. YOUR TEST SUITE (src/test/java, everything outside check/)

  [GREEN] BookRepositoryTest.savesAnAudiobook
  [GREEN] BookRepositoryTest.topRatedComesBestFirstAndUnratedBooksLast
  [GREEN] CatalogueApiTest.addsABook
  [GREEN] CatalogueApiTest.listsTheShelf
  [GREEN] ShelfTest.shelfListsBooksInTheOrderTheyWereAdded
  [GREEN] SubscriptionServiceTest.aNewAddressIsSubscribed
  [GREEN] SubscriptionServiceTest.rejectsSomethingThatIsNotAnEmailAddress
  [GREEN] SubscriptionServiceTest.theSameAddressInAnyCapitalisationIsSubscribedOnlyOnce

  8 tests: 8 green, 0 red, in 6776 ms. The database each test class used:

  test class               database    url
  -----------------------  ----------  ------------------------------------------------
  BookRepositoryTest       H2 2.4.240  jdbc:h2:mem:f6088562-538e-4f63-a024-e4aec2f7e023
  CatalogueApiTest         H2 2.4.240  jdbc:h2:mem:catalogue
  ShelfTest                H2 2.4.240  jdbc:h2:mem:6646fafe-5a6a-417e-a24d-9d8d119cae5a
  SubscriptionServiceTest  none        no Spring context: a plain unit test

2. PRODUCTION: the same features, the code in src/main, on PostgreSQL 17.12
   (compose.yaml, jdbc:postgresql://localhost:5456/shop), schema from Flyway: V1 create catalogue

  [BROKEN] Top rated
           added:  Dune 4.8, Emma 3.9, No Reviews Yet (no rating), Hamlet 4.2
           top 3:  No Reviews Yet (no rating), Dune 4.8, Hamlet 4.2
           A book nobody has reviewed is ahead of the best rated ones.
  [BROKEN] Add an audiobook
           ERROR: new row for relation "book" violates check constraint "book_format_check"
  [BROKEN] Subscribe ann@example.com, then Ann@Example.COM
           ERROR: there is no unique or exclusion constraint matching the ON CONFLICT specification
  [BROKEN] Shelf "classics" after a review of Beloved
           added:  Beloved, Middlemarch, Rebecca. Then Beloved got a rating.
           listed: Middlemarch, Rebecca, Beloved
           Not the order they were added in.

RESULT: YOUR TESTS SAY GREEN, PRODUCTION SAYS BROKEN. 8 of 8 tests pass, and 4 of 4 features are broken on Postgres.
```

Every test is green. Every feature is broken.

### Why each test stayed green

Look at the database column first: three test classes ran on H2, one on no database at all.

| Feature | The test | Why it is green |
|---|---|---|
| Top rated | `BookRepositoryTest.topRated...` | Same query, same data. H2 sorts the NULL rating **last** in `desc` order, Postgres sorts it **first** |
| Audiobook | `BookRepositoryTest.savesAnAudiobook` | `spring.flyway.enabled=false`: Hibernate built the H2 tables from the entities, and the entity knows `AUDIOBOOK`. The real schema is `V1__create_catalogue.sql`, whose `CHECK` constraint does not |
| Subscribe | `SubscriptionServiceTest` | A fake repository. The SQL never runs anywhere |
| Shelf order | `ShelfTest` | It never updates a row. And on H2 rows come back in primary key order anyway |

`CatalogueApiTest` uses "H2 in PostgreSQL mode" (`MODE=PostgreSQL` in its URL). That mode copies
some Postgres syntax. It is still H2: same sort order, same storage, same parser.

### The differences, in plain SQL

```bash
./check 1
```

```
Task 1: See it break: H2 and Postgres disagree
  [PASS] H2 vs Postgres: without ORDER BY, H2 returns rows by primary key, Postgres returns the row you just updated last
  [PASS] H2 vs Postgres: ORDER BY rating DESC puts the NULL rating last on H2 (PostgreSQL mode), first on Postgres
  [PASS] H2 vs Postgres: H2 cannot parse the real schema's index on lower(email) or ON CONFLICT (email); Postgres can, and rejects ON CONFLICT (email) because no index matches it
  3 of 3 pass
```

These pass on purpose. Each one runs the same statements on H2 and on a real Postgres and pins down
what each database answered (see `check/H2VersusPostgresIT.java`).

> H2's own documentation suggests adding `DEFAULT_NULL_ORDERING=HIGH` to the URL for PostgreSQL
> mode. That would fix one of the four. To configure a difference away, you first have to know about
> it, and that is exactly what you do not know before production tells you.

---

## Task 2: Run the Repository Tests on Postgres

**The idea:** test the repository against the database production uses, built by the migrations
production uses. Testcontainers starts a throwaway Postgres in Docker for the test run.

### Step 1: give BookRepositoryTest a real Postgres

In `catalogue/BookRepositoryTest`, delete the class comment (it is no longer true) and replace:

```java
@DataJpaTest(properties = {
        "spring.flyway.enabled=false",
        "spring.jpa.hibernate.ddl-auto=create-drop"})
class BookRepositoryTest {
```

with:

```java
@DataJpaTest
class BookRepositoryTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }
```

Imports: `org.springframework.boot.testcontainers.service.connection.ServiceConnection` and
`org.testcontainers.postgresql.PostgreSQLContainer`. The dependencies are already in `pom.xml`.

Three things happened:

- **The container.** A static field, started once in a static block, before Spring starts. Same
  image as `compose.yaml`.
- **`@ServiceConnection`.** Spring Boot reads the JDBC URL, user and password from the container. You
  write no URL. (The older way, still fine, is a `@DynamicPropertySource` method that registers
  `spring.datasource.url`, `username` and `password` from `POSTGRES::getJdbcUrl` and friends. The
  checks' own base class `check/support/ProductionTest.java` does it that way.)
- **No more properties.** Flyway is back on, so the schema comes from `db/migration`, and Hibernate
  no longer invents one.

### Step 2: watch it go red

Do not fix anything yet. A test you have never seen fail proves nothing.

```bash
./demo
```

```
  [RED]   BookRepositoryTest.savesAnAudiobook
         ERROR: new row for relation "book" violates check constraint "book_format_check" Detail: Failing row contains (1, Dune, AUDIOBOOK, null, fiction, 2026...
  [RED]   BookRepositoryTest.topRatedComesBestFirstAndUnratedBooksLast
         Expecting actual: ["No Reviews Yet", "Dune", "Hamlet"] to contain exactly (and in same order):
  ...
  BookRepositoryTest       PostgreSQL 17.12  jdbc:postgresql://localhost:54728/test?loggerLevel=OFF
  ...
RESULT: BROKEN, AND YOUR TESTS SEE IT. 2 of 8 tests fail, and 4 of 4 features are broken on Postgres.
```

The same two tests, unchanged, now fail with the same errors as production. That is the whole point:
your test now runs where your bug lives.

### Step 3: fix the code

In `BookRepository`, put the unrated books last, and add a tie-breaker so equal ratings always come
back in the same order:

```java
@Query("select b from Book b order by b.rating desc nulls last, b.id")
List<Book> findTopRated(Limit limit);
```

(`where b.rating is not null` would also be correct: an unrated book is not "top rated". Either
passes the checks.)

Then add the migration the enum change needed. Create
`src/main/resources/db/migration/V2__allow_audiobooks.sql`:

```sql
alter table book drop constraint book_format_check;
alter table book add constraint book_format_check
    check (format in ('PAPERBACK', 'HARDCOVER', 'EBOOK', 'AUDIOBOOK'));
```

Never edit `V1`: it has already run in production, and Flyway would refuse to start because its
checksum changed. Schema changes are new migrations.

### After

```bash
./check 2
```

```
Task 2: Run the repository tests on Postgres, fix what they find
  [PASS] Production: an AUDIOBOOK can be added (on Postgres, with the Flyway migrations)
  [PASS] Production: top rated lists the best rated books first, and never an unrated book ahead of a rated one (on Postgres)
  [PASS] Your suite: BookRepositoryTest runs on PostgreSQL, not H2
  [PASS] Your suite: BookRepositoryTest's schema comes from the Flyway migrations, not from Hibernate
  [PASS] Your suite: catches the missing migration (a test fails when the database rejects AUDIOBOOK)
  [PASS] Your suite: catches the top rated bug (a test fails when findTopRated has no NULLS LAST)
  6 of 6 pass
```

The last two are the interesting ones. The check put the `start/` query back (and, separately,
made the database reject `AUDIOBOOK` again) and ran your suite: a test turned red each time. In
`start/` the same checks failed, because the H2 tests stayed green with the bugs in.

`./demo` now says `[OK]` for "Top rated" and "Add an audiobook", and
`RESULT: YOUR TESTS SAY GREEN, PRODUCTION SAYS BROKEN. 8 of 8 tests pass, and 2 of 4 features are broken on Postgres.`
Two to go.

---

## Task 3: Inspect Which Database Your Test Really Used

### Step 1: what ran where

```bash
./inspect
```

```
DATABASE EACH TEST CLASS USED
  test class               database          url
  -----------------------  ----------------  ------------------------------------------------------
  BookRepositoryTest       PostgreSQL 17.12  jdbc:postgresql://localhost:55721/test?loggerLevel=OFF
  CatalogueApiTest         H2 2.4.240        jdbc:h2:mem:catalogue
  ShelfTest                H2 2.4.240        jdbc:h2:mem:bc0099e2-2a6e-46c8-97c3-07ab8d6f12ef
  SubscriptionServiceTest  none              no Spring context: a plain unit test

WHERE EACH SCHEMA CAME FROM
  context 1: Flyway migrations V1 create catalogue, V2 allow audiobooks
  context 2: unknown: the context was closed (@DirtiesContext), its database with it
  context 3: made up by Hibernate from the entities (no flyway_schema_history table)
```

`BookRepositoryTest` now has the real schema, both migrations. `ShelfTest` still runs on a schema
Hibernate made up.

### Step 2: who chose H2?

`ShelfTest`'s URL is `jdbc:h2:mem:<random id>`. Nobody wrote that. `application.properties` says
`jdbc:postgresql://localhost:5456/shop`. **`@DataJpaTest` replaced it.**

`@DataJpaTest` includes `@AutoConfigureTestDatabase`. In Spring Boot 4 its default is
`replace = NON_TEST`: if an embedded database (H2, HSQLDB, Derby) is on the test classpath, it swaps
your DataSource for a fresh in-memory one, **unless** the DataSource is clearly a test database:

```bash
./check 3
```

```
Task 3: Inspect what @DataJpaTest does with your database
  [PASS] @DataJpaTest: a datasource URL from application.properties is swapped for an embedded H2
  [PASS] @DataJpaTest: a @ServiceConnection container is kept, with no extra annotation: the test runs on Postgres
  [PASS] @DataJpaTest: with @AutoConfigureTestDatabase(replace = NONE) the same URL is kept: the test runs on Postgres
  3 of 3 pass
```

| The URL comes from | `@DataJpaTest` does |
|---|---|
| `application.properties`, or `@DataJpaTest(properties = ...)` | Replaces it with an embedded H2 |
| A `@ServiceConnection` container | Keeps it |
| A `@DynamicPropertySource` method | Keeps it |
| Anything, with `@AutoConfigureTestDatabase(replace = NONE)` (or `spring.test.database.replace=none`) | Keeps it |

Spring Boot 3.3 and older replaced it whatever its source, which is why most Testcontainers
examples online carry `@AutoConfigureTestDatabase(replace = NONE)`.

### Step 3: break it on purpose

In `BookRepositoryTest`, comment out `@ServiceConnection` (keep the container and the static block)
and run `./inspect`:

```
  [FAIL] BookRepositoryTest.savesAnAudiobook
         Unknown data type: "TIMESTAMPTZ"; SQL statement: create table book ( id       bigint generated by default as identity primary key,
  ...
  BookRepositoryTest       none        its Spring context did not start (see the failure above)
```

The container started, but Spring no longer knew about it. The URL came from
`application.properties`, so `@DataJpaTest` swapped in an embedded H2, and Flyway ran the real
migration on it. H2 does not even know Postgres's `timestamptz` type. **Put `@ServiceConnection`
back.**

### Step 4: what a slice loads

| | `@DataJpaTest` | `@SpringBootTest` |
|---|---|---|
| Loads | JPA, repositories, the DataSource, Flyway | The whole application |
| Web layer | No | Yes, a real server with `RANDOM_PORT` |
| Transactions | Every test in one, rolled back at the end | Only what your code opens |
| Use it for | Queries, mappings, constraints, migrations | A request through every layer |

### What to take away

- Always check which database a test really used. `./inspect` here; in a real project, log or assert
  `connection.getMetaData().getURL()` once.
- `@DataJpaTest` replaces a DataSource it does not recognise as a test database. A
  `@ServiceConnection` container is recognised.

---

## Task 4: Replace the Fake Where It Hides the SQL

### Step 1: test the SQL itself

Create `src/test/java/com/amigoscode/realdb/subscription/SubscriberRepositoryTest.java`:

```java
package com.amigoscode.realdb.subscription;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

@DataJpaTest
class SubscriberRepositoryTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    SubscriberRepository subscribers;

    @Test
    void subscribesANewAddress() {
        assertThat(subscribers.subscribe("ann@example.com")).isEqualTo(1);
        assertThat(subscribers.count()).isEqualTo(1);
    }

    @Test
    void theSameAddressInAnyCapitalisationIsSubscribedOnlyOnce() {
        assertThat(subscribers.subscribe("ann@example.com")).isEqualTo(1);
        assertThat(subscribers.subscribe("Ann@Example.COM")).isEqualTo(0);

        assertThat(subscribers.count()).isEqualTo(1);
    }
}
```

The container lines are copied from `BookRepositoryTest`. Leave them for now: Task 5 deals with that.

```bash
./demo
```

```
  [RED]   SubscriberRepositoryTest.subscribesANewAddress
         ERROR: there is no unique or exclusion constraint matching the ON CONFLICT specification
  [RED]   SubscriberRepositoryTest.theSameAddressInAnyCapitalisationIsSubscribedOnlyOnce
         ERROR: there is no unique or exclusion constraint matching the ON CONFLICT specification
  [GREEN] SubscriptionServiceTest.aNewAddressIsSubscribed
  [GREEN] SubscriptionServiceTest.rejectsSomethingThatIsNotAnEmailAddress
  [GREEN] SubscriptionServiceTest.theSameAddressInAnyCapitalisationIsSubscribedOnlyOnce
```

Even the very first subscribe fails. The fake test right below says the same feature works.

### Why

`V1__create_catalogue.sql` makes addresses unique ignoring case:

```sql
create unique index subscriber_email_key on subscriber (lower(email));
```

`ON CONFLICT (email)` asks Postgres for a unique index on the column `email`. There is none: the
index is on the expression `lower(email)`. Postgres checks this before it inserts anything, so the
statement fails every time. The fake lower-cases the address in Java and never runs SQL, so it
"works". H2 cannot parse the statement at all, which is why the fake was written in the first place.

### Step 2: fix the SQL

In `SubscriberRepository.subscribe`, name the expression the index is built on:

```java
@Query(value = """
        insert into subscriber (email) values (:email)
        on conflict (lower(email)) do nothing
        """, nativeQuery = true)
int subscribe(@Param("email") String email);
```

### Step 3: keep the fake, for what it is good at

The fake is not wrong. It is the right tool for the service's own logic: the email check, and "0
rows means ALREADY_SUBSCRIBED". Those tests run in milliseconds without Spring or Docker. Rename the
one that pretends to be about SQL, so it says what it really tests: in `SubscriptionServiceTest`,
rename `theSameAddressInAnyCapitalisationIsSubscribedOnlyOnce` to
`whenTheRepositoryAddsNothingTheAddressWasAlreadySubscribed`.

| Fake or mock is fine | Needs the real database |
|---|---|
| Decisions in the service: validation, mapping, what a result means | Every query you wrote, native or JPQL |
| Calls to other services | Constraints, indexes, `ON CONFLICT`, migrations |
| Error handling paths | Transactions, locks, isolation |

### After

```bash
./check 4
```

```
Task 4: Replace the fake where it hides the SQL
  [PASS] Production: subscribing ann@example.com, then Ann@Example.COM, keeps one subscriber and answers ALREADY_SUBSCRIBED (on Postgres)
  [PASS] Your suite: SubscriptionServiceTest still tests the service's logic with the fake, with no Spring and no database
  [PASS] Your suite: catches the ON CONFLICT bug (a test fails when subscribe uses ON CONFLICT (email))
  3 of 3 pass
```

---

## Task 5: One Container, One Context per Kind of Test

### Step 1: count

```bash
./inspect
```

```
POSTGRES SERVERS (one per container): 2
  server id            started at    used by contexts
  -------------------  ------------  ----------------
  7714810932418117666  20:46:35.912  1
  7714810951974785058  20:46:40.440  4

SPRING CONTEXTS STARTED: 4
  #  kind             start-up  used by
  -  ---------------  --------  ------------------------
  1  @DataJpaTest     2,109 ms  BookRepositoryTest
  2  @SpringBootTest  745 ms    CatalogueApiTest
  3  @DataJpaTest     115 ms    ShelfTest
  4  @DataJpaTest     252 ms    SubscriberRepositoryTest
```

Two containers, because two classes each declare their own. Four contexts for two kinds of test.

**Spring's test context cache.** Spring keeps every context it starts in a cache, keyed by the test
class's whole configuration: the slice, `properties`, `@Import`, `@ActiveProfiles`,
`@MockitoBean`/`@MockitoSpyBean` fields, `@DynamicPropertySource` methods, `@ServiceConnection`
fields. Two classes with exactly the same configuration share one context. Here every class is
different:

- `BookRepositoryTest` and `SubscriberRepositoryTest` each declare **their own** container field.
- `ShelfTest` has `properties = {... "spring.jpa.properties.hibernate.format_sql=true"}`, left over
  from debugging. One harmless property, one more context.
- `CatalogueApiTest` has `@DirtiesContext`, which closes its context after the class. The next class
  that needs one starts it again. It does nothing to the rows in a database container.

With 4 test classes the cost is seconds. With 200 test classes it is the difference between 1 and
15 minutes.

### Step 2: one base class

Create `src/test/java/com/amigoscode/realdb/support/PostgresTest.java`:

```java
package com.amigoscode.realdb.support;

import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** One Postgres for the whole test run. Every test class that needs a database extends this class. */
public abstract class PostgresTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }
}
```

A static field is created once per JVM, however many classes extend it. It is not stopped after
each class: Testcontainers removes it when the JVM ends.

> **Why not `@Testcontainers` and `@Container`?** That JUnit extension starts the container before
> each test class and stops it after. With Spring's context cache it is worse than slow: the next run
> of the same configuration gets a cached context that still points at the stopped container's old
> port, and usually fails with `Connection refused` (the checks run your suite several times in one
> JVM). Use `@Container` only for a container that belongs to one class and has no cached context.

### Step 3: every database test extends it

- `BookRepositoryTest` and `SubscriberRepositoryTest`: delete the container field, the static block
  and their two imports; add `extends PostgresTest` and import
  `com.amigoscode.realdb.support.PostgresTest`.
- `ShelfTest`: replace its whole `@DataJpaTest(properties = {...})` with `@DataJpaTest`, and
  `extends PostgresTest`.
- `CatalogueApiTest`: replace the `@SpringBootTest(...)` with
  `@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)`, delete
  `@DirtiesContext` and its import, and `extends PostgresTest`. Leave `@Transactional` and the
  `@Order`s for Task 6.

### Step 4: count again

```bash
./inspect
```

```
  [FAIL] CatalogueApiTest.addsABook
         expected: 1L but was: 6L
  [PASS] CatalogueApiTest.listsTheShelf
  [FAIL] ShelfTest.shelfListsBooksInTheOrderTheyWereAdded
         Expecting actual: ["Beloved", "Beloved", "Middlemarch", "Rebecca"] to contain exactly (and in same order): ["Beloved", "Middlemarch", "Rebecca"]
...
POSTGRES SERVERS (one per container): 1
  server id            started at    used by contexts
  -------------------  ------------  ----------------
  7714812563007639585  20:52:58.139  1, 2

SPRING CONTEXTS STARTED: 2
  #  kind             start-up  used by
  -  ---------------  --------  -------------------------------------------------------
  1  @DataJpaTest     5,441 ms  BookRepositoryTest, ShelfTest, SubscriberRepositoryTest
  2  @SpringBootTest  1,947 ms  CatalogueApiTest
```

One server, two contexts: one per kind of test. That is the floor: a `@DataJpaTest` and a
`@SpringBootTest` are different configurations and can never share. (Your start-up times will
differ; that is why the checks count contexts and never measure time.)

```bash
./check 5
```

```
Task 5: One container, one context per kind of test
  [PASS] Your suite: at most 2 Spring contexts, one per kind of test (@DataJpaTest, @SpringBootTest)
  [PASS] Your suite: every Spring test runs on PostgreSQL (no H2 left)
  [PASS] Your suite: one Postgres container for the whole run, shared by every test class
  3 of 3 pass
```

Two tests went red. On H2, every class had a database of its own, so tests could not see each
other. Now they share one, and they do. That is Task 6.

> **Testcontainers reuse.** With `.withReuse(true)` on the container and
> `testcontainers.reuse.enable=true` in `~/.testcontainers.properties`, Testcontainers leaves the
> container running after the JVM ends and the next run attaches to it: no start-up at all. It is a
> local convenience. The data survives between runs too, nothing removes the container for you, and
> CI should always start fresh.

---

## Task 6: Tests That Own Their Data

### Step 1: what failed, and why

```bash
./check 6
```

```
Task 6: Tests that own their data
  [FAIL] Your suite: every test gives the same result with classes and methods run from Z to A
           The order changes the result. Some test leaves data behind that another one trips over:
           CatalogueApiTest.listsTheShelf passes A to Z, fails Z to A: Expecting actual: ["Beloved", "Beloved"] to contain exactly (and in same order): ["Beloved"]
  [FAIL] Your suite: every test that passes in the full run also passes when it runs on its own
  ...
  0 of 3 pass
```

Three problems, all from sharing a database:

- **`addsABook` expects id 1 and gets 6.** `BookRepositoryTest` ran first. Its inserts were rolled
  back, but **sequences are never rolled back**: ids 1 to 5 are used up for good.
- **`listsTheShelf` needs `addsABook`** to have run first (`@Order(2)`) and left "Beloved" behind.
- **`ShelfTest` finds two "Beloved"s.** `@DataJpaTest` rolls back *its own* test. It cannot remove
  the row `CatalogueApiTest` committed before it.

### Step 2: the obvious fix, and the trap

Make `listsTheShelf` create its own books. The class is `@Transactional`, so they will be rolled
back. In `CatalogueApiTest`:

```java
@Autowired
BookRepository books;

@Test
@Order(2)
void listsTheShelf() {
    books.save(new Book("Beloved", Format.PAPERBACK, "fiction"));
    books.save(new Book("Middlemarch", Format.HARDCOVER, "fiction"));

    List<BookView> shelf = http.get().uri("/api/shelves/fiction").retrieve()
            .body(new ParameterizedTypeReference<>() { });

    assertThat(shelf).extracting(BookView::title).containsExactly("Beloved", "Middlemarch");
}
```

```bash
./demo
```

```
  [RED]   CatalogueApiTest.listsTheShelf
         Expecting actual: ["Beloved"] to contain exactly (and in same order): ["Beloved", "Middlemarch"]
```

The server returned **one** book: the "Beloved" that `addsABook` committed. The two books this test
saved are invisible.

`@Transactional` on a test opens a transaction **on the test's thread**. `books.save` ran inside it,
uncommitted. The HTTP request is handled by the server on **another thread**, in **its own**
transaction, which cannot see uncommitted rows. And the other way round: everything the server
writes, it commits, and the test's rollback does not touch it.

The same is true for anything that leaves the test's thread or transaction: an `@Async` method, a
`@Transactional(propagation = REQUIRES_NEW)` method, a message listener. A rolled back test only
cleans up what ran in its own transaction.

### Step 3: the fix

Every test starts from empty tables, whatever ran before it. In `PostgresTest`:

```java
@Autowired
private DataSource dataSource;

/** Every test starts from empty tables, whatever ran before it. */
@BeforeEach
void startFromEmptyTables() {
    new JdbcTemplate(dataSource).execute("truncate table book, subscriber");
}
```

Imports: `javax.sql.DataSource`, `org.junit.jupiter.api.BeforeEach`,
`org.springframework.beans.factory.annotation.Autowired`, `org.springframework.jdbc.core.JdbcTemplate`.

Clean **before** each test, not after: then no test depends on the previous one having tidied up, and
after a failure the rows are still there to look at. In a `@DataJpaTest` the truncate runs inside the
test's transaction, so it is rolled back with the rest, which is fine: that test only needs empty
tables while it runs. No `restart identity`: ids keep counting up, so no test can rely on them.

Then replace the body of `CatalogueApiTest` from the annotations to the end of `listsTheShelf`: no
`@Transactional`, no order, every test adds its own books over HTTP, and the id comes from the
response:

```java
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CatalogueApiTest extends PostgresTest {

    @LocalServerPort
    int port;

    RestClient http;

    @BeforeEach
    void client() {
        http = RestClient.create("http://localhost:" + port);
    }

    @Test
    void addsABook() {
        ResponseEntity<BookView> response = add("Beloved", "fiction");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        long id = response.getBody().id();
        assertThat(response.getHeaders().getLocation()).hasToString("/api/books/" + id);
    }

    @Test
    void listsTheShelf() {
        add("Beloved", "fiction");
        add("Middlemarch", "fiction");
        add("Ariel", "poetry");

        List<BookView> shelf = http.get().uri("/api/shelves/fiction").retrieve()
                .body(new ParameterizedTypeReference<>() { });

        assertThat(shelf).extracting(BookView::title).containsExactly("Beloved", "Middlemarch");
    }
```

Keep the `add` helper. Remove the imports that are no longer used (`MethodOrderer`, `Order`,
`TestMethodOrder`, `Transactional`, `Autowired`).

### After

```bash
./check 6
```

```
Task 6: Tests that own their data
  [PASS] Your suite: every test gives the same result with classes and methods run from Z to A
  [PASS] Your suite: every test that passes in the full run also passes when it runs on its own
  [PASS] Your suite: no test depends on the value of a generated id (every sequence moved on by 1000 before each test)
  3 of 3 pass
```

The last check moved every id sequence on by 1000 just before each test body. In `start/` it failed
on `addsABook` with `expected: 1L but was: 1005000L`. On H2 the test only passed because
`@DirtiesContext` gave it a brand new database every time.

---

## Task 7: Order You Can Rely On

### Step 1: make the test able to fail

`ShelfTest` passes on Postgres. Run `./check 7`:

```
  [FAIL] Your suite: catches the missing ORDER BY (a test fails when findByShelf has no ORDER BY)
           Your suite ran with the start/ version of findByShelf put back, and no test that passes now failed.
           So it would not catch this bug. On Postgres, update one of the books (rate it) before you read the shelf, and assert on the order.
```

It passes by luck. Freshly inserted rows usually come back in insertion order, with or without
`ORDER BY`. Production rates books. In `ShelfTest`, keep the first book in a variable and rate it
before reading the shelf:

```java
Book beloved = books.save(new Book("Beloved", Format.PAPERBACK, "fiction"));
books.save(new Book("Middlemarch", Format.HARDCOVER, "fiction"));
books.save(new Book("Rebecca", Format.EBOOK, "fiction"));
books.save(new Book("Ariel", Format.PAPERBACK, "poetry"));

beloved.rate(new BigDecimal("4.5"));
```

(Import `java.math.BigDecimal`.) `./demo`:

```
  [RED]   ShelfTest.shelfListsBooksInTheOrderTheyWereAdded
         Expecting actual: ["Middlemarch", "Rebecca", "Beloved"] to contain exactly (and in same order): ["Beloved", "Middlemarch", "Rebecca"]
```

### Why

Postgres never changes a row in place. An UPDATE writes a **new version** of the row in free space,
usually after the existing rows, and marks the old one dead. A query without `ORDER BY` reads the
table front to back, so the book you just rated comes back last. H2 keeps rows in primary key order,
so on H2 the same test cannot fail. SQL makes no promise about order without `ORDER BY`. Neither
database is wrong; the query is.

### Step 2: fix the query

In `BookRepository`:

```java
/** The books on one shelf, in the order they were added. */
@Query("select b from Book b where b.shelf = :shelf order by b.addedAt, b.id")
List<Book> findByShelf(@Param("shelf") String shelf);
```

Import `org.springframework.data.repository.query.Param`. `b.id` breaks ties when two books share a
timestamp. (A derived name like `findByShelfOrderByAddedAtAscIdAsc` would also work, but the checks
call `findByShelf`, so keep the name.)

### After

```bash
./check 7
./check
```

```
Task 7: Order you can rely on
  [PASS] Production: a shelf lists its books in the order they were added, also after one of them is updated (on Postgres)
  [PASS] Your suite: catches the missing ORDER BY (a test fails when findByShelf has no ORDER BY)
  2 of 2 pass
```

`./check` should now print 24 passes and no failures.

Two rules about tests and order:

- If the order is part of the contract, the query has an `ORDER BY`, and the test does something
  (an update, a delete) that would break the order without it.
- If the order is not part of the contract, the test says so: `containsExactlyInAnyOrder`, not
  `containsExactly`. Asserting an order nobody promised is a test that fails one day for no reason.

---

## Task 8: Compare, and the Test Pyramid

### Step 1: the same demo, again

```bash
./demo
```

```
  BookRepositoryTest        PostgreSQL 17.12  jdbc:postgresql://localhost:64204/test?loggerLevel=OFF
  CatalogueApiTest          PostgreSQL 17.12  jdbc:postgresql://localhost:64204/test?loggerLevel=OFF
  ...
  SubscriptionServiceTest   none              no Spring context: a plain unit test
  ...
RESULT: OK. All 10 tests pass, and all 4 features work on Postgres.
```

One URL for every database test: one container. The fake test still needs nothing. Compare with
Task 1: the same features, the same kind of tests, and now they would have told you.

### Step 2: what is left behind

```bash
./inspect
```

```
SPRING CONTEXTS STARTED: 2
  #  kind             start-up  used by
  -  ---------------  --------  -------------------------------------------------------
  1  @DataJpaTest     2,362 ms  BookRepositoryTest, ShelfTest, SubscriberRepositoryTest
  2  @SpringBootTest  854 ms    CatalogueApiTest

ROWS LEFT BEHIND AFTER THE LAST TEST
  context  database          book  subscriber
  -------  ----------------  ----  ----------
  1        PostgreSQL 17.12  3     0
  2        PostgreSQL 17.12  3     0
```

Both contexts point at the same database. The 3 books are `CatalogueApiTest.listsTheShelf`'s: it
committed them over HTTP. The `@DataJpaTest` classes that ran after it truncated the tables inside
their own transactions, and those were rolled back. Leftovers are fine, because every test cleans
**before** it starts.

### Step 3: the test pyramid for a Spring service

| Layer | What | How many | Tools here | Needs |
|---|---|---|---|---|
| Unit | Logic in services, mappers, validators | Most | JUnit, a fake (`SubscriptionServiceTest`) | Nothing. Milliseconds |
| Data access | Queries, mappings, constraints, migrations, transactions | One per query and rule | `@DataJpaTest` + Testcontainers | Docker. Seconds to start, then fast |
| End to end | A request through every layer | A few | `@SpringBootTest(RANDOM_PORT)` + Testcontainers | Docker |

**Docker in CI.** GitHub Actions Linux runners, GitLab with a Docker service and most CI systems
have it. If yours does not, look for a remote Docker host or Testcontainers Cloud before you give up
on real databases; do not quietly switch to H2 in CI.

**When an in-memory database is acceptable:** when the code does not depend on the database. A
prototype with plain CRUD, or a library that must run on several databases and is tested on each.
Not when production runs on Postgres and the code uses its SQL, types or constraints.

### How to say it in an interview

> "I test logic with plain unit tests, with a hand-written fake where the service needs a repository.
> Everything that talks to the database I test against the same database as production, with
> Testcontainers and the real Flyway migrations, because H2 behaves differently: it sorts NULLs
> differently, returns rows in a different order, and cannot run our migrations or our ON CONFLICT
> queries. A fake or a mock of the repository proves nothing about the SQL. To keep it fast I start
> one container per test run, a static field in a base class with @ServiceConnection, and keep the
> test configuration identical so Spring's context cache reuses contexts: no @DirtiesContext, no
> one-off properties or @MockitoBeans. Every test owns its data: it truncates the tables before it
> starts, never assumes an id, and I don't put @Transactional on tests that go through HTTP, because
> the server commits in its own transaction."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down -v
```
