# Interview Tasks — Batch Writes

> **In `start/`, `./check` FAILS on purpose: 17 of 32 checks pass.** Tasks 2, 4, 5, 6, 7 and 8 turn
> the other 15 green. Tasks 1 and 3 are about looking: you run things and answer questions.

Do the tasks in order: each fix builds on the one before. After every change, run `./demo` and
`./inspect` before you move on: a green test tells you the fix works, the numbers tell you **why**,
and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change
`ProductImporter.importOneByOne`: it stays as it is so you can compare against it. Keep
`hibernate.jdbc.batch_size=50`: the tests count batches of 50.

---

## Task 1: See 10,000 Round Trips (10 min)

**Story:** *The nightly import of the supplier's feed has gone from seconds to minutes since the feed
grew to 10,000 products. A colleague says "but we turned batching on", and points at
`hibernate.jdbc.batch_size=50`. Before you change anything, find out what the import really sends.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many round trips did 10,000 rows take? How many rows did
   each one carry? How many statements did Postgres execute?
2. Open `application.properties`. Is batching configured? Then why is nothing batched?
3. `./demo --sql`. What is the kind of each round trip, and how many rows does it carry?
4. `./demo --strategy one-by-one`. Compare round trips, commits and time with step 1.
5. Read the last line of "Peak entities held". What is in memory at the end of the import?

**Acceptance Criteria** (`./check 1`, already passing: these tests document the problem)
- [ ] You can say how many round trips 10,000 rows took, and why that is slow even on a fast database
- [ ] You can say what `RETURNING *` at the end of the INSERT tells you
- [ ] You can explain what one transaction per row adds on top
- [ ] `OneByOneIT.everyRowIsItsOwnRoundTripAndTransaction` and `OneByOneIT.aBadRowLeavesHalfAnImport` pass

**Hints:**
- Look at the "Product ids:" line the demo prints at the top
- Something about the id makes Hibernate send each INSERT at once, instead of holding it for a batch

---

## Task 2: Let Hibernate Batch: SEQUENCE Instead of IDENTITY (20 min)

**Story:** *Make the import send its INSERTs in batches of 50. The ids must still come from the
database, and anything else that inserts into `product` must never get an id the import also uses.
Fix `Product` and `schema.sql`.*

**Acceptance Criteria** (`./check 2`)
- [ ] 2,000 products are sent as 40 INSERT batches of 50
      — `SequenceIdsIT.insertsAreSentInBatches`
- [ ] The ids come from a sequence, 50 at a time: at most 41 `nextval` calls for 2,000 products
      — `SequenceIdsIT.idsComeFromTheSequenceFiftyAtATime`
- [ ] `Product` uses a SEQUENCE generator whose `allocationSize` equals the sequence's `INCREMENT BY`
      — `SequenceIdsIT.allocationSizeMatchesTheSequence`
- [ ] Two imports with a plain SQL INSERT in between never hand out the same id twice
      — `SequenceIdsIT.idsNeverClash` (already passing: keep it that way)
- [ ] `./demo` no longer prints `RESULT: 10,000 ROUND TRIPS`

**Hints:**
- `@GeneratedValue(strategy = GenerationType.SEQUENCE)` and `@SequenceGenerator`
- `schema.sql` runs on every start, so you can change the table and create the sequence there
- Try `allocationSize = 1` first and run `./demo`. Count the `nextval` calls. Then make the sequence
  and `allocationSize` agree on a bigger number. What happens if they do not agree?

---

## Task 3: Inspect the Batches and the Sequence (15 min)

**Story:** *The import is fast now. Before you tell the team, make sure you can explain every number
it prints.*

**Steps:**
1. `./demo --sql`. Why are the first 25 round trips all `nextval`? When are the INSERTs sent?
2. `./demo`, then `./inspect`. How many times was `nextval` called for 10,000 rows? Why that number
   and not exactly 200? What is the sequence's last value, and what is the highest product id?
3. Still in `./inspect`: where does `stock_level` get its ids from? Which sequence belongs to it?
4. Compare "What the application sent" with "What Postgres executed" in `./demo`. How many round
   trips carried INSERTs? How many INSERT statements did Postgres execute?
5. No command for this one: if the application stops after using 10 of its block of 50 ids, what
   happens to the other 40?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain what `allocationSize` does and why it must equal `INCREMENT BY`
- [ ] You can say why a plain `INSERT` using the column default cannot clash with ids Hibernate hands out
- [ ] You can say what a JDBC batch saves, and what it does not save on the server
- [ ] You can explain where gaps in the ids come from, and why they do not matter

---

## Task 4: Multi-Row INSERTs: `reWriteBatchedInserts` (10 min)

**Story:** *A JDBC batch saves round trips, but Postgres still runs 10,000 separate INSERTs. Make
the driver send fewer, bigger statements. No Java changes.*

**Acceptance Criteria** (`./check 4`)
- [ ] The connections of the pool have `reWriteBatchedInserts` switched on
      — `RewriteIT.theDriverRewritesBatches`
- [ ] 2,000 products arrive as multi-row INSERTs: at most 200 INSERT executions in Postgres
      — `RewriteIT.postgresExecutesMultiRowInserts`
- [ ] Every row still arrives exactly once — `RewriteIT.everyRowArrivesOnce` (already passing)
- [ ] You can say how many statements Postgres executed for one batch of 50, and what sizes they had

**Hints:**
- It is an option of the Postgres JDBC driver. Options go on the JDBC URL after a `?`
- `./demo --strategy rewrite` shows the effect before you change anything. `./demo --rewrite off`
  turns it off again for one run, so you can compare
- Does the driver rewrite UPDATEs too? Check in Task 5

---

## Task 5: Parents and Children: `order_inserts` and `order_updates` (20 min)

**Story:** *The feed now carries stock for three warehouses, and every product is saved together with
its 3 stock levels (`./demo --stock`). The next day the same feed comes back with new prices and new
stock. Both the import and the update are slow again. Fix `StockLevel` and `application.properties`.*

**Acceptance Criteria** (`./check 5`)
- [ ] 500 products and 1,500 stock levels go in full batches: at most 10 product and 30 stock level
      batches — `ParentsAndChildrenIT.insertsAreSortedIntoFullBatches`
- [ ] Stock levels get their ids from a sequence too
      — `ParentsAndChildrenIT.stockLevelIdsComeFromASequence`
- [ ] A new price and new stock for 500 products takes at most 40 UPDATE round trips
      — `ParentsAndChildrenIT.updatesAreSortedIntoFullBatches`
- [ ] Every stock level is stored and points to its own product
      — `ParentsAndChildrenIT.everyStockLevelBelongsToItsProduct` (already passing)

**Hints:**
- Run `./demo --stock` before you change anything. Look at the product batches. Why are they 1 row
  each, when Task 2 fixed `Product`?
- Fix the ids first, then run `./demo --stock --sql --rows 100` and read the order of the statements
- A JDBC batch is "the same statement, many times". What ends a batch?
- Two Hibernate properties sort the statements of a flush by table

---

## Task 6: Flat Memory: Flush and Clear (20 min)

**Story:** *Next month the feed will have 1,000,000 rows. `./demo --rows 100000` shows the import
holding every product in memory until the end. Keep memory flat, whatever the size of the file, and
keep the import in one transaction: a feed is imported completely or not at all. Fix
`ProductImporter.importBatched`.*

**Acceptance Criteria** (`./check 6`)
- [ ] Importing 2,000 products never holds more than 50 entities in the persistence context
      — `PersistenceContextIT.productsAreNotKeptInMemory`
- [ ] With stock levels, never more than 200 (50 products and their 150 stock levels)
      — `PersistenceContextIT.productsWithStockAreNotKeptInMemory`
- [ ] The batches stay full: still 40 INSERT batches of 50 for 2,000 products
      — `PersistenceContextIT.clearingKeepsTheBatchesFull`
- [ ] A bad row near the end still rolls back the whole import
      — `PersistenceContextIT.flushIsNotCommit` (already passing: keep it that way)
- [ ] `./demo` prints `RESULT: OK`

**Hints:**
- The rows arrive one at a time (`Iterable<ProductRow>`). Do you need all of them in a list?
- `EntityManager.flush()` sends what is pending. `EntityManager.clear()` makes Hibernate forget every
  entity it manages. In which order, and how often?
- How many rows should you clear after, if batches are 50 rows?

---

## Task 7: Ids Made in Java: No SELECT Before Every INSERT (15 min)

**Story:** *Every import also writes a price history. Its ids are UUIDs made in Java, "so we never
wait for the database". `./demo --prices` shows 10,000 SELECTs nobody wrote. Fix `PriceChange`.*

**Acceptance Criteria** (`./check 7`)
- [ ] Saving 1,000 price changes sends no SELECT, only 20 INSERT batches
      — `PriceHistoryIT.noSelectBeforeEveryInsert`
- [ ] `saveAll()` returns the objects you gave it, not copies of them
      — `PriceHistoryIT.saveAllPersistsTheSameObjects`
- [ ] A price change loaded from the database and saved again is updated, not inserted a second time
      — `PriceHistoryIT.aLoadedPriceChangeIsUpdated` (already passing: keep it that way)

**Hints:**
- Read `SimpleJpaRepository.save` in your IDE. It does one of two things. How does it choose?
- What does "new" mean to Spring Data when the entity has no `@Version`?
- Spring Data has an interface that lets the entity answer that question itself
- After a price change has been saved or loaded, it is not new any more. JPA has callbacks for both

---

## Task 8: Leave JPA: JdbcTemplate and COPY, Then Compare (25 min)

**Story:** *For the 1,000,000-row feed, the team asks whether JPA is the right tool at all. Make the
two non-JPA importers in `JdbcProductImporter` correct and fast, then compare all five strategies.*

**Acceptance Criteria** (`./check 8`)
- [ ] `JdbcTemplate`: 2,000 products in 40 round trips, batches of 50
      — `JdbcImportIT.jdbcTemplateSendsBatches`
- [ ] `JdbcTemplate`: an awkward name is stored exactly as sent — `JdbcImportIT.jdbcTemplateStoresAwkwardNames`
      (already passing)
- [ ] COPY: 2,000 products in one statement — `JdbcImportIT.copyIsOneStatement` (already passing)
- [ ] COPY: a name with commas, quotes, a backslash and a line break is stored exactly as sent
      — `JdbcImportIT.copyStoresAwkwardNames`
- [ ] COPY: one bad row and nothing is stored — `JdbcImportIT.oneBadRowStopsTheWholeCopy` (already passing)
- [ ] `./check` prints 32 of 32

**Then compare.** Run each and note round trips, statements Postgres executed, commits and time:
- `./demo --strategy one-by-one`
- `./demo --rewrite off`
- `./demo`
- `./demo --strategy jdbc`
- `./demo --strategy copy`
- The last four again with `--rows 100000`

**Hints:**
- `JdbcTemplate.batchUpdate(sql, rows, batchSize, setter)`
- `COPY ... WITH (FORMAT csv)`: a field in double quotes may hold commas and line breaks; a double
  quote inside it is written twice
- What does `--stock` do with `--strategy jdbc`? Why?

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- You set `hibernate.jdbc.batch_size` and nothing changed. Why? (The entity uses
  `GenerationType.IDENTITY`. The id only exists after Postgres has run the INSERT, and Hibernate needs
  it at `persist` time to keep the entity in the persistence context, so it runs every INSERT on its
  own, immediately. Insert batching is silently off. Use a sequence.)
- What is `allocationSize`, and what goes wrong if it does not match the sequence? (How many ids
  Hibernate takes from one `nextval`. With the pooled optimizer, one `nextval` per 50 rows instead of
  one per row. It must equal the sequence's `INCREMENT BY`: Hibernate 7 refuses to start when it does
  not, because the blocks it hands out would overlap the values the sequence gives everyone else.)
- Is it safe when another program inserts into the same table with `nextval`? (Yes with the pooled
  optimizer: the value from the sequence is the top of the block Hibernate uses, so a value someone
  else takes is never inside a block Hibernate is using.)
- Where do gaps in the ids come from, and do they matter? (Blocks of ids that were allocated and not
  used before the application stopped, and sequences that never roll back. They do not matter: an id
  identifies a row, it does not count rows.)
- What does a JDBC batch save, and what does `reWriteBatchedInserts` add? (A batch sends many
  statements in one round trip; Postgres still executes each one on its own. The driver option rewrites
  the batch into a few multi-row INSERTs, so the server executes far fewer statements. INSERTs only.)
- Why do parents and children break batching, and how do you fix it? (A batch is one statement run
  many times. Cascading saves alternate parent, children, parent, children, and every switch ends the
  batch. `hibernate.order_inserts` and `order_updates` sort the statements of a flush by table.)
- What is the difference between `flush()` and commit? (Flush sends the pending SQL inside the current
  transaction. Commit ends the transaction and makes it permanent. You can flush a hundred times and
  still roll back everything.)
- How do you import a million rows with JPA without running out of memory? (One transaction, flush
  and clear every `batch_size` rows so the persistence context never holds more than one batch. Or a
  `StatelessSession`, which has no persistence context at all, but no cascades, no dirty checking, and
  on Hibernate 7.2 it does not even batch until you call `setJdbcBatchSize`.)
- Why does `saveAll` run a SELECT before every INSERT? (Spring Data calls `persist` for a new entity
  and `merge` otherwise. Without `@Version`, new means "the id is null". An id assigned in Java is never
  null, so it merges, and merge must SELECT to know whether the row exists. Fix with `Persistable`, a
  `@Version` field, or let Hibernate generate the id.)
- When would you leave JPA for a bulk load? (When you do not need entities: no cascades, no callbacks,
  no optimistic locking, just rows. `JdbcTemplate.batchUpdate` for big imports, `COPY` for bulk loads.
  The price: you write the SQL or the CSV yourself, ids come from column defaults, and one bad row
  fails the whole COPY.)
- One bad row in 1,000,000. What do you want to happen? (A product decision, not a technical detail.
  All or nothing: one transaction, as here. Or load what you can: validate rows before writing, commit
  in chunks and record how far you got, or COPY into a staging table without constraints and move the
  good rows with one `INSERT ... SELECT`.)

## Tips for Interviewers

- The most common wrong answer is "set `hibernate.jdbc.batch_size`". Ask the candidate to predict
  the round trips of `./demo` before running it. A strong candidate asks how the ids are generated.
- Ask what `RETURNING *` at the end of the IDENTITY INSERT means. It is the driver fetching the
  generated id: the reason the INSERT cannot wait for a batch.
- In Task 2, watch for `allocationSize = 1`. It batches the INSERTs and adds a SELECT per row: 10,200
  round trips. Ask them to count the `nextval` calls.
- In Task 6, ask "is it still one transaction?". Candidates who commit every 50 rows have changed what
  a failed import leaves behind, and should say so.
- In Task 7, a `Persistable` whose `isNew()` always returns true passes the first two tests and then
  inserts a loaded entity a second time (duplicate key). Ask what `@PostLoad` is for.
- For senior candidates, the last question is the real one: what happens to row 600,001 of a feed, and
  who decides.
