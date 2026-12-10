# Bookstore API: Worked Solution

Every task from `INTERVIEW_TASKS.md` is done on this branch, the way a strong candidate would do it
in this codebase. Option A was picked for Task 14. The tests are one class per task
(`src/test/java/.../TaskN...Test.java`), 161 in all. Run them with `./mvnw test`.

Most tests make real HTTP calls to the app on a random port (`ApiTestBase`). Before every test the
database is reset to `data.sql` and the caches are cleared, so no test depends on another. There is
no `@Transactional` on the tests on purpose. A rolled-back test transaction never flushes, so in the
skeleton `DELETE /api/authors/1` "passes" with 204 inside such a test. Over real HTTP it fails with
the foreign-key error.

Where a task was ambiguous, the choice and the other options are written down below.

---

## Task 1: `GET /api/books/{id}`

- `BookService.getBookById(Long)` and `BookController.getBookById`, built like the author ones.
- A missing book throws `ResourceNotFoundException`, which means 404. The class has
  `@ResponseStatus(NOT_FOUND)`, so the 404 works even without Task 7's handler. A plain
  `RuntimeException` (as in `AuthorService`) would be a 500.

## Task 2: Validation on `POST /api/books`

- `@NotBlank` on `title` and `isbn`, and `@NotNull @Positive` on `price`, on the `Book` entity.
  `@Valid` goes on the controller parameter.
- `@Positive` alone accepts `null`. A book with no price is not "greater than 0", so `@NotNull`
  is there too.
- **The hint is wrong for this Spring Boot version.** `spring-boot-starter-web` has not included
  validation since Boot 2.3. Without `spring-boot-starter-validation` the annotations do nothing,
  and every book is accepted. The starter is added to `pom.xml`.
- The 400 message lists every bad field, sorted: `isbn must not be blank; price must be greater than 0`.
- The validation stays on the entity, not on a new request DTO. That keeps the request JSON exactly
  as it was (`"author": {"id": 1}`), and Task 14 says v1 keeps entities. A DTO would be the better
  design for a new API. Reviews got one in Task 8.
- The book's `id`, `reviews` and `categories` are read-only in the JSON. Without that, a client could
  POST `{"id": 1, ...}` and overwrite book 1, because `save()` merges an entity that has an id.

## Task 3: Deleting an author who has books

**Interpretation: refuse with 409 Conflict.** `AuthorService.deleteAuthor` counts the books first:
`Cannot delete author 1: they still have 2 book(s). Delete or reassign the books first.`

The other options from the task:

| Option | Why not here |
|---|---|
| Cascade delete | One call silently deletes books, and with them their reviews. Losing data should take a deliberate call. |
| Reassign the books | Reassign to whom? No such "unknown author" exists in this domain. |
| Catch `DataIntegrityViolationException` | Kept only as a safety net in the global handler (a generic 409). On its own it depends on when Hibernate flushes, and the message cannot say what is wrong. |

An author with no books is still deleted (204). A missing author is now a 404, not a 500.

## Task 4: Unit tests for `BookService`

`book/Task4BookServiceTest`: Mockito, `@Mock` the three repositories, `@InjectMocks BookService`.
No Spring context. 11 tests: getAll, getById found and missing, create (saves, ignores a client id,
loads the author, rejects an unknown author), delete (calls `deleteById`, and on a missing id
throws and deletes nothing), and update.

## Task 5: `GET /api/books/search?title=&genre=&authorName=`

- JPA Specifications (`BookSpecifications`), one per filter, combined with `Specification.allOf`
  (AND). With no filters it returns every book.
- **A blank parameter counts as missing.** The task's own URL is `?title=&genre=&authorName=`. A
  naive `genre = ''` would return nothing.
- Title and author name: `lower(x) like %term%`. Genre: exact and case-sensitive ("exact genre").
  Making genre case-insensitive would also be fine; the solution test documents the choice.
- **`%` and `_` in the input are escaped**, so `?title=%` finds no book instead of every book.
- The result is a plain list, not a page (Task 6 only asks for paging on the two list endpoints).
  The author is fetched in the same query with an `@EntityGraph`.

## Task 6: Pagination and sorting

- `GET /api/books` takes `Pageable` with `@PageableDefault(size = 10, sort = "id")` and returns
  `Page<Book>`. `GET /api/reviews/book/{bookId}` does the same, sorted newest first by default.
- **JSON shape:** `spring.data.web.pageable.serialization-mode: via-dto`, so the response is
  `{"content": [...], "page": {"size", "number", "totalElements", "totalPages"}}`. Serializing
  `PageImpl` directly also works, but its JSON is not stable across Spring Data versions, and Spring
  Data logs a warning about it.
- The seed has exactly 10 books, so "default size is 10" is tested with an 11th book.
- An unknown sort property (`?sort=nope`) is a 400, not a 500 (`PropertyReferenceException`).
  A stricter version would only allow certain fields to be sorted on.
- Reviews of a book that does not exist: 404 (before, `[]`). It matches `POST` on the same path.

## Task 7: Global error handling

`exception/GlobalExceptionHandler` (`@RestControllerAdvice`) and the `ErrorResponse` record:
`timestamp`, `status`, `message`, `path`.

| Exception | Status |
|---|---|
| `ResourceNotFoundException` | 404 |
| `ConflictException`, `DataIntegrityViolationException` | 409 |
| `MethodArgumentNotValidException` | 400, every field listed |
| `HttpMessageNotReadableException` (bad JSON) | 400 |
| `MethodArgumentTypeMismatchException` (`/api/books/abc`) | 400 |
| `PropertyReferenceException` (bad sort) | 400 |
| Spring's own web exceptions (unknown URL, wrong method, ...) | their own status (404, 405, ...) |
| anything else | 500, `An unexpected error occurred` |

- "Handle `RuntimeException` (404 cases)" is read as **a dedicated not-found exception**. Mapping
  every `RuntimeException` to 404 would turn real bugs (a `NullPointerException`) into "not found".
  `AuthorService` now throws `ResourceNotFoundException` too.
- A plain `@ExceptionHandler(Exception.class)` also catches Spring's `NoResourceFoundException`
  and `HttpRequestMethodNotSupportedException`, so an unknown URL would become a 500. The fallback
  checks for `org.springframework.web.ErrorResponse` (which those implement) and keeps their status.
  (Our DTO has the same simple name, so the Spring one is fully qualified.)
- A 500 logs the exception and sends a generic message. The exception's own message can hold
  internals (hosts, SQL, sometimes secrets), so it stays out of the response.

## Task 8: Refactor reviews

- `ReviewService`: lists (paged) and creates reviews, and checks the book exists.
- `ReviewRequest` record: `@NotBlank reviewerName`, `@NotNull @Min(1) @Max(5) rating`, optional
  `content`. **`rating` is required**: `@Min/@Max` alone accept `null`, and a review without a rating
  breaks the averages in Task 12.
- `ReviewResponse` record: `id, bookId, bookTitle, reviewerName, content, rating, createdAt`.
  No entity, so no `book -> reviews -> book` loop.
- `ReviewController` only has the service. The request has no `id`, so `POST {"id": 1, ...}` cannot
  overwrite review 1 any more. With the entity as the request body, it could.

## Task 9: Integration tests for `BookController`

`Task9BookControllerIntegrationTest`: `@SpringBootTest` + `@AutoConfigureMockMvc` (Boot 4 needs
`spring-boot-starter-webmvc-test` for it), the real context, and `jsonPath` on the response.

Two behaviour changes came out of writing these tests:

- **Deleting a book that has reviews was a 500** (foreign key from `reviews`). Reviews have no
  meaning without their book, so `Book.reviews` now has `cascade = REMOVE`. The book's category
  links go too (Book owns the join table). The categories themselves stay.
- **Deleting a book that does not exist is a 404** (before: 204, because `deleteById` ignores a
  missing id since Spring Data 3). This matches `DELETE /api/authors/{id}`. Some teams prefer 204,
  because DELETE is idempotent. Either is defensible; pick one and use it everywhere.

## Task 10: The N+1 problem

**What and why.** `findAll()` runs 1 query for the books. Then:

- `Book.author` is `@ManyToOne`, which is EAGER by default. Hibernate loads each distinct author
  with its own query: +5.
- `Book.reviews` is lazy, but Jackson serializes it for every book while the session is still open
  (open-in-view): +10.

Measured with Hibernate statistics: **16 statements for 10 books, 26 for 20 books, 31 with 10
authors.** The loop in the old `getAllBooks()` that "touches" each author changes nothing; the
author is already loaded.

**Fix.**

- `@EntityGraph(attributePaths = "author")` on `findAll(Pageable)`, `findAll(Specification, Sort)`
  and `findById`: the author comes in the same SELECT (a LEFT JOIN).
- The collections are *not* fetch-joined. Joining `reviews` multiplies the rows. Combined with
  pagination, Hibernate then pages in memory (warning HHH90003004), and two bag joins fail outright.
  Instead `@BatchSize(size = 100)` on `reviews` and `categories` loads the collection for the whole
  page in one `IN (...)` query.

**After: 3 statements, for 10 books or 20** (books+authors, reviews, categories). Plus one `count`
when the page is full. "1-2 queries" is right for `author` alone. Every collection in the response
costs one more batch query, unless the response stops including it (v2's DTO only has counts).

**Eager vs lazy.** EAGER on a `@ManyToOne` looks harmless and is the default, but it fires on every
query that touches a book, needed or not, and it cannot be switched off per query. The better
default is `LAZY` everywhere, with an entity graph or a join fetch per use case. It stays EAGER here
because the entity is serialized directly: a lazy proxy would need `jackson-datatype-hibernate`, or
DTOs. Turning `spring.jpa.open-in-view` off (Spring logs a warning about it at startup) would make
every lazy load outside the service fail loudly instead of quietly adding queries. It is left on
because `GET /api/authors` still serializes `Author.books` lazily: the same N+1, outside the
task's scope.

## Task 11: Caching

- `config/CacheConfig`: `@EnableCaching`, Spring's `ConcurrentMapCacheManager` (the default with
  `spring-boot-starter-cache` and no provider).
- `book` cache: `getBookById`, key = id. `books` cache: `getAllBooks(Pageable)`, key = the
  `Pageable`. So **each page, size and sort is its own entry**: "what happens with pagination +
  caching?"
- **Evictions.** A cached book embeds its author, reviews and categories, so more than book writes
  must evict:

| Write | Evicts |
|---|---|
| create book | all `books` |
| update book (`PUT /api/books/{id}`, added for this task) | `book[id]`, all `books` |
| delete book | `book[id]`, all `books` |
| new review | `book[bookId]`, all `books` |
| rename author, rename or delete category | everything in both |
| assign/remove a category | `book[bookId]`, all `books` |

  The list cache is cleared whole on any write. Working out which pages a new book lands on is not
  worth it.
- **Cached entities must be fully loaded.** A cached `Book` outlives its session. If its `reviews`
  were still a lazy proxy, serializing it from the cache would throw `LazyInitializationException`.
  The service initializes the collections before returning. A test caches a book from outside any
  request to prove it. Caching DTOs instead of entities avoids the problem completely, and is what
  I would do in a real service.
- `search` and `stats` are not cached. The search keys are unbounded, and stats change with every
  review (see Task 12).

**Redis vs in-memory.** In-memory is fastest and needs nothing to run, but every instance has its
own copy. With two instances, a write on one evicts only that one, and the other serves stale data
until restart. It also dies with the process, and it is limited by the heap. Use Redis (or another
shared cache) as soon as there is more than one instance, or the data is expensive to rebuild, or
you need TTLs and memory limits managed outside the JVM. The cost: a network hop, serialization
(entities do not serialize well, another reason for DTOs) and one more system to run.

**Invalidation challenges.**

- **Hidden dependencies**: the author-name and review rows above. Miss one and the cache serves
  stale data with no error.
- **Ordering with transactions**: `@CacheEvict` runs when the method returns. If that is before
  the commit, a reader can re-cache the old row in between. `TransactionAwareCacheManagerProxy`
  delays the evict until after commit.
- **Many instances**: each in-memory copy must be told. Use a shared cache, or pub/sub
  invalidation.
- **Writes that bypass the service** (SQL scripts, another app) are never seen. A TTL bounds how
  long data stays stale.

**Cache-aside vs write-through.** `@Cacheable`/`@CacheEvict` is cache-aside: the application reads
the cache, falls back to the DB and fills the cache, and a write evicts. Write-through (`@CachePut`
on update) writes the new value into the cache at once. That saves the next miss, but it is only
correct if the method returns exactly what a read would return. Eviction is simpler and harder to
get wrong, so it is used everywhere here.

## Task 12: `GET /api/books/stats`

```json
{
  "topRated":     [{"bookId": 5, "title": "To Kill a Mockingbird", "averageRating": 5.0, "reviewCount": 2}, ...],
  "mostReviewed": [{"bookId": 5, "title": "...", "averageRating": 5.0, "reviewCount": 2}, ...],
  "averageRatingByGenre": [{"genre": "Dystopian", "averageRating": 4.5, "reviewCount": 2}, ...]
}
```

- `StatsRepository`: three JPQL `GROUP BY` queries with constructor expressions and `Limit.of(5)`.
  The database does the aggregation; nothing loads every review into memory.
- **Ties** (the seed has many: four books at 4.5) are broken on purpose so the answer is stable.
  Top rated: average, then review count (more evidence first), then title, then id. Most reviewed:
  count, then average, then title.
- **Genre average is over reviews, not over books.** Fantasy is 13/3 = 4.33, not the mean of the
  book averages, 4.25. Both are defensible; review-weighted is what `AVG(r.rating) GROUP BY genre`
  gives, and one book with one review does not count as much as a book with fifty.
- Books and genres without reviews have no average, so they are left out (no fake 0.0).
- Averages are rounded to 2 decimals for display.
- **Cache it?** Not now. It is three indexed aggregate queries over a tiny table. On a large table
  I would cache it with a short TTL (a minute of staleness is fine for "top rated"), or keep running
  totals per book, rather than evicting on every review.
- A ranking that is fairer to books with few reviews is a Bayesian average:
  `(C*m + sum) / (C + n)`. One 5-star review would then not beat fifty 4.9s.

## Task 13: Categories (many-to-many)

- `Category` (`id`, unique `name`, `description`), with table `categories` and join table
  `book_categories`. 5 seeded categories, linked to several books in `data.sql`.
- **Book owns the relationship** (`@JoinTable` on `Book.categories`). Assigning is done from the
  book: `PUT /api/books/{bookId}/categories/{categoryId}` adds the link and `DELETE` on the same
  path removes it. Both are idempotent and return the book.
- CRUD: `GET/POST /api/categories`, `GET/PUT/DELETE /api/categories/{id}`. The request is a
  `CategoryRequest` record (`@NotBlank name`). A duplicate name, ignoring case, is a 409.
- **JSON loops:** `Category.books` is `@JsonIgnore`, so a book shows its categories but a category
  never lists its books.
- **Deleting a category removes it from its books first.** The books stay. Since Book is the owner,
  the service removes the category from each `book.getCategories()`, and Hibernate deletes the join
  rows. Refusing with 409 while books use the category is the other defensible answer. Categories
  are labels, so removing one should not need a clean-up on every book first.
- `Set` with `@OrderBy("name")`: no duplicate links, a stable order, and `@BatchSize` like reviews.

## Task 14: API versioning (option A)

- `BookController` answers on `/api/books` (existing clients) **and** `/api/v1/books`, and still
  returns the entity.
- `book/v2/BookV2Controller` on `/api/v2/books` (list and by id) returns `BookResponse`:
  `{id, title, isbn, genre, price, publishedDate, author: {id, name}, categories: [names],
  reviewCount, averageRating}`. It reads through the same service and cache and maps at the edge.
  Writes stay on v1 until v2 needs a different request shape.

**URL vs header vs content type.**

| | URL (`/api/v2/books`) | Header (`X-API-Version: 2`) | Media type (`Accept: application/vnd.bookstore.v2+json`) |
|---|---|---|---|
| Visible, easy to test with curl and a browser | yes | no | no |
| Caches and CDNs work without config | yes | need `Vary` | need `Vary` |
| "One resource, one URI" (REST purists) | no | yes | yes |
| Routing in gateways and docs | trivial | harder | harder |

URL versioning is the pragmatic default for a public API. Media-type versioning fits APIs that
version single representations. Spring Framework 7 (Boot 4) has built-in versioning
(`@GetMapping(version = "2")` with `spring.mvc.apiversion.*`), which can resolve the version from a
path segment, a header, a query parameter or the media type. In a new codebase I would use that
rather than hand-written controllers.

Whatever the mechanism: version only on breaking changes (adding a field is not one), announce the
end of the old version (`Deprecation`/`Sunset` headers), and measure who still calls v1 before
removing it.

**Option B (not built): rate limiting, discussed.** Use a servlet filter keyed by API key (or user
id; IP only as a last resort, because of NAT and proxies), with a token bucket per key, e.g.
Bucket4j. Over the limit: 429 with `Retry-After` and `X-RateLimit-Remaining`. In memory it only
works on one instance: with N instances behind a round-robin balancer, a client gets about N times
the limit. Distributed options: keep the buckets in Redis (Bucket4j has a Redis backend; or a Lua
script that refills and takes a token atomically), or enforce the limit at the gateway (Nginx,
Envoy, Spring Cloud Gateway, an API gateway). Decide what happens when Redis is down: fail open
(serve without limits) or closed (reject everything). A limit also needs to be configurable per
client tier. And if it is built into this app, tests must be able to switch it off.

---

## Found along the way

1. **Jackson 3 cannot read a book after it has read an author (skeleton bug).** With Lombok's
   `@AllArgsConstructor` on `Author`, and `-parameters` (on by default with Spring Boot's parent),
   Jackson 3 sees a second creator. Once it has deserialized an `Author` on its own (`POST` or `PUT
   /api/authors`), every later `POST /api/books` with `"author": {"id": 1}` fails with 400 `Cannot
   construct instance of Author`, until the app restarts. The README's own sample requests (create
   an author, then a book) hit it. Fix: no `@AllArgsConstructor` on the entities (nothing used it).
   Test: `EntityJsonTest`.
2. **`spring-boot-starter-web` has no validation** (see Task 2). The starter is added.
3. **`POST` with an `id` overwrote existing rows** for books, authors and reviews. Fixed:
   read-only `id`, `setId(null)` on create, and the review DTO.
4. **Deleting a book with reviews was a 500** (see Task 9).
5. **`GET /api/authors` has the same N+1** (`Author.books`, lazy, serialized). Not in a task. The fix
   is the same, or a DTO without the books.
