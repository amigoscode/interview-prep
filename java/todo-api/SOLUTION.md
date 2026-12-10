# Todo API: Worked Solution

Every coded task is solved on this branch, with tests named after the task
(`Task01GetTodoByIdTest` ... `Task14DueDatesTest`, plus `todo/TodoServiceTest` for Task 6 and
`todo/TodoControllerIntegrationTest` for Task 12). `./mvnw test` runs all of them.

This file covers what the code can't say: the choices made where a task leaves room, and the
discussion parts.

## What changed, per task

| Task | Change |
|---|---|
| 1 Get by id | `TodoService.getTodoById` throws `ResourceNotFoundException`; `GET /api/todos/{id}`. |
| 2 Update | `TodoService.updateTodo` copies only `title`, `description`, `priority`, `dueDate`. `id`, `completed`, `createdAt`, `user` and comments in the body are ignored. `PUT` is validated like `POST`. |
| 3 Validation | `@NotBlank title`, `@NotNull priority` on `Todo`, `@Valid` on `POST` and `PUT`, `spring-boot-starter-validation`. |
| 4 Delete user | `cascade = REMOVE` on `User.todos` and on `Todo.comments`. |
| 5 Complete | `PATCH /api/todos/{id}/complete` sets `completed = true`. Calling it twice is fine. |
| 6 Unit tests | `TodoServiceTest`: Mockito, no Spring, a fixed `Clock`. |
| 7 Filters | `?completed`, `?priority`, `?userId`, `?search` (title contains, case-insensitive), ANDed, built with `JpaSpecificationExecutor`. |
| 8 Pagination | `?page`, `?size`, `?sort`; the response is always a page (see below). |
| 9 Errors | `GlobalExceptionHandler` + `ErrorResponse {status, message, timestamp, errors}`. |
| 10 Comments | `CommentService`; `CommentController` depends on it only. |
| 11 Priority | `enum Priority {LOW, MEDIUM, HIGH}`, `@Enumerated(EnumType.STRING)`. |
| 12 Integration tests | `TodoControllerIntegrationTest`: `@SpringBootTest` + `@AutoConfigureMockMvc`. |
| 13 N+1 | `@EntityGraph(attributePaths = "user")` on the repository queries, `@BatchSize` on `Todo.comments`. |
| 14 Due dates | `GET /api/todos/overdue`, `GET /api/todos/upcoming?days=3`. |

Spring Boot 4 note: `@AutoConfigureMockMvc` is no longer in `spring-boot-starter-test`. It moved to
`spring-boot-starter-webmvc-test` (package `org.springframework.boot.webmvc.test.autoconfigure`),
so the pom adds it.

## Interpretations

The tasks leave these open. Each choice is tested; the alternatives are fine answers too.

**Task 1, 2, 5: "an appropriate error".** 404 with the Task 9 body. Before Task 9 exists, following
`UserService` gives a 500, which is what the task hints point at; Task 9 then turns it into a 404.

**Task 2: is `PUT` validated?** Yes, with the same rules as `POST`: a `PUT` replaces the editable
fields, so a blank title is as wrong there as on create. Alternative: partial update semantics,
where a missing field means "keep it". That's `PATCH`, not `PUT`.

**Task 4: delete or reassign the todos?** Delete. A todo has no meaning without its owner, and there
is no "unassigned" concept in the API. Comments go with their todo, so `Todo.comments` cascades too.
Without that, deleting user 1 still fails, one level down (comment 1 points at todo 1), and so does
`DELETE /api/todos/1`.
Alternatives:
- Reassign to a placeholder user, or set `user_id` to null: keeps the history, needs a rule for who
  sees orphaned todos.
- Soft delete (`deleted_at`): keeps everything, every query must then filter it out.
- `ON DELETE CASCADE` in the schema (`@OnDelete(action = CASCADE)`): one statement instead of
  Hibernate loading and deleting each todo and comment, but the persistence context doesn't know
  the rows are gone.
For a todo app the JPA cascade is the simplest right answer; at scale, the database cascade.

**Task 8: what does "default behaviour still works" mean?** No parameters still returns every todo:
page 0, size 20, sorted by id, and 12 todos fit. The response is always a page, never a bare list
sometimes and a page other times: one endpoint, one shape. The shape is Spring Data's `PagedModel`,
which is stable, unlike serialising `PageImpl` directly (Spring Data warns against that):

```json
{ "content": [ ... ], "page": { "size": 5, "number": 0, "totalElements": 12, "totalPages": 3 } }
```

`size` is capped at 100 (`spring.data.web.pageable.max-page-size`), so `?size=100000` can't load the
table. Alternatives: return `Page<Todo>` directly (works, but the JSON is Spring's internal
structure), or a custom DTO with `items`/`total`. The cost of this choice is that `GET /api/todos`
changed shape: a client that read a bare array must now read `content`.

**Task 7: search.** Title only, not description. `%` and `_` in the search are matched literally,
not as SQL wildcards. Blank `search` means no filter. `?priority=BANANA` is a 400.

**Task 9: which shape?** The example from the task, plus a field map on validation errors:

```json
{ "status": 400, "message": "Validation failed", "timestamp": "2026-12-10T22:00:00Z",
  "errors": { "title": "title is required", "priority": "priority is required" } }
```

Not found is 404, malformed JSON and wrong types are 400, and every exception Spring MVC already
knows the status of (405, 415, unknown path 404) keeps it. Anything else is logged and answered with
a 500 and a generic message, never the exception text. A common mistake is
`@ExceptionHandler(RuntimeException.class) -> 500`: that turns a malformed body
(`HttpMessageNotReadableException` is a `RuntimeException`) into a server error.
Alternative: RFC 9457 `ProblemDetail` (`spring.mvc.problemdetails.enabled=true` or extending
`ResponseEntityExceptionHandler`). It's a standard, so prefer it in a real API; the task's example
asks for `status/message/timestamp`, so this solution uses that.

**Task 10: behaviour "exactly as before".** `GET /api/comments/todo/999` still returns `200 []`, not
a 404. `POST` to an unknown todo was a 500, and is now a 404 because of Task 9.

**Task 13: how many queries?** The task says at most 2, "one for todos, one for users". The comments
are lazy-loaded too while the JSON is written (open-in-view is on), one query per todo, so the real
starting point is 1 + 4 + 12. This solution:
- fetches the user in the same SELECT (`@EntityGraph(attributePaths = "user")`): 1 query;
- loads the comments of all the todos on the page in one `IN (...)` query (`@BatchSize`): 1 query.
Total 2. A page that is not the last one also needs Spring Data's `count(*)`: 3.
Why not fetch the comments in the entity graph too? Fetching a collection with a page makes
Hibernate load every row and paginate in memory (HHH90003004), and the join multiplies rows.
`hibernate.default_batch_fetch_size` in `application.yml` does the same as `@BatchSize`, globally.

**Task 14: where are the boundaries?**
- Overdue: incomplete and `dueDate < today`. Due today is not overdue yet.
- Upcoming: incomplete and `today <= dueDate <= today + days`. Today counts, and so does the last
  day: "within the next 3 days" includes the third day. `days=0` means due today.
- Todos without a due date are in neither.
- `days` must be 0 or more (400 otherwise). Default 3.
- Sorted soonest first.
- "Today" comes from a `Clock` bean, so it can be fixed in tests; the server's zone decides when a
  day starts.
Alternative readings: upcoming excludes today (`today < dueDate`), or excludes the last day. Both are
defensible; say which one you picked.

## Task 14 discussion: from a query to notifications

1. **Start simple**: a `@Scheduled(cron = "0 0 8 * * *")` job that runs the overdue/upcoming queries
   and sends one digest per user. Store `reminded_at` on the todo (or a `reminders` table) so a
   rerun doesn't send twice.
2. **More than one instance**: every instance runs the job. Use ShedLock (a lock row in the
   database), or a single scheduler instance.
3. **Time zones**: "today" is per user. Store the user's zone and run the job hourly for the users
   whose 8 a.m. it is.
4. **Decouple sending**: the job publishes a `TodoDueSoon` event (an outbox table written in the
   same transaction, then a relay to Kafka/RabbitMQ/SQS). Email, push and Slack consumers subscribe.
   Sending is slow and fails; retries and a dead-letter queue live there, not in the job.
5. **Event-driven instead of polling**: when a todo is created or its due date changes, schedule
   the reminder (delayed message, or a `reminders` row with `fire_at` and an index on it). Cancel it
   when the todo is completed or deleted.
Trade-off: polling is simple and self-healing; scheduled events scale better but need cancellation.

## Task 6 and 12: how the tests are built

- Service tests mock both repositories and pass a fixed `Clock`, so `createdAt` and "today" are
  exact.
- API tests restore the seed data from `data.sql` before every test instead of rolling back a test
  transaction. With `@Transactional` on a MockMvc test, the request shares the test's transaction
  and nothing is flushed before the rollback: the foreign-key failure of Task 4 would never show.
- Due-date tests move due dates relative to today with SQL, so they don't age (the seed dates are
  all in 2024).
- The N+1 test counts statements with Hibernate's `Statistics` (enabled for the test only).

## Other problems in the codebase, ranked

1. **`POST /api/todos` with an `id` overwrote that todo** (`save` merges an entity that has an id).
   Fixed: the id is cleared on create. The same for comments.
2. **`POST /api/todos` with an unknown `user.id` was a 500** (foreign key). Fixed: the user is loaded,
   unknown is a 400. The response now shows the real user instead of `{id: 1, username: null}`.
3. **Entities are the API.** Request and response bodies are JPA entities: clients can send fields
   they shouldn't (fixed case by case above), and lazy relations are serialised by Jackson. Next
   step: request/response records (`CreateTodoRequest`, `TodoResponse`), which also makes it
   possible to turn off open-in-view (`spring.jpa.open-in-view=false`).
4. **`DELETE /api/todos/999` returned 204.** Now 404, consistent with `DELETE /api/users/999`.
   Idempotent-delete-returns-204 is also defensible; pick one for the whole API.
5. **No validation on comments or users** (blank `content`, invalid `email`). Not asked; same fix as
   Task 3.
6. `completed` is a nullable `Boolean`; a primitive `boolean` with a default would remove a null
   state nobody needs.
7. `show-sql` and the H2 console are on in the only profile; fine for practice, not for production.
