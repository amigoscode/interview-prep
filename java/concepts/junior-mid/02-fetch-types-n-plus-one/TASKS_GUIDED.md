# Guided Tasks — Fetch Types and the N+1 Problem

The same ten tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to run,
the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Response times differ on every machine and on every run. The statement counts, the SQL and the
`RESULT` line should match exactly.

**Before you start**

```bash
cd start
docker compose up -d
```

**The shop.** An `Order` belongs to one `Customer` and has `OrderItem`s. Each item points to a
`Product`. The demo fills the shop with the same data on every run: 200 orders, one customer per
order, 1 to 3 items per order, 20 products.

---

## Task 1: See the N+1

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
GET /api/orders?fetch=naive
Shop: 200 orders, 200 customers, 401 order items, 20 products. open-in-view: off.

1 request, 201 SQL statements

      1 x  select (4 columns) from orders o1_0 order by o1_0.id
    200 x  select (4 columns) from customer c1_0 where c1_0.id=?

  (--sql prints every statement in full)

HTTP status:            200
Orders in the response: 200
Response size:          22.2 KB
Response time:          87 ms

RESULT: N+1. 1 request ran 201 SQL statements: 1 query for the list, then 200 more, one row at a time.
```

One HTTP request. 201 trips to the database. The status is 200 and the JSON is correct, which is
what makes this problem easy to ship: no test fails, no error is logged.

### See the SQL

`./demo --sql`:

```
     1  select o1_0.id,o1_0.customer_id,o1_0.placed_at,o1_0.status from orders o1_0 order by o1_0.id
     2  select c1_0.id,c1_0.city,c1_0.email,c1_0.name from customer c1_0 where c1_0.id=?
     3  select c1_0.id,c1_0.city,c1_0.email,c1_0.name from customer c1_0 where c1_0.id=?
   ...
   201  select c1_0.id,c1_0.city,c1_0.email,c1_0.name from customer c1_0 where c1_0.id=?
```

Statement 1 reads the orders and does not mention the `customer` table. Statements 2 to 201 are
the same text 200 times; only the `?`, the customer id, changes.

### Find it in the code

`OrderService.list`, then `OrderSummary.from`, called once per order:

```java
case NAIVE -> summaries(orders.findAll(BY_ID));        // statement 1: the orders
```

```java
order.getCustomer().getName(),                         // the customer each row needs
order.getCustomer().getCity());
```

- **The "1"** is the query for the list.
- **The "N"** is one more query per row of that list, for something the first query did not bring:
  here, the customer of each order.

Nobody wrote a loop with a query in it. One surprise: in `start/` the 200 customer selects are
already sent inside `findAll`, before `OrderSummary.from` runs. Task 2 shows why. After Task 2
they move behind the getter.

### It grows with the data, and what N really counts

`./demo --orders 1000` prints `1 request, 1001 SQL statements`. In development you have 10 orders
and 11 statements, and it feels instant. In production the same code runs thousands.

`./demo --orders 200 --customers 20`:

```
1 request, 21 SQL statements

      1 x  select (4 columns) from orders o1_0 order by o1_0.id
     20 x  select (4 columns) from customer c1_0 where c1_0.id=?
```

Still 200 orders, but only 21 statements. Hibernate keeps every entity it has loaded in the session
(the persistence context). When order 21 asks for customer 1 again, Hibernate already has it. So N
is the number of **different customers**, not of orders. In the worst case they are the same.

### One more number, for Task 2

`./demo --endpoint report`:

```
GET /api/orders/report

1 request, 201 SQL statements

      1 x  select (4 columns) from orders o1_0
    200 x  select (4 columns) from customer c1_0 where c1_0.id=?

Response body:          {"NEW":66,"PAID":67,"SHIPPED":67}
```

`OrderService.statusReport` counts orders per status. It never calls `getCustomer()`, and it
still loads 200 customers. Remember that.

### Check

`./check 1` prints 2 of 2. These tests pass on purpose: they pin the bug down (201 statements for
200 customers, 21 for 20). The `naive` fetch plan stays like this for ever so you can compare the
fixes against it.

---

## Task 2: EAGER Is Not the Fix. Make the Associations LAZY

**The idea people have:** "The customers are loaded lazily, one by one. Make the association EAGER
and Hibernate will load them with the orders."

### Look at the mapping first

`./inspect`, section 1:

```
1. FETCH TYPES (what Hibernate read from your entity classes)

  association        kind         fetch  loads a
  -----------------  -----------  -----  ---------------
  Customer.orders    one-to-many  LAZY   List<Order>
  Order.customer     many-to-one  EAGER  Customer
  Order.items        one-to-many  LAZY   List<OrderItem>
  OrderItem.order    many-to-one  EAGER  Order
  OrderItem.product  many-to-one  EAGER  Product
```

`Order.customer` is **already EAGER**. In `Order.java` the annotation is a bare `@ManyToOne`.
Nobody chose EAGER. It is the default.

| Association | Default |
|---|---|
| `@ManyToOne`, `@OneToOne` (to-one) | **EAGER** |
| `@OneToMany`, `@ManyToMany` (to-many) | **LAZY** |

So the 201 statements of Task 1 came from an EAGER association. EAGER does not mean "with a join".
It means "load it now, not later". For a query like `findAll`, Hibernate runs the query as written,
sees 200 orders whose customer must be loaded now, and loads them one by one.

And EAGER has a second cost: the report never uses a customer and pays for 200 of them, because
EAGER applies to every code path that loads an order.

### The change

`./check 2` starts at 0 of 3. In `Order.java`:

```java
@ManyToOne(fetch = FetchType.LAZY)
@JoinColumn(name = "customer_id")
private Customer customer;
```

In `OrderItem.java`, both associations:

```java
@ManyToOne(fetch = FetchType.LAZY)
@JoinColumn(name = "order_id")
private Order order;

@ManyToOne(fetch = FetchType.LAZY)
@JoinColumn(name = "product_id")
private Product product;
```

Import `jakarta.persistence.FetchType` in both files.

### After

`./demo --endpoint report`:

```
1 request, 1 SQL statement

      1 x  select (4 columns) from orders o1_0

Response body:          {"NEW":66,"PAID":67,"SHIPPED":67}

RESULT: OK. 1 request, 1 SQL statement.
```

The report went from 201 statements to 1 without touching the report's code.

`./demo` still prints `1 request, 201 SQL statements`. That is expected. The list **does** use the
customer, so the customers are still loaded one by one, now at the moment
`getCustomer().getName()` is called instead of right after the query. LAZY stops you paying for
data you do not use. It does not fix the N+1 for data you do use. That is Task 6.

`./check 2`: 3 of 3 pass.

---

## Task 3: Inspect Lazy Loading: the Proxy, the Exception, Open-in-View

Run `./inspect`. Section 1 now says LAZY for all five associations. `Order.items` and
`Customer.orders` were LAZY before you changed anything: to-many is lazy by default.

### Step 2: what is in the field

```
2. ORDER 1, JUST LOADED: entityManager.find(Order.class, 1)

     sql: select o1_0.id,o1_0.customer_id,o1_0.placed_at,o1_0.status from orders o1_0 where o1_0.id=?

  What is in the order's fields right now, before anyone used them:

  field           loaded?  class of the object in the field
  --------------  -------  --------------------------------------------------------
  order.customer  NO       com.amigoscode.fetching.customer.Customer$HibernateProxy
  order.items     NO       org.hibernate.collection.spi.PersistentBag
```

One statement, and it reads only the `orders` table.

`order.customer` is not null and it is not a `Customer`. It is a `Customer$HibernateProxy`: a class
Hibernate generated at startup that **extends** `Customer`, so your code cannot tell the
difference. The proxy holds the customer's id, and a reference to the session that created it. The
id comes from `o1_0.customer_id` in the statement above: the foreign key is in the order row, so
Hibernate knows *which* customer it is without loading it.

(Before Task 2 the same line said `yes` and `com.amigoscode.fetching.customer.Customer`: the real
class, loaded with a join.)

### Step 3 and 4: when the placeholders run their queries

```
3. USE THEM, ONE AT A TIME (still inside the transaction, the session is open)

  order.getCustomer().getId()           -> 1            0 statements
  order.getCustomer().getName()         -> Customer 1   1 statement
         sql: select c1_0.id,c1_0.city,c1_0.email,c1_0.name from customer c1_0 where c1_0.id=?
  order.getCustomer().getCity()         -> Lagos        0 statements
  order.getItems().size()               -> 2            1 statement
         sql: select i1_0.order_id,i1_0.id,i1_0.product_id,i1_0.quantity from order_item i1_0 where i1_0.order_id=?
  items.get(0).getProduct().getName()   -> Desk lamp    1 statement
         sql: select p1_0.id,p1_0.name,p1_0.price from product p1_0 where p1_0.id=?
```

- `getId()`: 0 statements. The proxy already knows the id.
- `getName()`: 1 statement. The first call to anything else makes the proxy ask its session to load
  the whole customer row. This is **initializing** the proxy. That statement is the "+1" from
  Task 1; in the list it happens 200 times.
- `getCity()`: 0 statements. The proxy is initialized and stays that way.
- `order.items` is a `PersistentBag`, Hibernate's own `List`: a wrapper that loads its rows the
  first time you read from it (`size()`, `get()`, iterating). Same idea: a placeholder plus a
  session. Each item's product is a proxy again, so reading its name is one more statement.

### Step 5: after the transaction

```
4. AFTER THE TRANSACTION (the session is closed)

  Order 2 was loaded in the same transaction, and nobody used its customer or items.

  order.getCustomer().getName()
     -> org.hibernate.LazyInitializationException:
        Could not initialize proxy [com.amigoscode.fetching.customer.Customer#2] - no session
  order.getItems().size()
     -> org.hibernate.LazyInitializationException:
        Cannot lazily initialize collection of role 'com.amigoscode.fetching.order.Order.items' with key '2' (no session)
```

Both messages end the same way: **no session**. A proxy needs its session to run its query. When the
transaction ended, the session was closed. The proxy still knows it is customer 2, and has nothing
left to load it with.

### Step 6: the same thing in the application

`./demo --endpoint order`:

```
GET /api/orders/1

1 request, 1 SQL statement

      1 x  select (4 columns) from orders o1_0 where o1_0.id=?

HTTP status:            500

RESULT: FAILED. 500 LazyInitializationException: Could not initialize proxy [com.amigoscode.fetching.customer.Customer#1] - no session
```

`OrderService.details` is not transactional. `orders.findById(id)` is a repository call: it opens a
transaction, loads the order, and closes the transaction (and the session) before it returns. Then
`OrderDetails.from(order)` runs, and its first line is `order.getCustomer().getName()`. No session.

Before Task 2 this request failed too, with the other message
(`Cannot lazily initialize collection of role '...Order.items'`): the customer was EAGER, so the
code got as far as the items, which were always lazy. Making the customer lazy did not introduce
the bug. It moved it one line up.

### Step 7: open-in-view

`./demo --endpoint order --open-in-view --sql`:

```
GET /api/orders/1
Shop: 200 orders, 200 customers, 401 order items, 20 products. open-in-view: ON.

1 request, 5 SQL statements

     1  select o1_0.id,o1_0.customer_id,o1_0.placed_at,o1_0.status from orders o1_0 where o1_0.id=?
     2  select c1_0.id,c1_0.city,c1_0.email,c1_0.name from customer c1_0 where c1_0.id=?
     3  select i1_0.order_id,i1_0.id,i1_0.product_id,i1_0.quantity from order_item i1_0 where i1_0.order_id=?
     4  select p1_0.id,p1_0.name,p1_0.price from product p1_0 where p1_0.id=?
     5  select p1_0.id,p1_0.name,p1_0.price from product p1_0 where p1_0.id=?

HTTP status:            200
```

The same broken code answers 200.

**What open-in-view is.** `spring.jpa.open-in-view=true` makes Spring open the Hibernate session
when the HTTP request arrives and close it only after the response has been written. The session
outlives every transaction in the request, so a proxy touched in the service, the controller or the
JSON serializer still loads. It is **on by default** in Spring Boot. If you do not set the
property, Boot logs this at startup:

```
[WARN] spring.jpa.open-in-view is enabled by default. Therefore, database queries may be performed during view rendering. Explicitly configure spring.jpa.open-in-view to disable this warning
```

This project sets it to `false` in `application.properties`. **Why it is not a fix:**

- The queries did not go away. Statements 2 to 5 still ran, one by one, now outside the service
  method and its transaction, where nobody expects SQL.
- It hides the next N+1. `./demo --open-in-view` still runs 201 statements for the list, and you
  never get the exception that tells you "this code reads data the query did not load".
- It is one switch for the whole application, so it hides every such place at once.

With open-in-view off, a `LazyInitializationException` is an early warning. Keep the warning and fix
the cause.

---

## Task 4: Fix the LazyInitializationException

**The idea:** read everything the response needs while the session is open. The session is open
for as long as the transaction is. So make the method that does the reading transactional.

### Before

```
Task 4: Fix the LazyInitializationException
  [FAIL] Details: orders 1 to 30 all answer 200, and each total is quantity x price added up over its items
           GET /api/orders/1 failed with org.hibernate.LazyInitializationException: Could not initialize proxy [com.amigoscode.fetching.customer.Customer#1] - no session
  [FAIL] Details: GET /api/orders/1 answers 200 with the customer's name and both items, not a LazyInitializationException
           ...
  [PASS] Details: spring.jpa.open-in-view is still false (already passing: keep it that way)
  1 of 3 pass
```

### The change

In `OrderService` (the import is already there):

```java
@Transactional(readOnly = true)
public OrderDetails details(long id) {
    Order order = orders.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
    return OrderDetails.from(order);
}
```

Why it works:

- The transaction now starts when `details` is called and ends when it returns. `findById` joins
  it instead of opening its own.
- `OrderDetails.from(order)` runs **inside** the method, so the session is still open when it
  touches the customer, the items and the products.
- The method returns an `OrderDetails` record: plain data. Nothing lazy leaves the service, so
  nothing can fail later in the controller or the serializer.

That last point is the rule to remember: **a service returns DTOs, not entities.** An entity that
leaves the transaction is full of placeholders that can no longer be filled.

### After

`./demo --endpoint order` prints `HTTP status: 200` and `RESULT: OK. 1 request, 5 SQL statements.`
`./check 4`: 3 of 3 pass.

---

## Task 5: Inspect the Transaction Boundary

### Step 1: the five statements

`./demo --endpoint order --sql` shows the same five statements as with open-in-view in Task 3:

| Statement | Line of Java |
|---|---|
| 1 `select ... from orders ... where o1_0.id=?` | `orders.findById(id)` |
| 2 `select ... from customer ... where c1_0.id=?` | `order.getCustomer().getName()` |
| 3 `select ... from order_item ... where i1_0.order_id=?` | `order.getItems().stream()` |
| 4, 5 `select ... from product ... where p1_0.id=?` | `item.getProduct().getName()`, once per item |

The difference is where they run: all inside `details`, inside one transaction.

### Step 2 to 5

- `./demo --endpoint order --id 2`: order 2 has three items, so 6 statements. One query for the
  items, then one per item for its product: a small N+1 again. Fine for one order. Task 9 removes
  it.
- `./demo --endpoint order --open-in-view`: still 5. With the method transactional, open-in-view
  changes nothing you can see. All it ever did was keep the session open after the transaction.
- The session opens when `details` is entered (Spring's transaction proxy does that before your
  first line) and closes when it returns. If the controller called `OrderDetails.from(order)`,
  that would be after the return: no session, and the exception is back.
- `readOnly = true` tells Spring and Hibernate that nothing will change. Hibernate skips the
  change detection it normally does at the end of the transaction. It does not change which
  queries run. Use it on every method that only reads.

---

## Task 6: Fix the N+1 With JOIN FETCH and With @EntityGraph

**The idea:** the list needs the customers, and Hibernate has to be told that before it runs the
query, so it can bring them back in the same statement with a join.

`./check 6` starts at 0 of 4: the `JOIN_FETCH` and `ENTITY_GRAPH` plans in `OrderService.list`
still call `findAll`.

### Step 1: JOIN FETCH

In `OrderRepository` (import `java.util.List`):

```java
@Query("select o from Order o join fetch o.customer order by o.id")
List<Order> findAllJoinFetchCustomer();
```

`join o.customer` alone would only join the table, for filtering or sorting. `join fetch` also
means: use the joined columns to fill `order.customer` with a real, loaded `Customer`.

In `OrderService.list`:

```java
case JOIN_FETCH -> summaries(orders.findAllJoinFetchCustomer());
```

`./demo --fetch join-fetch --sql`:

```
GET /api/orders?fetch=join-fetch

1 request, 1 SQL statement

     1  select o1_0.id,c1_0.id,c1_0.city,c1_0.email,c1_0.name,o1_0.placed_at,o1_0.status from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id

RESULT: OK. 1 request, 1 SQL statement.
```

201 statements became 1.

### Step 2: @EntityGraph

Same result, without writing JPQL. In `OrderRepository` (import
`org.springframework.data.jpa.repository.EntityGraph`):

```java
@EntityGraph(attributePaths = "customer")
List<Order> findAllByOrderById();
```

Spring Data builds the query from the method name: `findAllBy` (no condition) + `OrderById`. The
annotation adds "and load the `customer` attribute with it". In `OrderService.list`:

```java
case ENTITY_GRAPH -> summaries(orders.findAllByOrderById());
```

Do not put the annotation on `findAll` itself. The naive plan calls `findAll`, and it has to stay
naive. `./demo --fetch entity-graph --sql`:

```
1 request, 1 SQL statement

     1  select o1_0.id,c1_0.id,c1_0.city,c1_0.email,c1_0.name,o1_0.placed_at,o1_0.status from orders o1_0 left join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id
```

### Check

`./check 6`: 4 of 4 pass (two look at the repository declarations, two count 1 statement and compare
the JSON with the naive list). `./demo` (naive) must still print 201.

---

## Task 7: Fix the N+1 With a DTO Projection

**The idea:** the list shows five values per order. Ask the database for exactly those five and
build the `OrderSummary` straight from the row. No `Order`, no `Customer`, no proxy.

### The change

In `OrderRepository`:

```java
@Query("""
        select new com.amigoscode.fetching.order.OrderSummary(o.id, o.status, o.placedAt, c.name, c.city)
          from Order o
          join o.customer c
         order by o.id
        """)
List<OrderSummary> findAllSummaries();
```

`select new ...(...)` is a JPQL constructor expression: for every row, Hibernate calls that
constructor with the selected values, in the order of the record's components. It is a plain
`join`, not `join fetch`: there is no entity to fill.

In `OrderService.list` (no `summaries(...)`: the repository already returns the DTOs):

```java
case PROJECTION -> orders.findAllSummaries();
```

### After

`./demo --fetch projection --sql`:

```
     1  select o1_0.id,o1_0.status,o1_0.placed_at,c1_0.name,c1_0.city from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id

RESULT: OK. 1 request, 1 SQL statement.
```

`./check 7`: 2 of 2 pass.

---

## Task 8: Inspect the Three Fixes

### Step 1 and 2: the three statements side by side

```
join-fetch    select o1_0.id,c1_0.id,c1_0.city,c1_0.email,c1_0.name,o1_0.placed_at,o1_0.status
              from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id

entity-graph  select o1_0.id,c1_0.id,c1_0.city,c1_0.email,c1_0.name,o1_0.placed_at,o1_0.status
              from orders o1_0 left join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id

projection    select o1_0.id,o1_0.status,o1_0.placed_at,c1_0.name,c1_0.city
              from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id
```

| | Join | Columns |
|---|---|---|
| JOIN FETCH | `join` (inner) | 7: every column of both entities |
| @EntityGraph | `left join` | 7: every column of both entities |
| Projection | `join` (inner) | 5: what the list shows |

The two entity fixes select `c1_0.email` and the customer's id, which the list does not show. An
entity is always loaded whole. With two small tables that is two columns. With a 40-column table
it is most of the row.

### Step 3 to 6

- **An order without a customer.** `join fetch` is an inner join, because that is what you wrote,
  and it drops orders with no customer. The entity graph uses a left join and keeps them, with
  `customer = null`. If the association can be null and you want those rows, write
  `left join fetch`.
- **The mapping did not change.** `./inspect` still says `Order.customer  many-to-one  LAZY`. The
  fetch type in the mapping is the **default**: what happens when a query says nothing.
  `JOIN FETCH` and `@EntityGraph` override it **for one query**. That is why "everything LAZY in
  the mapping, fetch per query" works: each use case loads what it needs, and no other code path
  pays for it.
- **The list must also show the email.** JOIN FETCH and @EntityGraph: add the field to
  `OrderSummary` and to `OrderSummary.from`; the query already loads it. Projection: add it to
  `OrderSummary` **and** to the query. More typing, and the query never loads more than the
  screen shows.
- **Can you change what a projection returned?** No. `OrderSummary` is a record that Hibernate
  created and forgot. It is not an entity and not in the persistence context, so there is nothing
  to watch or save. Projections are for reading. To change an order, load the `Order` entity.

---

## Task 9: The Collection Trap: Paging, Two Bags, @BatchSize (mid-level)

So far the fetched association was a to-one: one customer per order, so the join returns one row per
order. A collection is different. An order with 3 items comes back as 3 rows.

### See it

`./demo --endpoint page --sql`:

```
GET /api/orders/page?page=0&size=20
Shop: 200 orders, 200 customers, 401 order items, 20 products. open-in-view: off.

[WARN] HHH90003004: firstResult/maxResults specified with collection fetch; applying in memory

1 request, 2 SQL statements

     1  select o1_0.id,c1_0.id,c1_0.city,c1_0.email,c1_0.name,i1_0.order_id,i1_0.id,p1_0.id,p1_0.name,p1_0.price,i1_0.quantity,o1_0.placed_at,o1_0.status from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id join order_item i1_0 on o1_0.id=i1_0.order_id join product p1_0 on p1_0.id=i1_0.product_id order by o1_0.id
     2  select count(o1_0.id) from orders o1_0

HTTP status:            200
Orders in the response: 20

RESULT: PAGED IN MEMORY. No statement has a limit. The database returned every order, and Hibernate cut out the 20 you asked for in Java.
```

Two statements and a correct response. It looks like the best result so far. Read statement 1 to the
end: there is **no limit**. You asked for 20 orders. The database sent all 200 orders with all 401
items, and Hibernate threw 180 orders away in memory.

Why? `findPage` says `join fetch o.items`, so the join returns one row per item. "The first 20
rows" would be about 10 orders, the last one maybe cut in half. The database cannot say "the first
20 orders" in a query whose rows are items. So Hibernate sends no limit, reads everything, counts
orders itself, and says so in the `[WARN]` line. With 200 orders nobody notices. With 2 million,
every request for page 0 loads the whole table into memory.

(You can make Hibernate refuse instead of warn:
`spring.jpa.properties.hibernate.query.fail_on_pagination_over_collection_fetch=true`. The request
then fails with `setFirstResult() or setMaxResults() specified with collection fetch join`. A good
setting to have on.)

### Step 1: take the collection out of the paged query

In `OrderRepository.findPage`:

```java
@Query(value = "select o from Order o join fetch o.customer",
        countQuery = "select count(o) from Order o")
Page<Order> findPage(Pageable pageable);
```

The customer stays: a to-one join does not multiply rows, so it is safe to page. `./demo --endpoint
page`:

```
1 request, 42 SQL statements

      1 x  select (7 columns) from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id fetch first ? rows only
      1 x  select count(o1_0.id) from orders o1_0
     20 x  select (4 columns) from order_item i1_0 where i1_0.order_id=?
     20 x  select (3 columns) from product p1_0 where p1_0.id=?
```

The first statement now ends in `fetch first ? rows only`: the database does the paging (on later
pages, `offset ? rows fetch first ? rows only`). But the items and products are lazy again, so the
N+1 is back: 20 selects for the items, 20 for the products.

### Step 2: load the collections in batches

In `Order.java`:

```java
@OneToMany(mappedBy = "order")
@BatchSize(size = 50)
private List<OrderItem> items = new ArrayList<>();
```

In `Product.java`, on the class:

```java
@Entity
@Table(name = "product")
@BatchSize(size = 50)
public class Product {
```

Import `org.hibernate.annotations.BatchSize` in both.

`@BatchSize` does not change *when* things are loaded. They are still lazy. It changes *how many* are
loaded at once: when the items of one order are needed, Hibernate takes the other orders in the
session whose items are not loaded yet, and loads up to 50 of them with the same statement. On the
class, it does the same for `Product` proxies.

### After

`./demo --endpoint page --sql`:

```
1 request, 4 SQL statements

     1  select o1_0.id,c1_0.id,c1_0.city,c1_0.email,c1_0.name,o1_0.placed_at,o1_0.status from orders o1_0 join customer c1_0 on c1_0.id=o1_0.customer_id order by o1_0.id fetch first ? rows only
     2  select count(o1_0.id) from orders o1_0
     3  select i1_0.order_id,i1_0.id,i1_0.product_id,i1_0.quantity from order_item i1_0 where i1_0.order_id = any (?)
     4  select p1_0.id,p1_0.name,p1_0.price from product p1_0 where p1_0.id = any (?)

RESULT: OK. 1 request, 4 SQL statements.
```

Four statements, whatever is on the page: the page of orders, the count, all their items, all their
products. And the database only reads 20 orders. Run `./check 9`, then `./check`: it should now
print 24 passes and no failures.

### Two bags

`./inspect --two-bags`:

```
5. TWO BAGS: fetch two List collections in one query

  select c from Customer c join fetch c.orders o join fetch o.items
     -> org.hibernate.loader.MultipleBagFetchException:
        cannot simultaneously fetch multiple bags: [com.amigoscode.fetching.order.Order.items, com.amigoscode.fetching.customer.Customer.orders]
```

A **bag** is Hibernate's name for a `List` with no order column: a collection that may hold
duplicates. Join two collections in one statement and the rows multiply: a customer with 10 orders
of 3 items each comes back as 30 rows, where 1 + 10 + 30 values would do. Hibernate cannot tell
from those rows which repeats are real and which come from the join, so it refuses. The answer is
the same as for paging: fetch at most one collection in a query, and load the others in batches.

---

## Task 10: Compare Everything as the Data Grows

### Step 1: what batch fetching sends

In the page output above, statements 3 and 4 end in `= any (?)`. The single parameter is an
**array**: the ids of all 20 orders on the page in statement 3 (from `@BatchSize` on `Order.items`),
and the ids of all the different products in statement 4 (from `@BatchSize` on `Product`). On other
databases the same thing is written `in (?, ?, ?, ...)`.

Step 2, two bags, is at the end of Task 9.

### Step 3: the list at three sizes

```bash
./demo --orders 2000 --fetch naive
./demo --orders 2000 --fetch join-fetch
./demo --orders 2000 --fetch projection
```

Numbers from one run on a busy laptop. Your times will differ, the shape will not.

| Orders | naive | join-fetch | projection |
|---|---|---|---|
| 200 | 201 statements, 676 ms | 1 statement, 47 ms | 1 statement, 17 ms |
| 2,000 | 2,001 statements, 3,224 ms | 1 statement, 43 ms | 1 statement, 39 ms |
| 20,000 | 20,001 statements, 19,540 ms | 1 statement, 252 ms | 1 statement, 200 ms |

The naive time grows in step with the number of statements. Each statement is a round trip: send,
wait, receive. Against a database on another machine every round trip costs more than it does here.
The single-statement fixes barely move.

### Step 4: batch fetching for the whole application

`./demo --batch-size 50`:

```
GET /api/orders?fetch=naive
Shop: 200 orders, 200 customers, 401 order items, 20 products. open-in-view: off. default_batch_fetch_size: 50.

1 request, 5 SQL statements

      1 x  select (4 columns) from orders o1_0 order by o1_0.id
      4 x  select (4 columns) from customer c1_0 where c1_0.id = any (?)

RESULT: BATCHED. 5 statements instead of one per row. The number still grows with the data, one more for every 50 rows.
```

The naive code, unchanged, with `spring.jpa.properties.hibernate.default_batch_fetch_size=50`: 201
statements became 5 (200 customers in batches of 50, plus the orders). `./demo --orders 2000
--batch-size 50` runs 41: 1 + 2000 / 50.

This is the cheapest improvement there is: one property, no code. Many teams set it as a safety net.
It is not the same as a join: it is still extra statements, and the count still grows with the
data.

| | Statements for N rows | You change |
|---|---|---|
| Naive | 1 + N | nothing |
| Batch fetching | 1 + N / size | one annotation or one property |
| JOIN FETCH / @EntityGraph | 1 | one query |
| Projection | 1 | one query and it returns DTOs |

### Step 5: one million orders

`./demo --orders 2000 --customers 50` runs 51 statements: 2000 orders, 50 different customers.

"You load 1M orders and each has a lazy customer. What happens?"

1. The query for the orders is **one statement**. No customer is loaded. Lazy means nothing happens
   yet.
2. But Hibernate now holds a million `Order` objects and a million proxies in the persistence
   context. Memory is the first problem, before any extra query.
3. If the code then touches each order's customer, Hibernate runs one select per **different**
   customer: up to a million round trips. Minutes, at best.
4. So: do not load a million entities. Page it or stream it. Select only the columns you need with a
   projection. Get the customer's columns in the same statement with a join.

### Step 6: which fix where

| Situation | Fix | Why |
|---|---|---|
| The order list | Projection | Read-only, five columns, nothing lazy left to go wrong |
| A screen that edits one order | Entities, with JOIN FETCH or an entity graph for what the screen shows | You need the entity so Hibernate can save the change |
| A page of orders with their items | Page query that fetches only to-one, `@BatchSize` for the collection | A collection fetch cannot be paged in the database |
| The status report | LAZY mapping (and better: `select status, count(*) ... group by status`) | It should never load a customer, or even an order |
| Everything else | `default_batch_fetch_size` as a safety net | Turns the N+1 you have not found yet into a handful of statements |

### How to say it in an interview

> "N+1 is when one query loads a list and then the code touches an association of each row that the
> query did not fetch, so Hibernate runs one more query per row. Making the association EAGER does
> not fix it: to-one associations are EAGER by default, and for a query Hibernate still loads them
> one by one, and now on every code path. So I map everything LAZY and fetch per use case. A lazy
> association is a proxy that knows the id and runs a select the first time it is used, and it needs
> an open session for that. That is why reading it after the transaction gives a
> LazyInitializationException. I fix that by mapping to a DTO inside the transactional service
> method, not by turning on open-in-view, which only keeps the session open and hides the queries.
> For the N+1 itself I fetch in the same statement: JOIN FETCH or an entity graph when I need
> entities, a DTO projection for read-only lists. For collections with pagination I do not join
> fetch, because Hibernate would page in memory. I fetch the to-one side in the paged query and
> batch the collections with @BatchSize. And I prove it by counting statements in a test."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
