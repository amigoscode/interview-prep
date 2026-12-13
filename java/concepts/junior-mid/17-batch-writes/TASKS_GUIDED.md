# Guided Tasks — Batch Writes

The same eight tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Times will differ on your machine, and from run to run. The counts and the `RESULT` lines should
match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See 10,000 Round Trips

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Strategy: batched | rows: 10,000
Settings: hibernate.jdbc.batch_size=50 | order_inserts=false | order_updates=false | reWriteBatchedInserts=false
Product ids:     IDENTITY. Postgres makes each id while it runs the INSERT

IMPORT: 10,000 new products
===========================

What the application sent, counted at the JDBC driver (one execute or executeBatch = one round trip)
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  ---------------------------------------------------
       10,000  10,000                          insert into product (name,price,sku) values (?,?,?)

What Postgres executed, counted by the server (pg_stat_statements)
  executions  rows    rows each  statement
  ----------  ------  ---------  ------------------------------------------------------------------
      10,000  10,000          1  insert into product (name,price,sku) values ($1,$2,$3) RETURNING *

Round trips:           10,000
Commits:               1
Peak entities held:    10,000   (the most entities in Hibernate's persistence context at one flush)
Time taken:            4,351 ms

Rows in the database:  10,000 products, 0 stock levels, 0 price changes

RESULT: 10,000 ROUND TRIPS. The import wrote 10,000 rows, 1.0 per round trip.
RESULT: 10,000 ENTITIES IN MEMORY. The persistence context held the whole import until it ended.
```

Read it top to bottom:

- **`hibernate.jdbc.batch_size=50`** is set. Batching is "on".
- **10,000 round trips, 1 row each.** Not one batch. Every INSERT went to Postgres on its own, and the
  application waited for the answer before sending the next one.
- **`RETURNING *`.** You did not write that. The Postgres driver added it to read back the id that
  Postgres generated. Keep that in mind: it is the whole story of Task 2.
- **10,000 entities held.** Every product of the import was still in Hibernate's memory at the end.
  That is Task 6.

### Why one round trip per row is slow

A round trip is: the application sends a statement, the network carries it, Postgres parses and runs
it, the answer travels back, and only then is the next one sent. On your laptop that is a fraction
of a millisecond. To a database in another data centre it is 1 or 2 ms, and 10,000 of them are 10 to
20 seconds of waiting, during which neither side is doing any work.

`./demo --sql` lists the first 25 round trips: every one is `single    1 row`. A plain
`executeUpdate()`: Hibernate did not even build a JDBC batch.

### The worst case

```bash
./demo --strategy one-by-one
```

```
Round trips:           10,000
Commits:               10,000
Time taken:            13,246 ms

RESULT: 10,000 COMMITS. Every row was its own transaction.
RESULT: 10,000 ROUND TRIPS. The import wrote 10,000 rows, 1.0 per round trip.
```

`importOneByOne` calls `products.save(...)` in a loop with no `@Transactional` around it, so every
`save` is its own transaction. A commit waits until Postgres has written the transaction to disk, so
10,000 commits are 10,000 disk flushes. Three times slower again. And if row 5,000 is bad, rows 1 to
4,999 stay in the database: half an import.

### Check

```bash
./check 1
```

```
Task 1: See 10,000 round trips
  [PASS] One by one: 500 rows are 500 INSERTs, each in its own round trip and its own transaction (this documents the problem)
  [PASS] One by one: a bad row in the middle leaves every row before it in the database (this documents the problem)
  2 of 2 pass
```

These pass on purpose. `importOneByOne` stays as it is, so you can always compare against it.

---

## Task 2: Let Hibernate Batch: SEQUENCE Instead of IDENTITY

### Why IDENTITY turns batching off

Open `Product`:

```java
@Id
@GeneratedValue(strategy = GenerationType.IDENTITY)
private Long id;
```

`IDENTITY` means: Postgres makes the id while it runs the INSERT. But Hibernate needs the id the moment
you call `persist`, because it keeps every managed entity in the persistence context under its id. So
it cannot wait to put the INSERT in a batch: it has to run it **now**, alone, and read the id back.
That is the `RETURNING *`. Hibernate quietly turns insert batching off for every entity with an
IDENTITY id. No warning, no log line.

The fix is to get the ids **before** the INSERTs, from a sequence.

### Step 1: a sequence in `schema.sql`

Replace the start of the `product` table:

```sql
-- Postgres makes each id while it runs the INSERT.
create table product (
    id    bigint        primary key generated by default as identity,
```

with:

```sql
create sequence product_seq increment by 50;

create table product (
    id    bigint        primary key default nextval('product_seq'),
```

`schema.sql` drops and creates everything on every start, so the change applies the next time you run.
The column default means plain SQL inserts (Task 8) still get an id.

### Step 2: the entity

```java
@Id
@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "product_ids")
@SequenceGenerator(name = "product_ids", sequenceName = "product_seq", allocationSize = 50)
private Long id;
```

Import `jakarta.persistence.SequenceGenerator`, and replace the TODO comment above the id with one of
your own: what does the 50 mean?

### Look before you go on: the two numbers must agree

`allocationSize = 50` says: "one `nextval` gives me 50 ids". `increment by 50` says: "every `nextval`
moves the sequence on by 50". If they disagree, Hibernate 7 refuses to start. With
`create sequence product_seq;` (increment 1) you get:

```
Caused by: org.hibernate.MappingException: The increment size of the [product_seq] sequence is set to [50] in the entity mapping but the mapped database sequence increment size is [1]
```

And if both are 1 (`allocationSize = 1`, the sequence left at 1), it starts, and does this:

```
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------
       10,000  10,000                          select nextval('product_seq')
          200  10,000  200 x 50                insert into product (name,price,sku,id) values (?,?,?,?)

RESULT: 10,200 ROUND TRIPS. The import wrote 10,000 rows, 1.0 per round trip.
```

The INSERTs are batched, and a SELECT per row has taken their place. That is why the 50 matters.

### After

```bash
./demo
```

```
Product ids:     SEQUENCE product_seq, allocationSize 50 (PooledOptimizer: one nextval per 50 ids)

  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------
          201     201                          select nextval('product_seq')
          200  10,000  200 x 50                insert into product (name,price,sku,id) values (?,?,?,?)

Round trips:           401
Peak entities held:    10,000   (the most entities in Hibernate's persistence context at one flush)
Time taken:            1,266 ms

RESULT: 10,000 ENTITIES IN MEMORY. The persistence context held the whole import until it ended.
```

10,000 round trips down to 401: 200 batches of 50, and one `nextval` per 50 ids. The INSERT now
includes the `id` column, because Hibernate knows it in advance. The memory line stays until Task 6.

```bash
./check 2
```

4 of 4 pass.

---

## Task 3: Inspect the Batches and the Sequence

### Step 1: when are the INSERTs sent?

```bash
./demo --sql
```

```
The first 25 round trips, in the order they were sent
     1  single    1 row   select nextval('product_seq')
     2  single    1 row   select nextval('product_seq')
     3  single    1 row   select nextval('product_seq')
   ...
    25  single    1 row   select nextval('product_seq')
```

All 201 `nextval` calls come first. `saveAll` calls `persist` for every product, and `persist`
only needs an id: no SQL is sent for the product itself. The INSERTs are written when the persistence
context is **flushed**, and here that happens once, at commit. Then all 200 batches go out together.

### Step 2: the sequence

```bash
./inspect
```

```
WHERE EACH TABLE GETS ITS IDS (information_schema.columns)
  table         type    where the id comes from
  ------------  ------  ----------------------------------------------------
  price_change  uuid    none: the application must send it
  product       bigint  DEFAULT nextval('product_seq'::regclass)
  stock_level   bigint  IDENTITY: Postgres makes it while it runs the INSERT

SEQUENCES (pg_sequences)
  sequence            increment by  last value handed out
  ------------------  ------------  ---------------------
  product_seq         50            10001
  stock_level_id_seq  1             (never used)

THE ROWS AND THEIR IDS
  table         rows    lowest id  highest id  most common gaps between neighbouring ids
  ------------  ------  ---------  ----------  -----------------------------------------
  price_change  0
  product       10,000  1          10000       +1 (9,999x)
  stock_level   0

WHAT POSTGRES EXECUTED FOR THE LAST REQUEST OF ./demo (pg_stat_statements)
  executions  rows    rows each  statement
  ----------  ------  ---------  ------------------------------------------------------------
      10,000  10,000          1  insert into product (name,price,sku,id) values ($1,$2,$3,$4)
         201     201          1  select nextval($1)
```

How the **pooled optimizer** uses the sequence: each `nextval` returns the **top** of a block of 50,
and Hibernate hands out the 50 ids below it from memory. The very first call is special: a fresh
sequence answers 1, which cannot be the top of a block, so Hibernate calls again (51) and uses 1 to
51. After that it is one call per 50 ids: 2 + 199 = 201 calls, and the last one returned 10,001,
the top of a block whose last id was not needed.

Two consequences worth saying in an interview:

- **Other writers are safe.** A plain `INSERT` with the column default takes the next value, say
  10,051, and uses it as an id. Hibernate's next block is the one *below* its next value, 10,052 to
  10,101. The two never meet. `SequenceIdsIT.idsNeverClash` proves it.
- **Gaps are normal.** When the application stops, the unused ids of its current block are gone.
  Sequences never go back either, not even on rollback. An id identifies a row; it does not count rows.

`stock_level_id_seq` is the sequence behind the identity column of `stock_level`: an identity column
uses a sequence too, but Postgres calls it during the INSERT, which is exactly the problem.

### Step 3: what a batch saves, and what it does not

Look at the last table again: the application made **200** INSERT round trips, and Postgres
executed **10,000** INSERT statements. A JDBC batch puts 50 statements in one network message. It
saves the waiting. Postgres still executes each row as its own statement. Task 4 fixes that.

---

## Task 4: Multi-Row INSERTs: `reWriteBatchedInserts`

### The change

In `application.properties`, add the option to the JDBC URL:

```properties
spring.datasource.url=${DB_URL:jdbc:postgresql://localhost:5455/batching?reWriteBatchedInserts=true}
```

That is all. It is an option of the Postgres JDBC driver, not of Hibernate.

(A `DB_URL` environment variable replaces this URL, option included. The tests copy everything after
`?` onto their own database's URL. Or: `spring.datasource.hikari.data-source-properties.reWriteBatchedInserts=true`.)

### After

```bash
./demo
```

```
Settings: hibernate.jdbc.batch_size=50 | order_inserts=false | order_updates=false | reWriteBatchedInserts=true

What Postgres executed, counted by the server (pg_stat_statements)
  executions  rows   rows each  statement
  ----------  -----  ---------  ----------------------------------------------------------------
         201    201          1  select nextval($1)
         200    400          2  insert into product (name,price,sku,id) values ($1,$2,$3,$4),...
         200  3,200         16  insert into product (name,price,sku,id) values ($1,$2,$3,$4),...
         200  6,400         32  insert into product (name,price,sku,id) values ($1,$2,$3,$4),...

Round trips:           401
Time taken:            672 ms
```

The application still sends 200 batches of 50: Hibernate did not change. The **driver** rewrote each
batch of 50 single-row INSERTs into three multi-row INSERTs, of 32, 16 and 2 rows:

```sql
insert into product (name,price,sku,id) values ($1,$2,$3,$4),($5,$6,$7,$8),...
```

10,000 executions became 600. The sizes are powers of two, which keeps the number of different
statements Postgres has to prepare small.

Compare with the option off, for one run:

```bash
./demo --rewrite off
```

Same 401 round trips, 10,000 executions on the server, and slower (about 1,150 ms against 650 ms in
one run on a laptop).

```bash
./check 4
```

3 of 3 pass.

---

## Task 5: Parents and Children: `order_inserts` and `order_updates`

### Before

```bash
./demo --stock
```

```
Product ids:     SEQUENCE product_seq, allocationSize 50 (PooledOptimizer: one nextval per 50 ids)
StockLevel ids:  IDENTITY. Postgres makes each id while it runs the INSERT

IMPORT: 10,000 new products, each with 3 stock levels
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  ----------------------------------------------------------------------
          201     201                          select nextval('product_seq')
       10,000  10,000  10,000 x 1              insert into product (name,price,sku,id) values (?,?,?,?)
       30,000  30,000                          insert into stock_level (product_id,quantity,warehouse) values (?,?,?)

Round trips:           40,201
RESULT: 40,201 ROUND TRIPS. The import wrote 40,000 rows, 1.0 per round trip.
```

`Product` uses a sequence now, and its INSERTs are still sent one at a time ("10,000 x 1"). The stock
levels use IDENTITY, so each one must be inserted at once. But a stock level points to its product
(a foreign key), so the product's INSERT has to be sent first: Hibernate sends the product's "batch"
of 1 every time. **One IDENTITY child breaks the batching of its parent too.**

### Step 1: stock levels on a sequence too

In `schema.sql`, add `create sequence stock_level_seq increment by 50;` after the product sequence,
and in the `stock_level` table:

```sql
    id         bigint primary key default nextval('stock_level_seq'),
```

In `StockLevel`, replace the TODO and the id:

```java
@Id
@GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "stock_level_ids")
@SequenceGenerator(name = "stock_level_ids", sequenceName = "stock_level_seq", allocationSize = 50)
private Long id;
```

```bash
./demo --stock
```

```
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------------------------
          201     201                          select nextval('product_seq')
          601     601                          select nextval('stock_level_seq')
       10,000  10,000  10,000 x 1              insert into product (name,price,sku,id) values (?,?,?,?)
       10,000  30,000  10,000 x 3              insert into stock_level (product_id,quantity,warehouse,id) values (?,?,...

Round trips:           20,802

RESULT: 20,802 ROUND TRIPS. The import wrote 40,000 rows, 1.9 per round trip.
RESULT: 40,000 ENTITIES IN MEMORY. The persistence context held the whole import until it ended.
RESULT: 20,113 ROUND TRIPS. The update wrote 40,000 rows, 2.0 per round trip.
```

Better, and still batches of 1 and 3. Look at the order:

```bash
./demo --stock --sql --rows 100
```

```
    11  batch     1 row   insert into product (name,price,sku,id) values (?,?,?,?)
    12  batch     3 rows  insert into stock_level (product_id,quantity,warehouse,id) values (?,?,...
    13  batch     1 row   insert into product (name,price,sku,id) values (?,?,?,?)
    14  batch     3 rows  insert into stock_level (product_id,quantity,warehouse,id) values (?,?,...
```

A JDBC batch is **one statement with many sets of values**. Hibernate writes the INSERTs in the order
the entities were persisted: product 1, its 3 stock levels, product 2, its 3 stock levels... Every
time the statement changes, the batch so far is sent and a new one begins.

### Step 2: sort by table

In `application.properties`, under `batch_size`:

```properties
spring.jpa.properties.hibernate.order_inserts=true
spring.jpa.properties.hibernate.order_updates=true
```

```bash
./demo --stock
```

```
IMPORT: 10,000 new products, each with 3 stock levels
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------------------------
          201     201                          select nextval('product_seq')
          601     601                          select nextval('stock_level_seq')
          200  10,000  200 x 50                insert into product (name,price,sku,id) values (?,?,?,?)
          600  30,000  600 x 50                insert into stock_level (product_id,quantity,warehouse,id) values (?,?,...
Round trips:           1,602

UPDATE: the next day's feed, a new price and new stock for every product
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------------------------
           10      10                          select distinct p1_0.id,p1_0.name,p1_0.price,p1_0.sku,sl1_0.product_id,...
          200  10,000  200 x 50                update product set name=?,price=?,sku=? where id=?
          600  30,000  600 x 50                update stock_level set product_id=?,quantity=?,warehouse=? where id=?

What Postgres executed, counted by the server (pg_stat_statements)
  executions  rows    rows each  statement
  ----------  ------  ---------  --------------------------------------------------------------------------
      30,000  30,000          1  update stock_level set product_id=$1,quantity=$2,warehouse=$3 where id=$4
      10,000  10,000          1  update product set name=$1,price=$2,sku=$3 where id=$4
Round trips:           810
```

`order_inserts` sorts the INSERTs of a flush by table (parents still before their children), and
`order_updates` does the same for UPDATEs. Before, the update took 20,113 round trips, with the same
alternating problem; now 810.

Two more things in that output:

- **UPDATEs are not rewritten.** Postgres executed 30,000 single-row UPDATEs. `reWriteBatchedInserts`
  does what its name says.
- **`update product set name=?,price=?,sku=?`** sends every column, not just the price. That is
  Hibernate's default: one UPDATE statement per entity, the same every time, so it batches well.

```bash
./check 5
```

4 of 4 pass.

---

## Task 6: Flat Memory: Flush and Clear

### Before

```bash
./demo --rows 100000
```

```
Round trips:           4,001
Peak entities held:    100,000   (the most entities in Hibernate's persistence context at one flush)
Time taken:            4,994 ms

RESULT: 100,000 ENTITIES IN MEMORY. The persistence context held the whole import until it ended.
```

`ProductImporter.importBatched` puts every product in a list and calls `saveAll(all)`. Two things
hold every row:

- the `all` list, and
- the **persistence context**. Every entity you persist stays managed until the transaction ends,
  together with a snapshot of its values that Hibernate compares at flush time (dirty checking). At
  commit Hibernate walks all 100,000 of them.

Memory grows with the file, and a big enough feed ends in an `OutOfMemoryError`. The rows arrive one
at a time (the CSV is read as a stream), so there is no reason to keep them.

### The fix

```java
@Transactional
public int importBatched(Iterable<ProductRow> rows) {
    List<Product> chunk = new ArrayList<>(batchSize);
    int count = 0;
    for (ProductRow row : rows) {
        chunk.add(Product.from(row));
        count++;
        if (chunk.size() == batchSize) {
            saveAndForget(chunk);
        }
    }
    saveAndForget(chunk);
    return count;
}

private void saveAndForget(List<Product> chunk) {
    products.saveAll(chunk);
    entityManager.flush();
    entityManager.clear();
    chunk.clear();
}
```

Replace the whole method (and its TODO comment). `entityManager` and `batchSize` are already fields.

- **`flush()`** sends the pending INSERTs: exactly one batch of 50.
- **`clear()`** makes Hibernate forget every entity it manages. Never clear without flushing first:
  the pending INSERTs are thrown away. Tried: the import answered 200 and stored 0 rows.
- **The chunk is `batchSize`.** Clear every 30 rows and every batch is 30 rows.

### After

```bash
./demo
```

```
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------
          201     201                          select nextval('product_seq')
          200  10,000  200 x 50                insert into product (name,price,sku,id) values (?,?,?,?)

Round trips:           401
Peak entities held:    50   (the most entities in Hibernate's persistence context at one flush)

RESULT: OK. 10,000 rows in 401 round trips, at most 50 entities in memory.
```

`./demo --sql` now shows `nextval`, a batch of 50, `nextval`, a batch of 50: the INSERTs go out as
the file is read, not at the end. `./demo --rows 100000` holds 50 entities and took 2,811 ms instead
of 4,994: there is nothing left to dirty-check at commit. `./demo --stock` holds at most 200 (50
products and their 150 stock levels).

### Flush is not commit

It is still **one transaction**. `flush()` sends SQL inside the transaction; only the commit at the
end makes it permanent. `PersistenceContextIT.flushIsNotCommit` puts a negative price in row 1,901:
the first 1,900 rows have been flushed, and the import still leaves nothing behind.

If you committed every 50 rows instead, memory would be the same, and a failed import would leave
half a feed in the table (Task 1's one-by-one problem, in bigger pieces). Sometimes that is what you
want, with a record of how far you got. It is a decision, not a free optimisation.

### And `StatelessSession`?

Hibernate's `StatelessSession` has no persistence context at all: `insert(entity)` sends the INSERT
and forgets the entity. It also has no cascades (you insert the stock levels yourself) and no dirty
checking. Run on Hibernate 7.2 it **does not batch**: 2,000 products were 2,000 INSERT round trips
until `session.setJdbcBatchSize(50)` was called. Flush and clear keeps everything JPA gives you.

```bash
./check 6
```

4 of 4 pass.

---

## Task 7: Ids Made in Java: No SELECT Before Every INSERT

### Before

```bash
./demo --prices
```

```
PriceChange ids: assigned in Java: Hibernate generates nothing

  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  --------------------------------------------------------------------------
       10,000  10,000                          select pc1_0.id,pc1_0.changed_at,pc1_0.price,pc1_0.sku from price_chang...
          200  10,000  200 x 50                insert into price_change (changed_at,price,sku,id) values (?,?,?,?)

What Postgres executed, counted by the server (pg_stat_statements)
  executions  rows   rows each  statement
  ----------  -----  ---------  --------------------------------------------------------------------------
      10,000      0          0  select pc1_0.id,pc1_0.changed_at,pc1_0.price,pc1_0.sku from price_chang...

Round trips:           10,200
RESULT: 10,000 SELECTS. saveAll() looked up every price change before inserting it.
```

10,000 SELECTs, each finding 0 rows, that nobody wrote.

### Why

`saveAll` calls `save` for each entity, and `SimpleJpaRepository.save` is:

```java
if (entityInformation.isNew(entity)) {
    entityManager.persist(entity);
    return entity;
} else {
    return entityManager.merge(entity);
}
```

For an entity without `@Version`, Spring Data decides "new" by looking at the id: null means new.
`PriceChange` sets `id = UUID.randomUUID()` in its constructor, so the id is never null, Spring Data
thinks it may already exist, and calls `merge`. `merge` must find out, so it SELECTs by id, finds
nothing, and then inserts a **copy** of your object (`saveAll` returns the copies).

### The fix

Let the entity say whether it is new. In `PriceChange`:

```java
public class PriceChange implements Persistable<UUID> {
```

```java
@Transient
private boolean isNew = true;
```

and replace `getId()` with:

```java
@Override
public UUID getId() {
    return id;
}

@Override
public boolean isNew() {
    return isNew;
}

@PostPersist
@PostLoad
void markNotNew() {
    isNew = false;
}
```

Imports: `jakarta.persistence.PostLoad`, `jakarta.persistence.PostPersist`,
`jakarta.persistence.Transient` and `org.springframework.data.domain.Persistable`. Replace the TODO
comment.

**Why `@PostLoad` matters:** a price change read from the database is not new. Without `@PostLoad`
it would still say `isNew() == true`, and saving it again would `persist` it a second time. Tried:
`duplicate key value violates unique constraint "price_change_pkey"`.
`PriceHistoryIT.aLoadedPriceChangeIsUpdated` catches it.

### After

```bash
./demo --prices
```

```
  round trips  rows    batches (count x size)  statement
  -----------  ------  ----------------------  -------------------------------------------------------------------
          200  10,000  200 x 50                insert into price_change (changed_at,price,sku,id) values (?,?,?,?)

RESULT: OK. 10,000 rows in 200 round trips.
```

No sequence, no SELECT: 200 round trips for 10,000 rows.

### Two other fixes that also work

Both were tried and pass all three Task 7 tests:

- **`@Version private Long version;`** (and a `version bigint` column). With a version attribute
  Spring Data decides "new" by the version instead of the id: `null` means new. You get optimistic
  locking on top.
- **`@Id @GeneratedValue private UUID id;`** and no `UUID.randomUUID()` in the constructor. Hibernate
  makes the UUID in memory at `persist`, so the id is null until then. The demo's header then names
  Hibernate's `UuidGenerator`.

```bash
./check 7
```

3 of 3 pass.

---

## Task 8: Leave JPA: JdbcTemplate and COPY, Then Compare

### Before

```bash
./demo --strategy jdbc
```

```
       10,000  10,000                          insert into product (sku, name, price) values (?, ?, ?)
RESULT: 10,000 ROUND TRIPS. The import wrote 10,000 rows, 1.0 per round trip.
```

No Hibernate in sight, and the same problem: `jdbc.update(...)` in a loop is one round trip per row.

### Step 1: `JdbcTemplate.batchUpdate`

In `JdbcProductImporter`, replace `batchInsert` (and its TODO comment):

```java
@Transactional
public int batchInsert(Iterable<ProductRow> rows) {
    List<ProductRow> chunk = new ArrayList<>(batchSize);
    int count = 0;
    for (ProductRow row : rows) {
        chunk.add(row);
        count++;
        if (chunk.size() == batchSize) {
            insert(chunk);
        }
    }
    insert(chunk);
    return count;
}

private void insert(List<ProductRow> chunk) {
    if (chunk.isEmpty()) {
        return;
    }
    jdbc.batchUpdate(INSERT, chunk, chunk.size(), (statement, row) -> {
        statement.setString(1, row.sku());
        statement.setString(2, row.name());
        statement.setBigDecimal(3, row.price());
    });
    chunk.clear();
}
```

The same chunking as Task 6, for the same reason: the rows stream in and never all sit in memory.
The id comes from the column default you wrote in Task 2.

### Step 2: COPY that survives a comma

```bash
./demo --strategy copy
```

```
            1  10,000  1 x 10,000              copy product (sku, name, price) from stdin with (format csv)
RESULT: OK. 10,000 rows in 1 round trip.
```

One statement for 10,000 rows. And `./check 8` still fails:

```
  [FAIL] COPY: a name with commas, quotes, a backslash and a line break is stored exactly as sent
           COPY refused the rows: ERROR: invalid input syntax for type numeric: " large\0.5 l"
           Where: COPY product, line 1, column price: " large\0.5 l"
```

The CSV line is built with `row.name()` as it is. A comma in the name makes a fourth column, and
Postgres tries to read `"large"\0.5 l` as the price. In CSV format a field in double quotes may hold
commas and line breaks, and a quote inside it is written twice. Add to the class:

```java
private static String csv(String value) {
    return "\"" + value.replace("\"", "\"\"") + "\"";
}
```

and build the line with it:

```java
byte[] line = (csv(row.sku()) + "," + csv(row.name()) + "," + row.price().toPlainString() + "\n")
        .getBytes(StandardCharsets.UTF_8);
```

Replace the TODO comment of `copy`.

```bash
./check 8
./check
```

`./check` prints 32 of 32.

### Step 3: compare

Numbers from one laptop run. Your times will differ; the shape will not.

| 10,000 rows | Round trips | Statements Postgres executed | Commits | Time |
|---|---|---|---|---|
| `--strategy one-by-one` | 10,201 | 10,000 INSERTs | 10,000 | 13.1 s |
| `--rewrite off` (JPA, batched) | 401 | 10,000 INSERTs | 1 | 1.2 s |
| default (JPA, batched, rewritten) | 401 | 600 INSERTs | 1 | 0.6 s |
| `--strategy jdbc` | 200 | 600 INSERTs | 1 | 0.2 s |
| `--strategy copy` | 1 | 1 COPY | 1 | 0.1 s |

| 100,000 rows | Round trips | Statements Postgres executed | Time |
|---|---|---|---|
| `--rewrite off` | 4,001 | 100,000 | 4.0 s |
| default | 4,001 | 6,000 | 3.0 s |
| `--strategy jdbc` | 2,000 | 6,000 | 1.4 s |
| `--strategy copy` | 1 | 1 | 0.4 s |

What JDBC and COPY give up, honestly:

- **No entity lifecycle.** No cascades (`./demo --stock --strategy jdbc` refuses: nothing would write
  the stock levels), no callbacks, no `@Version`, no dirty checking. You write the SQL or the CSV.
- **Ids** come from the column default, and every plain `nextval` jumps 50: after
  `./demo --strategy jdbc`, `./inspect` shows gaps of `+50` between neighbouring ids. Harmless.
- **One bad row.** A negative price in row 1,501 and COPY stores nothing at all
  (`JdbcImportIT.oneBadRowStopsTheWholeCopy`), like the one-transaction imports. For "load what you
  can", validate first, or COPY into a staging table without constraints and move the good rows with
  one `INSERT ... SELECT`.
- **Transaction size.** One transaction for 1,000,000 rows keeps everything uncommitted to the very
  end: fine for a nightly feed into its own table, worth a thought next to live traffic.

### When to use which

| | JPA, batched | JdbcTemplate.batchUpdate | COPY |
|---|---|---|---|
| You need | Entities, cascades, callbacks, `@Version` | Plain rows, plain SQL | Raw speed for a bulk load |
| Settings that matter | SEQUENCE ids, `batch_size`, `order_inserts`, `order_updates`, flush and clear | Batch size, `reWriteBatchedInserts` | Correct CSV quoting |
| Use it for | Everyday writes, imports up to tens of thousands of rows | Big imports into simple tables | Migrations, nightly feeds, millions of rows |

### How to say it in an interview

> "Batching in Hibernate needs three things. The ids must be known before the INSERT, so a SEQUENCE
> with a pooled `allocationSize` that matches the sequence's increment, never IDENTITY, because
> Hibernate silently turns insert batching off for IDENTITY. Then `hibernate.jdbc.batch_size`, and
> `order_inserts` and `order_updates` so parents and children do not take turns and break every batch.
> On Postgres I add `reWriteBatchedInserts=true` so the driver sends multi-row INSERTs. For a big
> import I flush and clear every batch so the persistence context stays small, and it is still one
> transaction, because flush is not commit. If the entities have ids assigned in Java, I make sure
> `save` does not merge, with `Persistable` or a version field. And for a real bulk load I leave JPA:
> `JdbcTemplate.batchUpdate`, or `COPY`, which loads 100,000 rows in one statement, at the price of
> no entity lifecycle and all-or-nothing on a bad row."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
