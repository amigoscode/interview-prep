# Guided Tasks — Connection Pool Exhaustion

The same six tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to run,
the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Timings, process ids and the order of lines will differ on your machine. The counts and the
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
Scenario: checkout | 10 checkouts, then 20 x GET /api/products
Pool: 10 connections, connection-timeout 500 ms | Open Session in View: on | leak detection: off

The provider stops answering. 10 customers ask for a checkout.

While the provider hangs
  checkouts waiting on the provider            10
  pool (HikariPoolMXBean)                      active 10, idle 0, waiting 0, total 10
  checkout-service sessions in Postgres        10 idle in transaction

20 x GET /api/products and GET /actuator/health, while it still hangs
  /api/products                                20 x 503 DB_POOL_TIMEOUT
  most threads waiting for a connection        21
  example error                                HikariPool-1 - Connection is not available, request timed out after 509ms (total=10, active=10, idle=0, waiting=19)
  /actuator/health                             503 DOWN (db: DOWN)

The provider answers
  checkouts                                    10 x 201 PAID
  pool afterwards                              active 0, idle 10, waiting 0, total 10

RESULT: EXHAUSTED. 10 of 10 connections held by checkouts waiting on HTTP; /products failed 20 of 20
```

Read it from the top:

- The pool has **10** connections (HikariCP's default) and a caller waits at most **500 ms** for one.
- 10 checkouts are waiting for the provider, and the pool says **active 10, idle 0**. Every
  connection is out, and none of them is doing any database work.
- 20 people open the product list. It is one quick query that has nothing to do with payments. All
  20 fail. So does the health check, which is what a load balancer uses to decide whether to send
  this instance any traffic at all.
- The moment the provider answers, all 10 checkouts finish and the pool is idle again. Nothing was
  broken except the timing.

### The error

```
HikariPool-1 - Connection is not available, request timed out after 509ms (total=10, active=10, idle=0, waiting=19)
```

HikariCP throws `java.sql.SQLTransientConnectionException` with this message when no connection
becomes free within `connection-timeout`. It even prints the pool's state: 10 in total, 10 active,
none idle, 19 more threads waiting behind this one. `ApiExceptionHandler` turns it into a
`503 DB_POOL_TIMEOUT`. Spring wraps it on the way: in `CannotCreateTransactionException` when a
transaction starts, in a `DataAccessException` for a plain query.

The timeout is `spring.datasource.hikari.connection-timeout=500` in `application.properties`. The
default is **30 seconds**: with the default, each of those 20 requests would have hung for 30
seconds, holding a Tomcat thread, before failing. HikariCP refuses anything under 250 ms. With
`connection-timeout=100` the application does not even start:

```
Failed to bind properties under 'spring.datasource.hikari' to com.zaxxer.hikari.HikariDataSource:
    Property: spring.datasource.hikari.connection-timeout
    Reason: java.lang.IllegalArgumentException: connectionTimeout cannot be less than 250ms
```

### One connection makes all the difference

```bash
./demo --checkouts 9
```

```
RESULT: OK. provider hung, pool active 9-9 while 9 checkouts waited, /products answered 20 of 20
```

Nine checkouts hold nine connections. The tenth is shared by everyone else, and a product list query
takes a millisecond, so 20 requests take turns on it and all succeed. Pool exhaustion is a cliff,
not a slope: everything is fine until the last connection is taken.

### Look inside

```bash
./inspect
```

```
POOL OVER THE RUN (HikariPoolMXBean, sampled every 10 ms, a row each time a number changes)
  ms    phase                          active  idle  waiting  total
  ----  -----------------------------  ------  ----  -------  -----
  2     idle application               0       10    0        10
  99    10 checkouts sent              9       1     0        10
  149   10 checkouts sent              10      0     0        10
  171   all checkouts at the provider  10      0     0        10
  516   20 x /api/products sent        10      0     20       10
  1010  20 x /api/products sent        10      0     2        10
  1023  /api/products answered         10      0     0        10
  1233  provider answers               8       2     0        10
  1311  all checkouts answered         0       10    0        10

POSTGRES WHILE THE PROVIDER HANGS: SESSIONS BY STATE (pg_stat_activity)
  application_name  state                sessions  oldest_xact_ms
  ----------------  -------------------  --------  --------------
  checkout-service  idle in transaction  10        386

POSTGRES WHILE THE PROVIDER HANGS: EVERY SESSION (xact_age_ms = how long its transaction has been open)
  pid   application_name  state                xact_age_ms  last_statement
  ----  ----------------  -------------------  -----------  --------------------------------------------------------------
  2270  checkout-service  idle in transaction  395          select sum(ci.quantity * p.price_cents) from cart_item ci join
  ...   (10 rows like this one)

CONNECTIONS: THE LIMIT AND WHO USES THEM
  max_connections  superuser_reserved_connections  reserved_connections  in_use_now
  ---------------  ------------------------------  --------------------  ----------
  100              3                               0                     11
```

(Some rows of the timeline are left out here.)

- **The timeline.** Active goes to 10 as the checkouts arrive and stays there. When the product
  requests arrive, **waiting** jumps to 20. About 500 ms later it drops to 0: they did not get a
  connection, they gave up.
- **`idle in transaction`.** Postgres's word for "this session has an open transaction, and it is
  waiting for the application to send the next statement". It uses no CPU and runs no query. That
  is why the database dashboards looked calm. The last statement is the cart total, the first SQL
  of the checkout. The transaction has been open for 390 ms and counting.
- The application set `ApplicationName=checkout-service` on its connections
  (`spring.datasource.hikari.data-source-properties.ApplicationName`), which is how you can tell
  its sessions apart from everyone else's. Do the same in production.

### Find it in the code

`CheckoutService.checkout`:

```java
@Transactional
public CheckoutResult checkout(long cartId) {
    long total = orders.cartTotal(cartId);                  // first SQL: the transaction has its connection
    UUID key = UUID.randomUUID();
    PaymentResult payment = payments.charge(key, total);    // HTTP: could take seconds, or for ever
    orders.reserveStock(cartId);
    long orderId = orders.insertPaid(cartId, total, key, payment.paymentId());
    return new CheckoutResult(orderId, "PAID", payment.paymentId(), total);
}                                                           // commit: the connection goes back
```

A transaction lives on one connection. Spring takes it from the pool no later than the first SQL
statement and gives it back at commit or rollback. Everything between, including the HTTP call, holds it.
The pool is shared by every request in the application, so the provider's bad afternoon became
everyone's.

### Check

```bash
./check 1
```

6 of 6 pass: 10 checkouts hold 10 of 10 connections, Postgres sees 10 sessions `idle in
transaction`, the 11th checkout and 20 product lists get `503 DB_POOL_TIMEOUT` (and the test sees
threads waiting in the pool first), the health check is `503 DOWN`, and everything recovers when the
provider answers.

These pass on purpose, and they stay green. They use `OneTransactionCheckout`, a copy of the
original checkout that nobody fixes, so you can always compare against it.

---

## Task 2: Move the Remote Call Out of the Transaction

**The idea:** a transaction should only be open while you talk to the database. Split the checkout
into two short transactions with the HTTP call between them, when no connection is held.

### Before

```bash
./check 2
```

0 of 6 pass.

### Step 1: the checkout

Replace `CheckoutService` with:

```java
@Service
public class CheckoutService {

    private final TransactionTemplate transaction;
    private final OrderBook orders;
    private final PaymentClient payments;

    public CheckoutService(TransactionTemplate transaction, OrderBook orders, PaymentClient payments) {
        this.transaction = transaction;
        this.orders = orders;
        this.payments = payments;
    }

    public CheckoutResult checkout(long cartId) {
        // Transaction 1: read the cart, reserve the stock, save the order as PAYMENT_PENDING. Milliseconds.
        PendingOrder order = transaction.execute(status -> {
            long total = orders.cartTotal(cartId);
            orders.reserveStock(cartId);
            UUID key = UUID.randomUUID();
            long orderId = orders.createPending(cartId, total, key);
            return new PendingOrder(orderId, cartId, total, key);
        });

        // No transaction, no connection: the slow call. The key makes asking again safe.
        PaymentResult payment;
        try {
            payment = payments.charge(order.idempotencyKey(), order.totalCents());
        } catch (ProviderException e) {
            throw new PaymentPendingException(order.id(), e);
        }

        // Transaction 2: record the answer.
        try {
            transaction.executeWithoutResult(status -> orders.markPaid(order.id(), payment.paymentId()));
        } catch (DataAccessException | TransactionException e) {
            throw new PaymentPendingException(order.id(), e);
        }
        return new CheckoutResult(order.id(), "PAID", payment.paymentId(), order.totalCents());
    }
}
```

Imports: `org.springframework.transaction.support.TransactionTemplate`,
`org.springframework.transaction.TransactionException`, `org.springframework.dao.DataAccessException`,
`com.amigoscode.pool.provider.ProviderException`. Spring Boot already provides a
`TransactionTemplate` bean. The class has no `@Transactional` any more.

What each part does:

- **Transaction 1** reserves the stock and saves the order with status `PAYMENT_PENDING` and an
  idempotency key, then commits. From now on the order exists, even if the application dies.
- **The payment call** runs outside any transaction. The connection is back in the pool. The
  idempotency key goes to the provider in the `Idempotency-Key` header, so asking twice with the
  same key returns the first payment instead of taking a second one.
- **Transaction 2** marks the order `PAID`. One statement.
- If the provider does not answer, or transaction 2 fails, nobody knows whether the money moved.
  The customer gets **202 PAYMENT_PENDING**, not a 500 and not "payment failed".

### Why `TransactionTemplate`, and not `@Transactional` methods?

The obvious version is two `@Transactional` methods in the same class:

```java
public CheckoutResult checkout(long cartId) {
    PendingOrder order = reserve(cartId);          // this.reserve(...)
    ...
}

@Transactional(propagation = Propagation.REQUIRES_NEW)
public PendingOrder reserve(long cartId) { ... }
```

This compiles, and `@Transactional` on `reserve` does **nothing**. Spring adds transactions with a
proxy that wraps the bean. A call from another bean goes through the proxy; `this.reserve(...)`
goes straight to the object and skips it. That is **self-invocation**. Every statement in `reserve`
then runs in autocommit mode, one transaction each.

The pool check passes, because nothing holds a connection. The atomicity check does not:

```
  [FAIL] Split checkout: transaction 1 is all or nothing: if saving the order fails, no stock is reserved and the provider is never called
           [stock after a checkout whose order could not be saved]
           expected: 4999940
           but was: 4999934
```

The stock went down by 6 for an order that was never saved. Use `TransactionTemplate`, as above, or
move the two transactional methods into a separate bean and call that bean.

### Step 2: the reconciler

What if the provider took the money and transaction 2 failed? The order says `PAYMENT_PENDING`, the
customer has paid. Something has to finish it. In `PaymentReconciler`:

```java
public int reconcile(Duration olderThan) {
    int paid = 0;
    for (PendingOrder order : orders.pendingOlderThan(olderThan)) {
        try {
            PaymentResult payment = payments.charge(order.idempotencyKey(), order.totalCents());
            orders.markPaid(order.id(), payment.paymentId());
            paid++;
        } catch (RuntimeException e) {
            // Still unknown. It stays PAYMENT_PENDING and the next run tries again.
        }
    }
    return paid;
}
```

Import `com.amigoscode.pool.provider.PaymentClient.PaymentResult`. It asks the provider again with
the **same key**. If the first call went through, the provider answers with that payment and
charges nothing. If it never arrived, the payment happens now. Either way the order ends `PAID`, and
the customer paid once. In production this runs on a schedule (`@Scheduled`, or a job), only for
orders older than the longest a checkout can take, so it never races a checkout still in progress.
Note it holds no transaction across the HTTP call either.

### After

```bash
./check 2
```

6 of 6 pass.

The reconciler check makes transaction 2 fail on purpose: it adds a trigger to `orders` that raises
an error whenever a row becomes `PAID`. The provider takes the money, the checkout throws
`PaymentPendingException`, the order is still there. Then it drops the trigger, runs the reconciler,
and checks: one order `PAID`, one payment taken, one call answered from the provider's idempotency
store.

### The trade-off

You gave up one thing: the checkout is no longer a single atomic unit. There is now a moment when
the order exists and its payment is not confirmed. That is not a bug, it is the honest state of the
world, and the status column makes it visible. The rules that keep it safe:

- Save the intent (the order and its key) **before** the remote call.
- Make the remote call safe to repeat (the idempotency key).
- Have something that finishes every in-between state (the reconciler).

See [Idempotency](../../junior-mid/09-idempotency/) for the provider's side of the key.

---

## Task 3: Inspect the Split, Then Fix Open Session in View

### Step 1: deploy it

`./check 2` is green. Run the demo, which goes through HTTP like a real customer:

```bash
./demo
```

```
While the provider hangs
  checkouts waiting on the provider            10
  pool (HikariPoolMXBean)                      active 10, idle 0, waiting 0, total 10
  checkout-service sessions in Postgres        10 idle

20 x GET /api/products and GET /actuator/health, while it still hangs
  /api/products                                20 x 503 DB_POOL_TIMEOUT
  /actuator/health                             503 DOWN (db: DOWN)

RESULT: EXHAUSTED. 10 of 10 connections held by checkouts waiting on HTTP; /products failed 20 of 20
```

Still exhausted. But look at Postgres: the sessions are now `idle`, not `idle in transaction`. The
transactions **did** commit. Yet the pool says all 10 connections are still out. Something outside
`CheckoutService` is holding them.

### Step 2: what HTTP adds

`./check 2` called `CheckoutService` straight from test threads. `./demo` sends a web request. So
look at what Spring Boot wraps around a web request. Start the application with its normal logging
(the demo hides it):

```bash
./mvnw spring-boot:run -Dspring-boot.run.arguments=--server.port=0
```

Among the startup lines (Ctrl+C to stop it):

```
WARN ... JpaBaseConfiguration$JpaWebConfiguration : spring.jpa.open-in-view is enabled by default.
Therefore, database queries may be performed during view rendering. Explicitly configure
spring.jpa.open-in-view to disable this warning
```

That is **Open Session in View** (OSIV). With Spring Data JPA in a web application, Spring Boot
registers an `OpenEntityManagerInViewInterceptor`. It opens a JPA `EntityManager` (a Hibernate
session) when the request starts and closes it after the response is written, so that lazy
associations can still be loaded while the response is built. It is on unless you say otherwise,
and Spring Boot 4 still warns about it.

### When OSIV takes the connection, and when it gives it back

The session is opened at the start of the request, but it does not take a connection yet. This was
measured while building this project, with throwaway endpoints that each held 3 requests open
after doing their work:

| What the request did before waiting | Connections held, OSIV on | OSIV off |
|---|---|---|
| nothing with the database | 0 | 0 |
| a `JdbcTemplate` query, no transaction | 0 | 0 |
| a transaction (`TransactionTemplate`, plain JDBC inside) | **3** | 0 |
| a repository call (`products.count()`) | **3** | 0 |

The connection is taken the first time the request opens a transaction or runs a query through the
EntityManager. JPA transactions run on the request's session, and Spring configures Hibernate to
keep a connection once it has one until the session closes
(`hibernate.connection.handling_mode=DELAYED_ACQUISITION_AND_HOLD`, set by
`HibernateJpaVendorAdapter`). So it is given back when the session closes: after the response is
written. Committing the transaction does not give it back.

That is why the split did not help over HTTP. Transaction 1 ran on the request's session, committed,
and the session kept the connection through the HTTP call and transaction 2.

### Step 3: the shipping quote

```bash
./demo --scenario osiv
```

```
While the provider hangs
  shipping quotes waiting on the provider      10
  pool (HikariPoolMXBean)                      active 10, idle 0, waiting 0, total 10
  checkout-service sessions in Postgres        10 idle

RESULT: EXHAUSTED. 10 of 10 connections held by shipping quotes waiting on HTTP; /products failed 20 of 20
```

`ShippingService.quote` has no `@Transactional` at all:

```java
Cart cart = carts.findById(cartId).orElseThrow(...);    // repository call: OSIV keeps the connection from here
List<Line> lines = cart.getItems().stream()              // lazy: loads the items
        .map(item -> new Line(item.getProduct().getName(), item.getQuantity()))   // lazy: each product
        .toList();
...
ShippingQuote quote = shipping.quote(grams);            // the slow HTTP call, connection still held
```

It works only because OSIV keeps the session open, so `getItems()` and `getProduct()` can still
load. The price of that convenience is a connection for the whole request.

### Step 4: turn it off

In `application.properties`:

```properties
# Task 3: no Open Session in View.
spring.jpa.open-in-view=false
```

```bash
./demo
```

```
RESULT: OK. provider hung, pool active 0-0 while 10 checkouts waited, /products answered 20 of 20
```

The checkout is fixed. Now the shipping quote:

```bash
./demo --scenario osiv
```

```
The provider answers
  shipping quotes                              10 x 500
  pool afterwards                              active 0, idle 10, waiting 0, total 10

RESULT: BROKEN. The pool is fine, but 10 of 10 shipping quotes failed: 500 Cannot lazily initialize collection of role 'com.amigoscode.pool.cart.Cart.items' with key '1' (no session)
```

Without OSIV, `findById` runs in its own short transaction and closes its session when it returns.
`getItems()` then has no session to load from: `LazyInitializationException`. This is why people
leave OSIV on. Do not. The exception is telling you the code depends on lazy loading in a place it
should not.

### Step 5: fix the lazy loading properly

Load everything the quote needs in one query. In `CartRepository`:

```java
@Query("""
        select c from Cart c
          join fetch c.items i
          join fetch i.product
         where c.id = :id
        """)
Optional<Cart> findWithItemsAndProducts(@Param("id") long id);
```

Imports: `java.util.Optional`, `org.springframework.data.jpa.repository.Query`,
`org.springframework.data.repository.query.Param`.

In `ShippingService.quote`, use it:

```java
Cart cart = carts.findWithItemsAndProducts(cartId).orElseThrow(() -> new CartNotFoundException(cartId));
```

`join fetch` loads the cart, its items and their products in one SQL statement. When the method
returns, nothing is lazy any more, the connection is back in the pool, and the slow call holds
nothing.

Two fixes that make the error go away and are wrong:

- **`@Transactional` on `quote` or the controller.** The lazy loads work again, and the
  transaction holds the connection through the HTTP call. Back to Task 1. The "hold no connection"
  check fails.
- **`spring.jpa.properties.hibernate.enable_lazy_load_no_trans=true`.** Every lazy access opens its
  own little session and connection. No error, and one query per item and per product. The
  one-statement check fails.

### After

```bash
./check 3
```

5 of 5 pass.

Before this task the one-statement check saw **5** statements for a cart of 3 items: the cart, its
items, and one per product. `./demo --scenario osiv` now prints `RESULT: OK`. Run `./inspect`: the
checkout sessions are `idle`, the timeline shows active at 0 for the whole time the provider hangs.

See [Fetch types and N+1](../../junior-mid/02-fetch-types-n-plus-one/) for more on `join fetch`.

---

## Task 4: Size the Pool

### Step 1: what "set it to 200" does

```bash
./demo --scenario big-pool
```

```
Scenario: big-pool | 2 instances x pool 60 = 120 connections | Postgres max_connections: 100

After the pools stopped growing
  instance a pool                              active 0, idle 60, waiting 0, total 60
  instance b pool                              active 0, idle 39, waiting 0, total 39
  Postgres connections by application          checkout-service-a 60, checkout-service-b 39, demo 1
  in use / max_connections                     100 / 100

The provider hangs. 60 checkouts (one transaction each) at every instance
  instance a                                   60 waiting on the provider, 0 failed
  instance b                                   39 waiting on the provider, 21 failed: 21 x 503 DB_POOL_TIMEOUT
  example error                                instance-b - Connection is not available, request timed out after 505ms (total=39, active=39, idle=0, waiting=2)
  caused by                                    FATAL: sorry, too many clients already

RESULT: TOO MANY CLIENTS. 2 instances x pool 60 = 120 connections, max_connections 100; 21 of 120 checkouts failed with FATAL: sorry, too many clients already
```

Two copies of the application run in one JVM, each with its own pool of 60, against the same
Postgres. What happened:

- **The pools filled straight away, with no traffic.** HikariCP's `minimum-idle` defaults to the
  pool size, so each pool opens all its connections at startup and keeps them open.
- **Postgres allows 100.** `max_connections` is 100 on a default Postgres 17. Instance a got 60,
  the demo's own connection took 1, instance b got the remaining 39. Every further attempt was
  refused by Postgres with `FATAL: sorry, too many clients already`.
- **HikariCP reports it as a pool timeout.** Instance b's callers waited 500 ms for a connection the
  pool could not open, then got `SQLTransientConnectionException`, with Postgres's refusal as its
  cause.

(The `shop` user from `compose.yaml` is a superuser, because the Postgres image makes
`POSTGRES_USER` one, so it may also use the 3 slots kept for superusers. An application role should
not be a superuser: for it the limit is 97.)

A bigger pool does not create database capacity. It moves the queue from the pool, where waiting is
cheap and bounded by `connection-timeout`, into Postgres, where 120 sessions compete for a few CPU
cores, or are not let in at all.

### Step 2: how many do you need? Little's law

**Little's law**: the average number of things in a system = the rate they arrive x the time each
one stays. For a pool: connections in use = requests per second x seconds each request holds a
connection.

| | holds a connection for | at 200 checkouts a second |
|---|---|---|
| Task 1 design (HTTP inside the transaction) | about 2 s (the provider's time) | **400** connections |
| Task 2 design | about 20 ms (the SQL only) | **4** connections |

No pool size fixes the first line. The second line needs a pool of 10 with room to spare. Cutting
the hold time beats raising the pool size, every time.

The HikariCP wiki page "About Pool Sizing" says the same from the database side. It quotes a formula
it credits to the PostgreSQL project as a starting point: `connections = ((core_count * 2) +
effective_spindle_count)`, about 9 or 10 for a 4-core server with one disk. Its heading puts it as
"You want a small pool, saturated with threads waiting for connections". Treat the formula as a
place to start measuring, not a rule; the wiki itself says nobody has analysed how well it works
with SSDs.

### Step 3: implement `PoolSizing`

```java
public static int connectionsInUse(double requestsPerSecond, Duration heldPerRequest) {
    double seconds = heldPerRequest.toNanos() / 1_000_000_000.0;
    return (int) Math.ceil(requestsPerSecond * seconds - 1e-9);
}

public static int availableToApplication(int maxConnections, int superuserReserved, int reserved) {
    return Math.max(0, maxConnections - superuserReserved - reserved);
}

public static int maxPoolSizePerInstance(int available, int instances) {
    return available / instances;
}
```

(The `- 1e-9` stops floating-point noise from rounding 4.0000000001 up to 5.)

`availableToApplication` takes away both kinds of reserved slots: `superuser_reserved_connections`
(3 by default) and `reserved_connections` (0 by default, new in Postgres 16, for roles granted
`pg_use_reserved_connections`). Those are for an administrator who needs to log in while the
application has used everything else.

### Step 4: refuse to start when it cannot fit

In `ConnectionBudget.afterPropertiesSet`:

```java
@Override
public void afterPropertiesSet() {
    int maxConnections = setting("max_connections");
    int superuserReserved = setting("superuser_reserved_connections");
    int reserved = setting("reserved_connections");
    int available = PoolSizing.availableToApplication(maxConnections, superuserReserved, reserved);
    int poolSize = dataSource.getMaximumPoolSize();
    int needed = instances * poolSize;
    if (needed > available) {
        throw new IllegalStateException("Connection budget exceeded: " + instances + " instance(s) x maximum-pool-size "
                + poolSize + " = " + needed + " connections, but Postgres allows " + available
                + " (max_connections " + maxConnections + " - " + superuserReserved + " superuser_reserved_connections - "
                + reserved + " reserved_connections). Set spring.datasource.hikari.maximum-pool-size to "
                + PoolSizing.maxPoolSizePerInstance(available, instances) + " or less, or raise max_connections.");
    }
}

private int setting(String name) {
    Integer value = jdbc.queryForObject("select setting::int from pg_settings where name = ?", Integer.class, name);
    return value == null ? 0 : value;
}
```

`shop.instances` in `application.properties` says how many copies run. In real life it comes from
the deployment (the replica count), and you also leave room for migrations, admin tools and the
next deployment, when old and new instances run side by side.

### After

```bash
./check 4
./demo --scenario big-pool
```

```
  instance a                                   refused to start

  Connection budget exceeded: 2 instance(s) x maximum-pool-size 60 = 120 connections, but Postgres allows 97 (max_connections 100 - 3 superuser_reserved_connections - 0 reserved_connections). Set spring.datasource.hikari.maximum-pool-size to 48 or less, or raise max_connections.

RESULT: OK. The application refused to start: 2 instances x pool 60 = 120 connections do not fit in max_connections 100.
```

`./check 4` prints 6 of 6. Three of the checks passed from the start: they pin down the Postgres
side. One runs a second Postgres with `max_connections=20` and opens connections until the 21st gets
`FATAL: sorry, too many clients already`. Another points a HikariCP pool of 30 at it, borrows 20,
and shows the 21st `getConnection()` failing with `SQLTransientConnectionException` caused by that
same FATAL.

Failing at deploy time with a message that names both numbers beats failing at peak traffic with
`too many clients`.

---

## Task 5: Find the Leak

### Step 1: see it

```bash
./demo --scenario leak
```

```
Scenario: leak | 10 x GET /api/reports/low-stock?below=100&limit=-1, then 20 x GET /api/products
Pool: 10 connections, connection-timeout 500 ms | Open Session in View: off | leak detection: off

10 low-stock reports with limit=-1 (Postgres rejects a negative LIMIT)
  answers                                      10 x 400 REPORT_REJECTED
  example error                                Postgres refused the low-stock report: ERROR: LIMIT must not be negative
  pool afterwards                              active 10, idle 0, waiting 0, total 10
  checkout-service sessions in Postgres        10 idle
  leak detection                               off (leak-detection-threshold is 0): nothing logged

20 x GET /api/products
  answers                                      20 x 503 DB_POOL_TIMEOUT

RESULT: LEAKED. 10 of 10 connections never returned; /products failed 20 of 20
```

The 10 reports were answered, with a proper 400, and still hold 10 connections. Nobody is waiting
for anything. These connections will never come back: only a restart frees them. In production
this looks like a freeze that builds up over hours, one bad request at a time.

`./inspect --scenario leak` shows the 10 sessions as `idle`, no transaction, each with the report's
query (`select id, name, stock from product where stock < $1 ...`) as its last statement. A hint,
if you know the queries. In a big application you need something better.

### Step 2: turn on leak detection

In `application.properties`:

```properties
# Task 5: log where any connection held for more than 2 seconds was taken.
spring.datasource.hikari.leak-detection-threshold=2000
```

When a connection leaves the pool, HikariCP schedules a check for `threshold` ms later. If the
connection is still out by then, it logs a warning with the stack trace of the moment it was taken.
The minimum is 2000 ms. Below that, HikariCP turns leak detection off and says so at startup:
`leakDetectionThreshold is less than 2000ms or more than maxLifetime, disabling it.`

```bash
./demo --scenario leak
```

```
  pool afterwards                              active 10, idle 0, waiting 0, total 10
  leak detection                               10 x "Apparent connection leak detected"
  taken at                                     com.amigoscode.pool.report.StockReport.lowStock(StockReport.java:35)
```

In the application log the full warning looks like this:

```
WARN ... [l-1:housekeeper] com.zaxxer.hikari.pool.ProxyLeakTask : Connection leak detection triggered for org.postgresql.jdbc.PgConnection@5b14f482 on thread http-nio-auto-1-exec-1, stack trace follows

java.lang.Exception: Apparent connection leak detected
	at com.zaxxer.hikari.HikariDataSource.getConnection(HikariDataSource.java:127)
	at com.amigoscode.pool.report.StockReport.lowStock(StockReport.java:35)
	at com.amigoscode.pool.report.StockReportController.lowStock(StockReportController.java:21)
	...
```

The first line of your own code is the culprit: `StockReport.java`, line 35. Leak detection fixes
nothing. It points.

### Step 3: read the code

```java
try {
    Connection connection = dataSource.getConnection();        // line 35
    PreparedStatement statement = connection.prepareStatement(SQL);
    statement.setInt(1, below);
    statement.setInt(2, limit);
    ResultSet rows = statement.executeQuery();                  // throws for limit=-1
    ...
    rows.close();
    statement.close();
    connection.close();                                         // never reached
    return lines;
} catch (SQLException e) {
    throw new ReportRejectedException(...);
}
```

`close()` is on the happy path only. When Postgres rejects the query, `executeQuery` throws, the
`catch` turns it into a 400, and the connection is never given back.

### Step 4: fix it

Replace the body of `lowStock` with try-with-resources:

```java
public List<StockLine> lowStock(int below, int limit) {
    try (Connection connection = dataSource.getConnection();
         PreparedStatement statement = connection.prepareStatement(SQL)) {
        statement.setInt(1, below);
        statement.setInt(2, limit);
        try (ResultSet rows = statement.executeQuery()) {
            List<StockLine> lines = new ArrayList<>();
            while (rows.next()) {
                lines.add(new StockLine(rows.getLong("id"), rows.getString("name"), rows.getInt("stock")));
            }
            return lines;
        }
    } catch (SQLException e) {
        throw new ReportRejectedException("Postgres refused the low-stock report: " + e.getMessage(), e);
    }
}
```

Everything declared in the `try (...)` is closed when the block ends, in reverse order, whether it
ends normally or with an exception. Even simpler: `JdbcTemplate.query(SQL, rowMapper, below, limit)`
gets and closes the connection for you, and so does every Spring Data repository. Code that calls
`dataSource.getConnection()` by hand is where leaks live.

### After

```bash
./check 5
./demo --scenario leak
```

```
  pool afterwards                              active 0, idle 10, waiting 0, total 10
  leak detection                               on (2000 ms): no leak reported

RESULT: OK. 10 rejected reports, every connection returned; /products answered 20 of 20
```

`./check 5` prints 3 of 3. The leak detection check takes a connection in a method called
`takesAConnectionAndForgetsToCloseIt`, waits for HikariCP's warning, and checks that its stack
trace names that method.

Leave leak detection on. It is cheap. It also reports connections that are held legitimately for
longer than the threshold. A one-transaction checkout whose provider takes 3 seconds gets the same
warning, with `OneTransactionCheckout.checkout` in the stack trace, and when it finally commits
HikariCP adds `Previously reported leaked connection ... was returned to the pool (unleaked)`. A
connection held that long is worth knowing about too.

Run `./check`: it should now print 30 passes and no failures.

---

## Task 6: Compare, and the Interview Answer

### Step 1: before and after, side by side

Run both, in `solution/` or in your finished `start/`:

```bash
./demo --scenario one-transaction
./demo
```

| | one transaction (Task 1) | split, OSIV on (after Task 2) | split, OSIV off (after Task 3) |
|---|---|---|---|
| pool while the provider hangs | active 10, idle 0 | active 10, idle 0 | active 0, idle 10 |
| Postgres sessions | 10 `idle in transaction` | 10 `idle` | 10 `idle` |
| `/api/products` | 20 x 503 | 20 x 503 | 20 x 200 |
| `/actuator/health` | 503 DOWN | 503 DOWN | 200 UP |

In the right-hand column the 10 sessions are still there: they are the pool's connections, open
and idle, waiting to be borrowed. That is what a healthy pool looks like.

### Step 2: the timelines

```bash
./inspect --scenario one-transaction
./inspect
```

With one transaction, active stays at 10 from the moment the checkouts arrive until the provider
answers. With the split, active touches 10 for a few milliseconds as the checkouts run transaction
1, falls back to 0 while they all wait for the provider, and touches 10 again as they run
transaction 2. In one run: 10 active at 89 ms, 0 by 199 ms, 0 for the whole hang, 10 at 767 ms when
the provider answered, 0 again at 819 ms. That is Little's law in a picture: the same 10 checkouts, holding a connection for milliseconds
instead of the provider's time.

### Step 3: the four causes and their evidence

| Cause | Pool | Postgres | Fix |
|---|---|---|---|
| Remote call inside a transaction | active = max, threads waiting | `idle in transaction`, old `xact_start` | short transactions, call outside |
| Open Session in View | active = max, threads waiting | `idle`, no transaction | `spring.jpa.open-in-view=false`, fetch what you need |
| Leak | active stays high with no traffic | `idle`, same last query | try-with-resources, `JdbcTemplate`; leak detection to find it |
| Too many connections | pools cannot fill | at `max_connections`, `FATAL: sorry, too many clients already` | small pools, instances x pool size within budget |

### How to say it in an interview

> "If the app froze and the database looked idle, I would suspect the connection pool. First I look
> at the pool metrics: with HikariCP, active at the maximum and threads waiting, or
> `hikaricp.connections.pending` and `hikaricp.connections.timeout` from Actuator, and
> `SQLTransientConnectionException` with 'Connection is not available' in the logs. Then a thread
> dump: request threads parked in `HikariPool.getConnection`, and the threads that hold connections
> waiting on something else, usually an HTTP call. Then `pg_stat_activity`: sessions `idle in
> transaction` with an old `xact_start` mean we hold transactions open while doing something else.
> Sessions that are just `idle` while the pool says active point to Open Session in View or a leak,
> and leak detection tells me which code took them. The fix is almost never a bigger pool: by
> Little's law, connections needed is throughput times hold time, so I cut the hold time. Remote
> calls go outside the transaction, with a status column, an idempotency key and a reconciler to
> stay consistent. I turn off Open Session in View. And I check that instances times pool size fits
> in max_connections."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
