# Batch Writes — JDBC Batching with Spring Boot and JPA

> **In `start/`, `./check` FAILS on purpose: 17 of 32 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5, 6, 7 and 8 turn the other 15 green.

A shop imports its supplier's product feed every night: 10,000 rows of CSV. The import makes
**10,000 round trips** to Postgres, one INSERT at a time, although `application.properties` clearly
says `hibernate.jdbc.batch_size=50`. And it keeps all 10,000 products in memory until the very end.
Nothing crashes, so nobody notices until the feed grows. This project lets you count the round trips,
then fix them one cause at a time and see what Hibernate, the JDBC driver and Postgres each do
differently.

It answers the interview questions students most often get wrong:

- "You set `hibernate.jdbc.batch_size` and nothing changed. Why?"
- "IDENTITY or SEQUENCE? What is `allocationSize`?"
- "How do you insert a million rows with Spring Data JPA?"
- "Why does `saveAll` run a SELECT before every INSERT?"
- "What is the difference between `flush()` and commit?"
- "When would you not use JPA for a bulk load?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring Data JPA (Hibernate 7), JdbcTemplate
- **PostgreSQL 17** in Docker, with `pg_stat_statements`
- JUnit 5, AssertJ, Testcontainers

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Postgres on port 5455
./demo                    # 10,000 rows, 10,000 round trips
./check                   # 17 of 32 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — count the round trips of one import

Starts the real application, sends it a generated CSV feed over HTTP, and prints what the
application sent (counted at the JDBC driver: one `execute` or one `executeBatch` is one round trip),
what Postgres executed (counted by the server with `pg_stat_statements`), how many entities Hibernate
held in memory, and the time it took. Ends with one or more `RESULT` lines. Every run starts from
empty tables.

```
./demo                                  10,000 products, the JPA import (strategy batched)
./demo --rows 100000                    a bigger feed
./demo --strategy one-by-one            one-by-one | batched | rewrite | jdbc | copy
./demo --rewrite on                     force the driver's reWriteBatchedInserts on (or off) for this run
./demo --stock                          every product gets 3 stock levels, then a second feed updates them
./demo --prices                         write the price history instead: ids are UUIDs made in Java
./demo --sql                            also list the first 25 round trips, in order
./demo --help
```

The time is there for colour only. It changes from run to run; the counts do not.

### `./inspect` — look inside the database

Run it after `./demo`. It shows where each table gets its ids (identity, sequence default, or the
application), the sequences and how far they have moved, how far apart the stored ids are, and every
statement Postgres executed for the last request of the demo.

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. They never measure time: they count round trips, statements,
rows and entities. **Never edit, delete or disable a test.**

## The code

```
start/src/main/
├── resources/
│   ├── schema.sql                   the tables, and where their ids come from. Tasks 2 and 5
│   └── application.properties       the batch size and the driver options. Tasks 4 and 5
└── java/com/amigoscode/batching/
    ├── product/
    │   ├── Product.java             the entity. Task 2
    │   ├── StockLevel.java          a product's stock in one warehouse. Task 5
    │   ├── ProductImporter.java     the JPA import: one-by-one, batched, and the update. Task 6
    │   └── JdbcProductImporter.java JdbcTemplate.batchUpdate and COPY. Task 8
    ├── price/
    │   ├── PriceChange.java         one line of the price history, its id made in Java. Task 7
    │   └── PriceHistory.java        saves the price changes with saveAll
    ├── imports/                     the endpoints and the CSV reader
    ├── db/                          SqlRecorder and ManagedEntities: what the demo and tests count. Nothing to change here
    └── demo/                        the demo and inspect tools. Nothing to change here
```

| Endpoint | Body | What it does |
|---|---|---|
| `POST /api/imports/products?strategy=batched` | CSV: `sku,name,price` and optional warehouse columns | Imports new products: `one-by-one`, `batched`, `jdbc` or `copy` |
| `PUT /api/imports/products` | The same CSV | The next day's feed: a new price and new stock for every product |
| `POST /api/imports/prices` | The same CSV | One price change per row, into the price history |

`ProductImporter.importOneByOne` stays as it is for ever, so you can always compare against it.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same eight tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers. Do them in order: each fix builds on the one before.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See 10,000 round trips | `./check 1` (passes: it documents the problem) |
| 2 | Let Hibernate batch: SEQUENCE instead of IDENTITY | `./check 2` |
| 3 | Inspect the batches and the sequence | you answer questions |
| 4 | Multi-row INSERTs: `reWriteBatchedInserts` | `./check 4` |
| 5 | Parents and children: `order_inserts` and `order_updates` | `./check 5` |
| 6 | Flat memory: flush and clear | `./check 6` |
| 7 | Ids made in Java: no SELECT before every INSERT | `./check 7` |
| 8 | Leave JPA: JdbcTemplate and COPY, then compare everything | `./check 8` |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 32 of 32.

`start/` and `solution/` use the same database. Every start drops the tables and creates them again
from `schema.sql`, so switching between them is safe.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the causes and the fixes</summary>

**IDENTITY (Task 2).** With `GenerationType.IDENTITY` the id only exists once Postgres has run the
INSERT, and Hibernate needs the id the moment you call `persist`. So it sends every INSERT on its
own, straight away, and `hibernate.jdbc.batch_size` does nothing for inserts. Fix: a sequence with
`INCREMENT BY 50` and `@SequenceGenerator(allocationSize = 50)`. Hibernate's pooled optimizer asks
the sequence once per 50 ids (201 `nextval` calls for 10,000 rows) and can batch the INSERTs: 401
round trips instead of 10,000. `allocationSize` must equal `INCREMENT BY`, or Hibernate 7 refuses to
start.

**Multi-row INSERTs (Task 4).** A JDBC batch saves round trips, but Postgres still executes one INSERT
per row. `reWriteBatchedInserts=true` on the JDBC URL makes the driver rewrite a batch of 50 into
multi-row `INSERT ... VALUES (...), (...)` statements (here 32 + 16 + 2 rows): 600 statements instead
of 10,000. INSERTs only, not UPDATEs.

**Parents and children (Task 5).** One IDENTITY child is enough to break the parent's batches too. With
both on sequences, the INSERTs still alternate: product, 3 stock levels, product... and every change
of statement ends the batch. `hibernate.order_inserts=true` and `order_updates=true` sort the
statements of a flush by table: 1,602 round trips instead of 20,802.

**Memory (Task 6).** Every entity you persist stays in the persistence context, with a snapshot for
dirty checking, until the transaction ends. Flush and clear every `batch_size` rows: memory stays at
50 entities, the batches stay full, and it is still one transaction (flush is not commit).

**Assigned ids (Task 7).** Spring Data's `save` calls `persist` only when `isNew()` is true, and by
default that means "the id is null". A UUID made in the constructor is never null, so every save is a
`merge`: a SELECT to look for the row, then the INSERT. Implement `Persistable` (new until
`@PostPersist` or `@PostLoad`), or add a `@Version Long`, or let Hibernate generate the UUID.

**Leaving JPA (Task 8).** `JdbcTemplate.batchUpdate`: no entities, no persistence context, 200 round
trips for 10,000 rows. `COPY ... FROM STDIN` through the driver's `CopyManager`: one statement for any
number of rows, but you write the CSV yourself (quote every field), there are no cascades, ids or
lifecycle callbacks, and one bad row fails the whole load.

**When to use which.**

| | JPA, batched | JdbcTemplate.batchUpdate | COPY |
|---|---|---|---|
| 10,000 rows | 401 round trips | 200 round trips | 1 |
| Entities, cascades, callbacks, `@Version` | Yes | No | No |
| Memory | Flush and clear, or it grows with the file | Only your rows | Only what you stream |
| One bad row | The whole transaction rolls back | The whole transaction rolls back | The whole COPY fails |
| Use it for | Normal business writes, hundreds to tens of thousands of rows | Big imports into simple tables | Bulk loads: migrations, nightly feeds, millions of rows |

</details>
