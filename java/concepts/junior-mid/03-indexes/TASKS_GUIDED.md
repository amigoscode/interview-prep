# Guided Tasks — Indexes

The same ten tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to run,
the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

All output below was copied from real runs. **Timings differ on every machine and on every run.**
The scan type, the row counts and the `RESULT` line should match. Page counts and sizes can be off
by a few. Long plans are shortened with `...`.

**Before you start**

```bash
cd start
docker compose up -d
```

**Two things to know about the tools**

- You add an index by adding a `CREATE INDEX` line to `src/main/resources/indexes.sql`. The next
  `./demo` or `./check` sees that the file changed and rebuilds the indexes. You will see
  `indexes.sql changed: rebuilding 3 indexes...` when that happens.
- The demo switches parallel query off, so a sequential scan is one plain `Seq Scan` line. In
  production the same plan often shows as `Gather` over `Parallel Seq Scan`: the same thing done
  by several workers.

---

## Task 1: See the Sequential Scan

No code in this task. You are collecting evidence.

### Run it

Run `./demo`. The very first run prints
`Seeding 1,000,000 orders for 100,000 customers (first run only)...`, which takes up to a minute.

```
Query: track     GET /api/orders/track/{trackingNumber}
Find one order by its tracking number.

    SELECT id, customer_id, status, total_cents, created_at
      FROM orders
     WHERE tracking_number = ?
    -- ? = 'TRKF63F4FBC9F8C'

Table orders: 1,000,000 rows, 80.5 MB.
...
EXPLAIN ANALYZE
    Seq Scan on orders  (cost=0.00..22810.00 rows=1 width=37) (actual time=148.260..165.245 rows=1 loops=1)
      Filter: (tracking_number = 'TRKF63F4FBC9F8C'::text)
      Rows Removed by Filter: 999999
    ...

How the rows were found:    Seq Scan on orders
Rows returned:              1
Rows read:                  1,000,000
Rows read and thrown away:  999,999
Pages read (8 kB each):     10,310
Time in the database:       165.264 ms

RESULT: SEQ SCAN. Postgres read 1,000,000 rows to return 1.
```

One row was wanted. One million were read.

### How to read EXPLAIN ANALYZE

`EXPLAIN` asks Postgres for its plan. `EXPLAIN ANALYZE` also **runs** the query and reports what
really happened. Take the first line apart:

| Part | Meaning |
|---|---|
| `Seq Scan on orders` | How the rows are found. A sequential scan reads the table from the first page to the last |
| `cost=0.00..22810.00` | The planner's **estimate**, in its own units (not milliseconds). First number: cost before the first row comes out. Second: cost to finish |
| `rows=1` (first bracket) | How many rows the planner **expected** |
| `actual time=148.260..165.245` | Real milliseconds: until the first row, and until the last |
| `rows=1` (second bracket) | How many rows really came out |
| `Filter: (tracking_number = ...)` | A condition tested on every row **after** reading it |
| `Rows Removed by Filter: 999999` | Rows that were read, tested and thrown away |

The line to look for is `Rows Removed by Filter`. A big number there means the database did a lot
of work for nothing.

### Pages

`./demo --buffers` adds one line under the plan:

```
      Buffers: shared hit=10310
```

Postgres stores a table in pages of 8 kB. It touched 10,310 pages: 10,310 x 8 kB = 80.5 MB, the
whole table. (`hit` means the page was already in memory. `read` would mean it came from disk,
which is much slower.) Pages are a better measure than milliseconds: time changes with the machine
and the load, the number of pages does not.

### What the database has

`./inspect`:

```
TABLES (rows = the planner's estimate, refreshed by ANALYZE)
  table      rows       table_size  all_indexes_size  indexes  pages_all_visible
  orders     1,000,000  81 MB       52 MB             2        10310 of 10310
  ...
INDEXES (scans = how many times a query used the index since it was built)
  table      index                        columns                    size     scans    kind
  orders     orders_pkey                  (id)                       21 MB    17       primary key
  orders     idx_orders_created_customer  (created_at, customer_id)  30 MB    0
  customers  customers_pkey               (id)                       2208 kB  2000000  primary key
  customers  idx_customers_email          (email)                    3992 kB  0
```

Nothing on `tracking_number`. So Postgres has exactly one way to find a tracking number: look at
every row. (Your `scans` numbers will differ. `customers_pkey` is high because seeding the orders
checked the foreign key once per order.)

### What just happened

The query in `ShopQueries.trackOrder` is fine. The table is a heap: rows are stored in the order
they arrived, not sorted by tracking number, so without an index the database checks them all. The
work grows with the table, which is why it gets slower every month, and why nobody noticed in
development: with a thousand rows, a sequential scan takes a fraction of a millisecond.

`./check 1` passes on purpose (1 of 1): it pins the problem down. (The tests use a database of
200,000 orders, started by Testcontainers. The demo uses one million.)

---

## Task 2: Fix It With a B-tree Index

**The idea:** give the database a sorted copy of the tracking numbers, each with a pointer to its
row. In a sorted structure you can search instead of scan.

### The change

`./check 2` starts at 0 of 2 (`plan still has a Seq Scan`). Add one line to
`src/main/resources/indexes.sql`:

```sql
CREATE INDEX idx_orders_tracking_number ON orders (tracking_number);
```

`CREATE INDEX` makes a B-tree unless you ask for something else. The name is yours to choose;
`idx_<table>_<columns>` is a common convention.

### After

`./demo`:

```
indexes.sql changed: rebuilding 3 indexes...
Indexes ready in 3.2 s.
...
EXPLAIN ANALYZE
    Index Scan using idx_orders_tracking_number on orders  (cost=0.42..8.44 rows=1 width=37) (actual time=0.029..0.031 rows=1 loops=1)
      Index Cond: (tracking_number = 'TRKF63F4FBC9F8C'::text)
...
Rows read:                  1
Pages read (8 kB each):     4
Time in the database:       0.058 ms

RESULT: OK. Index Scan using idx_orders_tracking_number on orders. Postgres read 1 row to return 1.
```

`Seq Scan` became `Index Scan`. One row read instead of a million. 4 pages instead of 10,310.
`./check 2`: 2 of 2 pass.

---

## Task 3: Inspect the B-tree Index

### Step 1 and 2: 4 pages, and Index Cond

`./demo --buffers` shows `Buffers: shared hit=4`. A B-tree is a sorted tree of pages:

```
                    [ root page ]                 "TRKA... go left, TRKM... go right"
                   /             \
        [ inner page ]      [ inner page ]        narrower ranges
         /    |    \          /    |    \
     [leaf] [leaf] [leaf] [leaf] [leaf] [leaf]    sorted values, each with the location of its row
```

To find one value Postgres reads the root, one inner page and one leaf: 3 pages. The leaf says
where the row is in the table. Reading that table page is the 4th. That is the whole lookup.

`Filter` and `Index Cond` look alike and are opposites:

- `Filter`: read the row first, then test it. Rows that fail were read for nothing.
- `Index Cond`: the condition is answered by walking the tree. Rows that do not match are never
  touched.

### Step 3: what the planner compares

`./demo --no-indexes --buffers` hides every index except the primary keys for this run, and the
plan is the Task 1 `Seq Scan` again. Compare the first lines of the two plans:

| Plan | Estimated cost | Pages |
|---|---|---|
| Seq Scan | 22810.00 | 10,310 |
| Index Scan | 8.44 | 4 |

For every query the planner estimates a cost for each way it could run it, and picks the cheapest.
It does not "prefer indexes". It prefers the lowest number. Here the index wins by a factor of
2,700. In Task 10 you will see a case where the index loses. (`--no-indexes` drops the indexes
inside a transaction and rolls it back: in Postgres even `DROP INDEX` can be rolled back.)

### Step 4 and 5: what it costs, and scans

In `./inspect`, `idx_orders_tracking_number` is 30 MB, for an 81 MB table, and
`all_indexes_size` for `orders` is now 82 MB: three indexes are already bigger than the table. An index is a second copy of the column, kept sorted. You pay in
disk, in memory, and on every write (Task 10).

`scans` goes up each time a query uses the index: an index with `scans = 0` after a month of real
traffic costs writes and disk and gives nothing back. (Here the counters restart whenever
`indexes.sql` changes.)

### Step 6: 100 times more rows

About 5 pages instead of 4. Each page of the tree points to hundreds of pages below it, so one more
level multiplies the capacity by hundreds. The depth grows with the logarithm of the row count. A
sequential scan would read 100 times more pages. That difference is the whole point of an index.

Because a B-tree is sorted, it serves `=`, `<`, `>`, `BETWEEN`, `ORDER BY` and `LIKE 'abc%'` (with a
footnote, see Task 7). It cannot serve `LIKE '%abc'`.

---

## Task 4: Fix It With a Composite Index

**The idea:** when a query filters on one column and sorts on another, one index on both columns
can do both jobs. But only if the columns are in the right order.

### Before

`./demo --query latest-orders`:

```
    SELECT id, status, total_cents, created_at
      FROM orders
     WHERE customer_id = ?
     ORDER BY created_at DESC
     LIMIT 5
    -- ? = 4242 (Long)
...
    Limit  (cost=0.42..11456.35 rows=5 width=29) (actual time=0.407..7.845 rows=5 loops=1)
      ->  Index Scan Backward using idx_orders_created_customer on orders  (cost=0.42..22912.27 rows=10 width=29) (actual time=0.406..7.842 rows=5 loops=1)
            Index Cond: (customer_id = '4242'::bigint)
...
Rows read:                  5
Rows read and thrown away:  0
Pages read (8 kB each):     1,607

RESULT: INDEX USED, BUT WALKED FROM THE END, NOT SEARCHED. Postgres read 1,607 pages to find 5 rows.
```

This one is sneaky. It says `Index Scan` and `Index Cond`, and it read 5 rows to return 5. It looks
healthy. The giveaway is **1,607 pages for 5 rows**. Task 2 needed 4. (A plan is read from the
inside out: the indented `Index Scan` runs first and feeds the `Limit` above it.)

`idx_orders_created_customer` is sorted by `created_at` first, so customer 4242's orders are
scattered across the whole index, one in January, one in March. Postgres cannot jump to "customer
4242". It starts at the newest end and walks backward through every entry, checking each one: is
this customer 4242? No. No. No. It stops when it has found 5. Customer 4242 has 10 orders in two
years, so it walks about half the index.

### The change

Add to `indexes.sql` (and keep `idx_orders_created_customer`: Task 6 needs it):

```sql
CREATE INDEX idx_orders_customer_created ON orders (customer_id, created_at);
```

### After

`./demo --query latest-orders`:

```
      ->  Index Scan Backward using idx_orders_customer_created on orders  (cost=0.42..44.60 rows=10 width=29) (actual time=0.068..0.075 rows=5 loops=1)
...
Pages read (8 kB each):     8
```

8 pages instead of 1,607. The same two columns, in the other order. `./check 4`: 3 of 3 pass.

---

## Task 5: Inspect the Composite Index

### Step 1: Backward, and no Sort

`(customer_id, created_at)` is sorted by customer, and **within one customer** by date. So all of
customer 4242's entries sit next to each other, oldest to newest. Postgres jumps to the end of that
group and reads backward: newest first, which is exactly `ORDER BY created_at DESC`. It stops after
5. No `Sort` step: the index already has the rows in order. (You do not need `created_at DESC` in
the index: a B-tree can be read in both directions.)

### Step 2 and 3: the phone book

A phone book is an index on `(last_name, first_name)`. You can look up everyone called Smith, or
Anna Smith. You cannot look up everyone called Anna: Annas are on every page.

| Query | Index `(customer_id, created_at)` | Index `(created_at, customer_id)` |
|---|---|---|
| `customer_id = ?` | search | read everything |
| `customer_id = ? ORDER BY created_at` | search, already sorted | read everything |
| `created_at >= ? AND created_at < ?` | read everything | search |

This is the **leftmost-prefix rule**: an index on `(a, b)` can be searched by `a`, or by `a` and
`b`. It cannot be searched by `b` alone.

Both plans showed `Index Cond: (customer_id = ...)`. In the old index that condition was on the
second column, so Postgres could only check it entry by entry while walking. In the new one it is
on the first column, so Postgres descends the tree straight to it. Same text in the plan, very
different work. Look at the pages.

### Step 4: one column of two

`./demo --query spend --customer 4242`:

```
      ->  Bitmap Heap Scan on orders  (cost=4.50..43.69 rows=10 width=4) (actual time=0.035..0.054 rows=10 loops=1)
            ...
            ->  Bitmap Index Scan on idx_orders_customer_created  (cost=0.00..4.50 rows=10 width=0) (actual time=0.028..0.029 rows=10 loops=1)
                  Index Cond: (customer_id = '4242'::bigint)
```

The query filters on `customer_id` only, and it uses the composite index: `customer_id` is its
leftmost column. You do not need a separate index on `(customer_id)`. Before Task 4 it was a `Seq
Scan` reading 1,000,000 rows: the only index containing `customer_id` had it in second place.

(A `Bitmap Index Scan` plus `Bitmap Heap Scan` is an index scan in two steps: collect the locations
of all matching rows, then fetch them from the table in physical order. The `RESULT` line
complains that the table is still visited: Task 8.)

### Step 5: the other index

`./demo --query daily-sales` filters on `created_at` only, so the index that could serve it is
`idx_orders_created_customer`, the one that was useless for Task 4. An index fits some queries and
not others. (It is still a Seq Scan, for a different reason. Next task.)

### Step 6: why customer 1 was fast with the wrong index

Before Task 4, `./demo --query latest-orders --customer 1` walked the same
`Index Scan Backward using idx_orders_created_customer` and read 27 pages, against 1,607 for
customer 4242. Customer 1 is a big account with 1,000 orders, one in
every thousand. Walking backward from the newest order, Postgres meets 5 of theirs almost at once.
Customer 4242's fifth-newest order is a year back.

This is how these problems hide: a developer tests with a big, active customer, and the page is
fast. For most customers it is not.

### Step 7: an index on (customer_id) alone

It would find the customer's rows by searching, so it is far better than the walk. But the rows
come out in no useful order, so the plan gets a `Sort` step: fetch **all** the customer's orders,
sort them, keep 5. Fine for 10 orders, wasteful for 100,000. With `created_at` as the second
column, Postgres reads 5 entries and stops. Column order: equality columns first, then the range
or sort column.

---

## Task 6: Fix the Index That Exists but Is Skipped

**The idea:** an index stores the values of a column. If the query compares something else, such as
a function of the column, the index has nothing to offer.

### Before: login by email

`./demo --query email`:

```
     WHERE lower(email) = lower(?)
    -- ? = 'CUSTOMER4242@SHOP.TEST'
...
    idx_customers_email            (email)

EXPLAIN ANALYZE
    Seq Scan on customers  (cost=0.00..2435.00 rows=500 width=45) (actual time=1.445..30.608 rows=1 loops=1)
      Filter: (lower(email) = 'customer4242@shop.test'::text)
      Rows Removed by Filter: 99999

RESULT: SEQ SCAN. Postgres read 100,000 rows to return 1.
```

There is an index on `email`, listed right there, and Postgres does not use it. The `Filter`
compares `lower(email)`. The index is sorted by `email`, where `Customer4242@Shop.test` and
`customer4242@shop.test` are far apart, so it cannot tell where the lowercase version would be.
Postgres has to compute `lower(email)` for every row.

### The change, part 1: index the expression

You cannot remove `lower()` from the query: emails are stored the way people typed them. So make an
index that stores exactly what the query compares. Add to `indexes.sql`:

```sql
CREATE INDEX idx_customers_email_lower ON customers (lower(email));
```

This is an **expression index**. Postgres computes `lower(email)` once per row, when the row is
written, and keeps those values sorted. `./demo --query email`:

```
    Index Scan using idx_customers_email_lower on customers  (cost=0.42..8.44 rows=1 width=45) (actual time=0.114..0.115 rows=1 loops=1)
      Index Cond: (lower(email) = 'customer4242@shop.test'::text)
```

The query did not change. The expression in the query must match the expression in the index.

### Before: the daily sales report

`./demo --query daily-sales`:

```
     WHERE date(created_at) = ?
    -- ? = '2025-06-15'

EXPLAIN ANALYZE
    ...
      ->  Seq Scan on orders  (cost=0.00..25310.00 rows=5000 width=4) (actual time=54.578..78.247 rows=1370 loops=1)
            Filter: (date(created_at) = '2025-06-15'::date)
            Rows Removed by Filter: 998630

RESULT: SEQ SCAN. Postgres read 1,000,000 rows to return 1.
```

Same disease. `idx_orders_created_customer` starts with `created_at`, but the query asks about
`date(created_at)`.

### The change, part 2: rewrite the query

You could add another expression index. But a better fix costs nothing: ask the same question
without touching the column. "On 15 June" means "from 15 June 00:00, up to but not including 16 June
00:00". In `ShopQueries.dailySales`:

```java
public static Query dailySales(LocalDate day) {
    return new Query("""
            SELECT count(*) AS orders, coalesce(sum(total_cents), 0) AS revenue_cents
              FROM orders
             WHERE created_at >= ?
               AND created_at < ?
            """, day.atStartOfDay(), day.plusDays(1).atStartOfDay());
}
```

The column now stands alone on the left of each comparison. The work moved to the parameters,
where it is done once in Java and not once per row.

Use `>=` and `<`, a **half-open range**. `BETWEEN '2025-06-15 00:00:00' AND '2025-06-15 23:59:59'`
loses an order placed at 23:59:59.5, and `BETWEEN` two midnights counts an order placed exactly at
midnight in two days. `./demo --query daily-sales`:

```
    -- ? = '2025-06-15T00:00', '2025-06-16T00:00'
...
      ->  Index Scan using idx_orders_created_customer on orders  (cost=0.42..2351.47 rows=1396 width=4) (actual time=0.116..0.270 rows=1370 loops=1)
            Index Cond: ((created_at >= '2025-06-15 00:00:00'::timestamp without time zone) AND (created_at < '2025-06-16 00:00:00'::timestamp without time zone))
...
Rows read:                  1,370
Pages read (8 kB each):     25

RESULT: OK. Index Scan using idx_orders_created_customer on orders. Postgres read 1,370 rows to return 1.
```

1,370 rows read, the number of orders that day, and 25 pages. No new index: the old one was good
enough all along. This is a range scan: the tree is searched for the first midnight, then the
leaves are read in order until the second.

`./check 6`: 4 of 4 pass. The two `Rewrite` tests that look at the SQL text and the bound values
are unit tests, with no database.

---

## Task 7: Inspect More Ways to Lose an Index

### Step 1: two fixes, when to use which

- **Rewrite the predicate** when you can express the same condition with the bare column. It is
  free: no new index to store and maintain. Dates and ranges are the usual case.
- **Expression index** when the function is the point, as with case-insensitive matching.
  It costs one more index. (A third option for emails: store them lowercased, and index the
  plain column.)

### Step 2: LIKE with a leading wildcard

`./demo --query like`:

```
    Seq Scan on orders  (cost=0.00..22810.00 rows=100 width=24) (actual time=1.573..216.098 rows=232 loops=1)
      Filter: (tracking_number ~~ '%ABC'::text)
...
RESULT: SEQ SCAN. Postgres read 1,000,000 rows to return 232.
```

(`~~` is how Postgres writes `LIKE` internally.) The index from Task 2 is useless here. Phone book
again: find everyone whose name **ends** in "son". The book is sorted from the first letter, so the
last letters tell you nothing about where to look. For "contains" or "ends with" you need another
kind of index: a GIN index with the `pg_trgm` extension, or a full-text search index.

### Step 3: LIKE with a prefix

`./demo --query like --pattern 'TRKF63F%'` is a `Seq Scan` too, with
`Filter: (tracking_number ~~ 'TRKF63F%'::text)`: 1,000,000 rows read to return 17.

Most people expect an index scan here, and in principle a B-tree can serve a prefix: "everyone
whose name starts with Smi" is one stretch of the phone book. It is a Seq Scan because this
database sorts text by language rules (`en_US.utf8`), and under those rules "starts with" does not
map cleanly to one stretch of the index. A prefix `LIKE` can use a B-tree only with the `C`
collation, or with an index built for pattern matching:

```sql
CREATE INDEX ... ON orders (tracking_number text_pattern_ops);
```

You do not need to remember the syntax. Remember the lesson: do not assume. Run `EXPLAIN`.

### Step 4 and 5: the wrong parameter type

`./demo --query numeric-id`:

```
     WHERE customer_id = ?
    -- ? = 1 (BigDecimal)
...
      ->  Seq Scan on orders  (cost=0.00..25310.00 rows=5000 width=4) (actual time=0.097..96.551 rows=1000 loops=1)
            Filter: ((customer_id)::numeric = '1'::numeric)
            Rows Removed by Filter: 999000
```

The SQL is `customer_id = ?`, with nothing around the column. But the value was bound as a
`BigDecimal`, which Postgres receives as `numeric`. The column is `bigint`. To compare them Postgres
converts the **column**: `(customer_id)::numeric`. That is a function on the column again, written
by the database this time.

The same query with a `long`, `./demo --query spend`, is a `Bitmap Index Scan on
idx_orders_customer_created` with `Index Cond: (customer_id = '1'::bigint)`: 1,000 rows through the
index instead of 1,000,000 through the table. The classic version of this bug: an id stored as
`varchar` and queried with a number, or the other way round. Make the Java type match the column
type.

### Step 6: the list

An index exists and is not used when:

1. The column is inside a function or a cast: `lower(email)`, `date(created_at)`.
2. The parameter has a different type, so the database casts the column.
3. `LIKE` starts with a wildcard.
4. The column is not the leftmost column of the index (Task 5).
5. The condition matches too many rows, so a Seq Scan is cheaper (Task 10).
6. The statistics are out of date and the planner misjudges how many rows match (Task 10).

---

## Task 8: Fix It With a Partial Index and a Covering Index

### Before: the pending queue

`./demo --query pending`:

```
    SELECT id, customer_id, total_cents, created_at
      FROM orders
     WHERE status = 'PENDING'
     ORDER BY created_at
     LIMIT 50

EXPLAIN ANALYZE
    Limit  ...
      ->  Index Scan using idx_orders_created_customer on orders  (cost=0.42..56735.99 rows=3900 width=28) (actual time=258.983..258.991 rows=50 loops=1)
            Filter: (status = 'PENDING'::text)
            Rows Removed by Filter: 996000
...
Rows read:                  996,050
Pages read (8 kB each):     14,088

RESULT: INDEX USED, BUT WASTEFUL. Postgres read 996,050 rows and threw away 996,000 to return 50.
```

The slowest query of the project uses an index, and reads **more** pages than a sequential scan
(14,088 against 10,310). The planner's reasoning: "The query wants rows in `created_at` order, and I have an index in that
order. About 0.4% of orders are PENDING, so walking from the oldest order I should find 50 after
about 12,500 rows." It assumed pending orders are spread evenly over time. They are not: only the
newest orders are pending. So it walked through 996,000 old, delivered orders, fetching each one
from the table to look at its status. The planner knows how common each status is. It does not know
that status and date are related.

### The change, part 1: a partial index

Add to `indexes.sql`:

```sql
CREATE INDEX idx_orders_pending ON orders (created_at) WHERE status = 'PENDING';
```

A **partial index** only contains the rows that match its `WHERE` clause: the 4,000 pending orders,
sorted by `created_at`. `./demo --query pending`:

```
    Limit  (cost=0.28..2.21 rows=50 width=28) (actual time=0.092..0.108 rows=50 loops=1)
      ->  Index Scan using idx_orders_pending on orders  (cost=0.28..160.79 rows=4167 width=28) (actual time=0.090..0.101 rows=50 loops=1)
...
RESULT: OK. Index Scan using idx_orders_pending on orders. Postgres read 50 rows to return 50.
```

3 pages instead of 14,088.

### Before: what a customer spent

`./demo --query spend`:

```
    SELECT count(*) AS orders, coalesce(sum(total_cents), 0) AS spent_cents
      FROM orders
     WHERE customer_id = ?
...
      ->  Bitmap Heap Scan on orders  (cost=28.69..3146.62 rows=1067 width=4) (actual time=0.732..2.612 rows=1000 loops=1)
            Heap Blocks: exact=1000
            ->  Bitmap Index Scan on idx_orders_customer_created  (cost=0.00..28.43 rows=1067 width=0) (actual time=0.380..0.381 rows=1000 loops=1)
...
Pages read (8 kB each):     1,006

RESULT: INDEX USED, BUT THE TABLE IS STILL VISITED. 1,000 rows were fetched from the table to add up one column.
```

Not broken, just doing more than it has to. The index finds customer 1's 1,000 orders in 6 pages.
Then, for each one, Postgres goes to the table to read `total_cents`: `Heap Blocks: exact=1000`. The
orders of one customer are spread all over the table, so that is 1,000 different pages. ("Heap" is
Postgres's word for the table itself.)

### The change, part 2: a covering index

If `total_cents` were in the index, there would be no reason to visit the table. **Change** the
Task 4 line in `indexes.sql`:

```sql
CREATE INDEX idx_orders_customer_created ON orders (customer_id, created_at) INCLUDE (total_cents);
```

`INCLUDE` stores extra columns in the leaves of the index. They are not part of the sort order, so
they cannot be searched; they are carried along. An index that has every column a query needs is a
**covering index** for that query. `./demo --query spend`:

```
      ->  Index Only Scan using idx_orders_customer_created on orders  (cost=0.42..45.42 rows=1200 width=4) (actual time=0.079..0.197 rows=1000 loops=1)
            Heap Fetches: 0
...
RESULT: OK. Index Only Scan using idx_orders_customer_created on orders. The table was not visited at all.
```

`Index Only Scan`, `Heap Fetches: 0`, and 8 pages instead of 1,006.

**Why change the index and not add one?** A second index,
`CREATE INDEX ... ON orders (customer_id) INCLUDE (total_cents)`, also passes the tests. But then
two indexes start with `customer_id`, both written on every insert, when one can do both jobs.
Before adding an index, look for an existing one you can extend. Task 4 still works, because the
sort order did not change: `./demo --query latest-orders` still prints `RESULT: OK`.

`./check 8`: 5 of 5 pass. `./check` should now print 25 passes and no failures.

---

## Task 9: Inspect the Partial and the Covering Index

### Step 1: sizes

In `./inspect`, `idx_orders_pending  (created_at) WHERE (status = 'PENDING')` is **104 kB**, kind
`partial`. Every other index on `orders` is between 21 and 39 MB, about 300 times bigger: it holds
4,000 entries instead of 1,000,000. And it stays that size. When the shop
has 100 million delivered orders, there are still only a few thousand pending ones. An order enters
the index when it is placed and leaves it when its status changes.

### Step 2 and 3: where did the conditions go, and when is it used

The pending plan was two lines: `Limit` over `Index Scan using idx_orders_pending`. No `Filter`, no
`Index Cond`, no `Sort`. `status = 'PENDING'` is not checked, because every entry is pending by
definition, and `ORDER BY created_at` is not sorted, because the index is in that order. The index
is the answer to the query, already prepared.

A partial index is used only when the query's `WHERE` implies the index's `WHERE`. A query for
`status = 'DELIVERED'` cannot use it. That is the price: it serves one kind of question. Use one
when queries always ask for the same small, hot subset: unprocessed jobs, pending orders, unread
notifications, rows where `deleted_at IS NULL`.

### Step 4 and 5: covering

1,006 pages became 8. The 1,000 that disappeared were the table visits. Everything the query needs
(`customer_id` to find the rows, `total_cents` to add up) is in the index leaves, packed next to
each other. The price: the index grew from 30 MB to 39 MB.

### Step 6: the visibility map

`./demo --query spend --after-update`:

```
--after-update: 1,000 orders of customer 1 were just updated (to the same values). No VACUUM has run since.

EXPLAIN ANALYZE, right after the update
      ->  Index Only Scan using idx_orders_customer_created on orders  ...
            Heap Fetches: 1000
...
EXPLAIN ANALYZE, after VACUUM
      ->  Index Only Scan using idx_orders_customer_created on orders  ...
            Heap Fetches: 0
```

Still called `Index Only Scan`, and it went to the table 1,000 times. Why?

When a row is updated, Postgres writes a new version and keeps the old one for transactions that
must still see it. Which version a transaction may see is recorded **in the table, not in the
index**, so an index entry alone cannot say "this row is valid for you". To avoid checking the table
every time, Postgres keeps a **visibility map**: one bit per table page meaning "every row on this
page is visible to everyone". If the bit is set, the table is skipped. If the page changed
recently, Postgres must fetch the row to check: a heap fetch. **VACUUM** (normally autovacuum) sets
the bits again; `pages_all_visible` in `./inspect` is the visibility map. So an index-only scan is
only "index only" on pages that have not changed since the last VACUUM.

### Step 7: latest-orders is not index-only

It selects `id` and `status`, which are not in the index, so it must visit the table for each of
the 5 rows. You could `INCLUDE` them too. For 5 rows it is not worth it: every included column
makes the index bigger and every insert slower. This is also why `SELECT *` rules out an
index-only scan: no index contains every column. Select the columns you need.

---

## Task 10: The Cost — Why Not Index Everything?

### Step 1 and 2: what an index costs on a write

`./demo --write-cost`:

```
Write cost: the same 200,000 orders are inserted into two empty copies of the orders table.
One copy has no index. The other has these six:
    ...
                               no index      6 indexes
  Time to insert                 823 ms       8,144 ms
  Size of the rows              16.1 MB        16.1 MB
  Size of the indexes            0.0 MB        31.4 MB

RESULT: SIX INDEXES MADE THE SAME INSERT 9.9x SLOWER and added 31.4 MB of indexes to 16.1 MB of rows.
```

The same rows, about ten times slower to insert, and the indexes take twice the space of the data.
(Your times and ratio will differ: we have seen anything from 5x to over 20x. The sizes will
match.) Inserting into a table means appending to a page. Inserting into a B-tree means finding
the right leaf, in sorted order, and sometimes splitting a full page in two. Six indexes, six
times. So does every `UPDATE` of an indexed column.

`./demo --write-cost --rows 1000000` does not get better with size: 3,137 ms against 30,649 ms, and
183.1 MB of indexes for 80.5 MB of rows.

### Step 3: an index the planner refuses to use

`./demo --query by-status --status DELIVERED`:

```
For this run only, the table also has: CREATE INDEX idx_tmp_orders_status ON orders (status)

EXPLAIN ANALYZE
    ...
      ->  Seq Scan on orders  (cost=0.00..22820.00 rows=933933 width=4) (actual time=0.462..222.040 rows=931000 loops=1)
            Filter: (status = 'DELIVERED'::text)

RESULT: SEQ SCAN, AND THAT IS THE RIGHT PLAN. status = 'DELIVERED' matches 931,000 of 1,000,000 rows (93.1%).
        Reading the whole table once is cheaper than visiting that many rows through the index.
```

There is an index on exactly the column in the `WHERE` clause, and Postgres is right to ignore it.
An index scan means: find an entry, jump to the table page, find the next entry, jump again. For
931,000 rows that is 931,000 jumps. Reading the table straight through, 10,320 pages in order, is
far cheaper. An index helps you **skip** rows. If a condition skips almost nothing, the index has
nothing to give. How much a condition narrows things down is its **selectivity**.

### Step 4 and 5: the tipping point

Repeat with `--status CANCELLED`, `--status SHIPPED` and `--status PENDING`:

| Status | Share of rows | Plan | Pages read |
|---|---|---|---|
| DELIVERED | 93.1% | Seq Scan | 10,320 |
| CANCELLED | 4.9% | Index Scan using idx_tmp_orders_status | 10,158 |
| SHIPPED | 1.6% | Index Scan using idx_tmp_orders_status | 183 |
| PENDING | 0.4% | Index Scan using idx_orders_pending | 61 |

Somewhere between 5% and 93% the planner switches. There is no fixed number: it depends on the size
of the rows and on how the matching rows are spread over the table. Look at `CANCELLED`. The index was used, and the query still read 10,158 pages, nearly the whole
table. Every 20th order is cancelled, and a page holds about 97 orders, so **every page** contains
a few cancelled ones. `SHIPPED` matches a third as many rows and needed 55 times fewer pages,
because shipped orders are all recent and sit together at the end of the table.

So "few distinct values" is not quite the rule. What matters is how many rows match and how many
pages they are on. A status, a boolean or a gender column is usually a bad candidate for a plain
index. If one rare value is the interesting one, that is a job for a partial index (Task 8):
`PENDING` used yours.

### Step 6: unused indexes

Run each query once (`./demo --query track`, `latest-orders`, `email`, `daily-sales`, `pending`,
`spend`), then `./inspect`:

```
  ...
  orders     idx_orders_tracking_number   (tracking_number)                                30 MB    3
  ...
  customers  idx_customers_email          (email)                                          3992 kB  0
  customers  idx_customers_email_lower    (lower(email))                                   3992 kB  3        expression
```

`idx_customers_email` has 0 scans. No query in the shop compares the bare `email` column: login
compares `lower(email)`. Someone added that index thinking it would help, it never did, and every
new customer has paid for it since. Delete its line from `indexes.sql` and run `./check`: 25 of 25,
nothing breaks. Now delete `idx_orders_created_customer` instead: `./check 6` drops to 3 of 4,
because the daily sales report is a Seq Scan again. Put it back. In production you do the same with
`pg_stat_user_indexes` over weeks of real traffic, on the replicas too: they count separately.

### Step 7: where the planner's numbers come from

The last block of `./inspect`:

```
WHAT THE PLANNER KNOWS ABOUT orders.status (from pg_stats, a sample taken by ANALYZE)
  status     share_of_rows  estimated_rows
  ---------  -------------  --------------
  DELIVERED  93.4%          933,933
  CANCELLED  4.7%           46,667
  SHIPPED    1.5%           15,233
  PENDING    0.4%           4,167
```

`ANALYZE` reads a sample of the table and stores, per column, the most common values and how often
they occur. The planner uses that to guess how many rows a condition matches, and from that the
cost of each plan. The numbers are estimates (the real share of `DELIVERED` is 93.1%). If the
statistics are stale, for example right after a big import, the planner works from a picture
of the table that is no longer true, and can choose a Seq Scan where an index was right, or the
reverse. Autovacuum runs `ANALYZE` for you. After a bulk load, run it yourself. One more answer to
"fast in dev, slow in prod": different data means different statistics, which means a different
plan for the same SQL.

`./check 10` passes from the start (3 of 3). It documents the cost.

### When to add an index, and when not to

| Add an index when | Think twice when |
|---|---|
| A frequent or slow query filters, joins or sorts on the column | The table is small: a Seq Scan of a few pages is already instant |
| The condition matches a small share of the rows | The condition matches a large share of the rows |
| It is a foreign key you join or filter on (Postgres does not index those for you) | The table is written far more often than it is read |
| An existing index cannot be extended to do the job | An existing index already starts with the same columns |

### All five indexes, side by side

| Index | Statement | Serves | Before (pages) | After (pages) |
|---|---|---|---|---|
| B-tree | `(tracking_number)` | `tracking_number = ?` | 10,310 | 4 |
| Composite | `(customer_id, created_at)` | `customer_id = ? ORDER BY created_at DESC LIMIT 5` | 1,607 | 8 |
| Expression | `(lower(email))` | `lower(email) = lower(?)` | 935 | 4 |
| Partial | `(created_at) WHERE status = 'PENDING'` | the pending queue | 14,088 | 3 |
| Covering | `... INCLUDE (total_cents)` | `sum(total_cents) WHERE customer_id = ?` | 1,006 | 8 |
| (no index, a rewrite) | `created_at >= ? AND created_at < ?` | the daily report | 10,310 | 25 |

### How to say it in an interview

> "When a query is slow I first look at its plan with EXPLAIN ANALYZE, on data the size of
> production. I look for a sequential scan on a big table, for a large 'rows removed by filter',
> and for a sort. If the column in the WHERE clause has no index, I add a B-tree index: a sorted
> tree, so a lookup reads three or four pages instead of the whole table. If the query filters on
> one column and sorts on another, I use a composite index with the equality column first, because
> an index can only be searched by its leftmost columns. If there is an index and it is not used, I
> check for a function or a cast on the column, a type mismatch, or a leading wildcard, and I
> either rewrite the predicate or create an expression index. For a small hot subset I use a
> partial index, and if the query only needs a few columns I include them so it becomes an
> index-only scan. I do not index everything: every index slows down writes and takes space, and
> the planner will not use an index on a value that matches most of the table. Afterwards I run
> EXPLAIN ANALYZE again to prove the plan changed."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md). The one that catches people: "how would you add that
index to a 500-million-row table in production?" (`CREATE INDEX CONCURRENTLY`, so that writes are
not blocked while it builds.)

---

## Clean up

```bash
docker compose down
```

The data is gone with the container. The next `docker compose up -d` and `./demo` seed it again.
