# Interview Tasks — Connection Pool Exhaustion

> **In `start/`, `./check` FAILS on purpose: 14 of 30 checks pass.** Tasks 2 to 5 turn the other 16
> green. Task 1 documents the problem and Task 6 is the final comparison: you run things, look, and
> answer questions.

Do the tasks in order. Every fix ends with an inspection: a green test tells you the fix works, the
inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not fix
`OneTransactionCheckout`: it stays broken so you can compare against it.

---

## Task 1: See It Break (15 min)

**Story:** *The payment provider had a slow afternoon. For twenty minutes the whole shop was down:
the product pages, the search, the health check, everything. The provider only handles payments.
The database graphs looked calm. Before you change anything, reproduce it and explain it.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many checkouts were waiting on the provider? How many
   of the pool's connections were in use? What happened to `/api/products` and
   `/actuator/health`?
2. Read the example error. Which exception is it, who threw it, and after how long?
3. `./demo --checkouts 9`. What changed? Why does one free connection make such a difference?
4. `./inspect`. In `pg_stat_activity`, what state are the checkout sessions in? What is their last
   statement? Is Postgres doing any work for them?
5. Open `CheckoutService.checkout`. Mark the line where the connection is taken and the line where
   it is given back.

**Acceptance Criteria** (`./check 1`, already passing: these tests document the problem)
- [ ] You can say who holds the 10 connections, and what they are doing with them
- [ ] You can explain why `/api/products` fails although it never calls the provider
- [ ] You can name the exception, the setting that decides how long a caller waits, and its default
- [ ] You can explain what `idle in transaction` means and why the database "looks idle"

**Hints:**
- Read the `waiting` number in the pool line and in the error message
- HikariCP refuses a `connection-timeout` under 250 ms. Try `--spring.datasource.hikari.connection-timeout=100`
  in your head first: what would happen at startup?

---

## Task 2: Move the Remote Call Out of the Transaction (25 min)

**Story:** *The checkout must never hold a database connection while it waits for the provider. It
must still be correct: the stock and the order are saved together, the customer is never charged
twice, and a payment that went through is never forgotten. Fix `CheckoutService` and
`PaymentReconciler`.*

**Acceptance Criteria** (`./check 2`)
- [ ] While 10 checkouts wait for the provider, none of them holds a connection
      — `SplitCheckoutIT.noConnectionHeldWhileWaiting`
- [ ] While the provider hangs, `/api/products` answers 20 of 20, and `/actuator/health` stays UP
      — `SplitCheckoutIT.productsKeepAnswering`, `SplitCheckoutIT.healthStaysUp`
- [ ] Before the provider is called, the order is saved (committed) as `PAYMENT_PENDING`, and the
      provider receives that order's idempotency key — `SplitCheckoutIT.ordersArePendingWhileWaiting`
- [ ] Transaction 1 is all or nothing: if saving the order fails, no stock is reserved and the
      provider is never called — `SplitCheckoutIT.firstTransactionIsAtomic`
- [ ] If saving the answer fails after the provider took the money, the order stays
      `PAYMENT_PENDING` (a 202, not a 500), and `PaymentReconciler` marks it `PAID` without charging
      again — `SplitCheckoutIT.reconcilerFinishesAnOrderWhoseSecondTransactionFailed`
- [ ] The baseline tests still pass

**Hints:**
- Two short transactions with the HTTP call between them. `OrderBook` already has
  `createPending` and `markPaid`
- `TransactionTemplate` is a bean you can inject. So is a second service with `@Transactional`
  methods
- A `@Transactional` method called as `this.something()` does not start a transaction. Why not?
  Which of the checks catches it?
- `PaymentPendingException` already becomes a 202 in `ApiExceptionHandler`

---

## Task 3: Inspect the Split, Then Fix Open Session in View (25 min)

**Story:** *`./check 2` is green. You deploy, the provider has another slow afternoon, and the shop
goes down again. Find out why, then fix it without breaking the shipping quote.*

**Steps:**
1. `./demo`. Compare with Task 1. What is the RESULT? What is the pool line? What state are the
   Postgres sessions in now?
2. `./check 2` calls `CheckoutService` directly. `./demo` goes through HTTP. What does a web request
   add?
3. Start the application with its normal logging
   (`./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=0`, Ctrl+C to stop) and read the
   startup log. Find the warning about
   `spring.jpa.open-in-view`.
4. `./demo --scenario osiv`. The shipping quote never opens a transaction itself. Who holds the
   connection?

**Acceptance Criteria** (`./check 3`)
- [ ] Open Session in View is off — `OpenSessionInViewIT.openSessionInViewIsOff`
- [ ] 10 checkouts over HTTP waiting for the provider hold no connection
      — `OpenSessionInViewIT.checkoutsOverHttpHoldNoConnection`
- [ ] 10 shipping quotes waiting for the provider hold no connection, and `/api/products` keeps
      answering — `OpenSessionInViewIT.shippingQuotesHoldNoConnection`
- [ ] The shipping quote still lists every item with its product name
      — `OpenSessionInViewIT.shippingQuoteListsTheItems` (already passing: keep it that way)
- [ ] The cart, its items and their products are read in one SQL statement
      — `OpenSessionInViewIT.shippingQuoteUsesOneQuery`
- [ ] `./demo` and `./demo --scenario osiv` both print `RESULT: OK`
- [ ] You can say when Open Session in View takes a connection and when it gives it back

**Hints:**
- Turn it off first, then run `./demo --scenario osiv` and read the RESULT
- `@Transactional` on the controller, or `hibernate.enable_lazy_load_no_trans`, would make the
  error go away. What would each one cost? Which check catches each?
- A `join fetch` query in `CartRepository`

---

## Task 4: Size the Pool (25 min)

**Story:** *In the incident review someone says: "the pool was too small, set it to 200". There are
3 instances of the service. Show what 200 would really do, then make the application refuse a pool
size that cannot work. Implement `PoolSizing` and `ConnectionBudget`.*

**Steps:**
1. `./demo --scenario big-pool`. How many connections did each instance get? What did Postgres say
   to the rest? How many connections does Postgres allow, and who used them?
2. `./demo --scenario big-pool --instances 3 --pool-size 40`. Predict the RESULT first.
3. Your checkouts take 20 ms of database time and 2 s of provider time. With 50 checkouts a second,
   how many connections do they need in Task 1's design, and in Task 2's?

**Acceptance Criteria** (`./check 4`)
- [ ] Postgres 17 allows 100 connections by default, 3 of them for superusers
      — `TooManyClientsIT.postgresDefaults` (already passing)
- [ ] With `max_connections = 20`, the 21st connection gets `FATAL: sorry, too many clients already`,
      and a pool of 30 surfaces it as `SQLTransientConnectionException`
      — `TooManyClientsIT.the21stConnectionIsRefused`, `TooManyClientsIT.aBigPoolMovesTheQueueIntoPostgres`
      (already passing)
- [ ] Little's law: 200 checkouts a second holding a connection for 2 s need 400; for 20 ms, 4
      — `PoolSizingTest.littlesLaw`
- [ ] The connection budget: 97 of 100 available, 24 each for 4 instances
      — `PoolSizingTest.connectionBudget`
- [ ] 3 instances x a pool of 10 against `max_connections = 20` refuses to start and says why
      — `TooManyClientsIT.applicationRefusesAPoolThatCannotFit`
- [ ] `./demo --scenario big-pool` prints `RESULT: OK. The application refused to start...`

**Hints:**
- `select setting::int from pg_settings where name = 'max_connections'`. Also
  `superuser_reserved_connections` and `reserved_connections`
- `HikariDataSource.getMaximumPoolSize()`
- An exception thrown from `afterPropertiesSet` stops the application from starting

---

## Task 5: Find the Leak (20 min)

**Story:** *A week later the shop freezes again, and this time the provider is fine. It gets worse
through the day and a restart fixes it, until it does not. Nobody touched the checkout. Find the
code that is losing connections, without reading every file.*

**Steps:**
1. `./demo --scenario leak`. How many connections are in use after the reports have been answered?
   What do the Postgres sessions look like?
2. `./inspect --scenario leak`. Which statement did the stuck sessions run last?
3. Turn on HikariCP's leak detection (look up `leak-detection-threshold`), run the demo again, and
   read "taken at".

**Acceptance Criteria** (`./check 5`)
- [ ] Leak detection is on, and it logs the stack trace of the method that took the connection
      — `ConnectionLeakIT.leakDetectionNamesTheMethod`
- [ ] 10 rejected reports answer 400 and give every connection back
      — `ConnectionLeakIT.rejectedReportsGiveTheirConnectionsBack`
- [ ] After them, `/api/products` still answers — `ConnectionLeakIT.productsStillAnswerAfterRejectedReports`
- [ ] `./demo --scenario leak` prints `RESULT: OK`
- [ ] You can explain why leak detection does not fix anything, and what else it reports

**Hints:**
- HikariCP ignores a threshold under 2000 ms. Read the startup log if you try 500
- What happens to the `close()` calls when `executeQuery` throws?

---

## Task 6: Compare, and the Interview Answer (15 min)

**Story:** *"Our app froze under load and the database looked idle. What do you check?" Collect the
evidence, then answer it in two minutes.*

**Steps:**
1. In `solution/` (or your finished `start/`), run `./demo --scenario one-transaction` and `./demo`.
   Compare the pool line, the Postgres line and the RESULT.
2. `./inspect --scenario one-transaction` and `./inspect`. Compare how long each connection is out
   of the pool, using the timeline.
3. Fill in, for each problem: what you saw in the pool, what you saw in Postgres, the fix.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can list, in order, what you would look at first: pool metrics, thread dump, `pg_stat_activity`
- [ ] For each of the four causes in this project you can name the evidence that points to it
- [ ] You can explain why raising the pool size is usually the wrong first move

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- Our app froze under load and the database looked idle. What do you check? (The pool first:
  HikariCP's active at the maximum and threads waiting, or `hikaricp.connections.pending` and
  `hikaricp.connections.timeout` in the metrics, and `SQLTransientConnectionException` in the logs.
  Then a thread dump: who is waiting in `HikariPool.getConnection`, and what are the threads that
  hold connections doing? Then `pg_stat_activity`: sessions `idle in transaction` with an old
  `xact_start` mean the application holds transactions open while doing something else. Then
  `max_connections` against instances x pool size.)
- Why is calling another service inside a transaction a problem? (The transaction holds a database
  connection, and often row locks, for as long as the other service takes. The pool is shared by
  every request, so one slow dependency takes down endpoints that never call it.)
- How do you keep it consistent once the call is outside the transaction? (Save the intent first,
  for example an order `PAYMENT_PENDING` with an idempotency key, commit, call the provider with the
  key, then record the result in a second transaction. If the second transaction fails, a
  reconciler asks the provider again with the same key. It is eventual consistency, and the status
  column makes the in-between state visible.)
- What is self-invocation? (A Spring proxy adds the transaction around a call that comes from
  outside the bean. A call to `this.method()` goes straight to the object, so its `@Transactional`
  is ignored. Use `TransactionTemplate` or move the method to another bean.)
- What is Open Session in View? (An interceptor that opens a JPA EntityManager when a web request
  starts and closes it when the response is written, so lazy associations can be loaded anywhere,
  even in the view. The cost: from the first transaction or repository call until the response is
  written, the request keeps a database connection. Spring Boot turns it on by default and logs a
  warning unless you set `spring.jpa.open-in-view` explicitly.)
- Turning it off gave you `LazyInitializationException`. What is the right fix? (Load what the
  response needs inside the query: a `join fetch`, an entity graph or a DTO projection. Not
  `@Transactional` on the controller and not `enable_lazy_load_no_trans`: one holds the connection
  again, the other runs a query per lazy access.)
- How big should the pool be? (Small. By Little's law, connections in use = requests per second x
  time each holds one. Shorten the hold time first. The HikariCP wiki gives
  `(core_count * 2) + effective_spindle_count`, credited to the PostgreSQL project, as a starting
  point to measure from, not a rule. And instances x pool size must fit in `max_connections`.)
- What does raising the pool to 200 do? (The waiting moves from the pool into Postgres, where 200
  connections compete for a few CPU cores. Past `max_connections`, which is 100 by default, new
  connections are refused with `FATAL: sorry, too many clients already`.)
- How do you find a connection leak? (Watch active connections that never come back down. Turn on
  `leak-detection-threshold`: HikariCP logs the stack trace of where any connection held longer than
  that was taken. The fix is try-with-resources, or `JdbcTemplate` and repositories, which close for
  you.)
- What is the minimum `connection-timeout`, and why not set it very low? (HikariCP refuses less than
  250 ms. A short timeout makes a starved pool fail fast instead of piling up threads, but too short
  and a normal burst fails. A few seconds is common; the default of 30 s is long enough to stack up
  every request thread.)

## Tips for Interviewers

- The weakest answer to the opening question is "add more connections". Ask what happens at
  Postgres, and what happens with 3 instances.
- In Task 2, watch for `@Transactional` methods called on `this`. The pool check passes, and the
  atomicity check catches it: ask the candidate why the stock went down for an order that was never
  saved.
- Ask what happens if the provider charged the card and the second transaction failed. A strong
  candidate talks about the status column, the idempotency key and reconciliation before you
  mention them.
- Task 3 step 1 is the moment that separates levels: "I moved the call out of the transaction and it
  still holds the connection". Give them time to find Open Session in View on their own.
- For the leak, ask whether leak detection should run in production. It costs little, but it also
  reports connections that are held legitimately for long; a long hold is worth knowing about too.
