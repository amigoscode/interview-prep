# equals and hashCode — Value Objects and JPA Entities

> **In `start/`, `./check` FAILS on purpose: 14 of 34 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5 and 7 turn the other 20 green.

A customer puts a keyboard in the cart, changes the quantity to 3, and clicks "remove". The cart
says it removed nothing, and the keyboard stays. An order with two lines is saved with one. An
out-of-stock headset is removed from an order and is still in the database. Nothing throws, nothing
is logged. Every one of these is an `equals` or a `hashCode` that breaks a rule `HashSet` relies on.

This project lets you watch each one happen, first in plain Java and then on JPA entities with real
Hibernate and Postgres, fix it, and look inside the `HashSet` to see where the object went.

It answers the interview questions students most often get wrong:

- "What is the contract between `equals` and `hashCode`? What happens if you override only one?"
- "Can two objects with the same `hashCode` be different? Can two equal objects have different ones?"
- "Why should a field that can change not be part of `hashCode`?"
- "Do records solve this?"
- "How do you write `equals` and `hashCode` for a JPA entity? Why not use the id? Why not
  Lombok's `@Data`?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, Spring Data JPA (**Hibernate 7**)
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, Testcontainers

## What you need

- JDK 25
- Docker, running. **Only for Tasks 5 to 7** (the JPA part). Tasks 1 to 4 are plain Java: their
  `./demo` and `./inspect` scenarios and their checks run without Docker.

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
./demo                    # two Skus with the same code are not equal
./check                   # 14 of 34 pass: that is your starting point
docker compose up -d      # Postgres on port 5454, for the JPA scenarios (Tasks 5 to 7)
./demo --scenario new-items
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

`./check 1` to `./check 4` need no Docker. The other checks start their own Postgres with
Testcontainers, so Docker must be running for them. When you are finished: `docker compose down`.

## The three tools

### `./demo` — see what happens

Runs one scenario and prints every call it makes and what that call returned, then a `RESULT:`
line. The database scenarios start the real application against the Postgres from `compose.yaml`
and put the data back to the same three products first, so every run starts from the same state.
If Postgres is not running, they say so and tell you how to start it.

```
./demo                                  no-equals: two equal-looking Skus
./demo --scenario mutable               one scenario per problem, see the list below
./demo --help
```

| Scenario | Needs Docker | What goes wrong | Tasks |
|---|---|---|---|
| `no-equals` | no | `Sku` has no `equals`: two Skus with the same code are two keys | 1, 2 |
| `equals-only` | no | `Money` has `equals` but no `hashCode`: a `HashSet` keeps both of two equal amounts | 1, 2, 3 |
| `mutable` | no | a `CartLine` changes while it is in a `HashSet`: `contains` and `remove` cannot find it | 1, 4 |
| `record` | no | a record keeps the caller's list: the caller changes it and the `Map` key is lost | 4 |
| `new-items` | yes | two new line items, both with id `null`, are "equal": one is never saved | 5, 6 |
| `remove-item` | yes | the save assigns the id, the `hashCode` changes, and `remove` cannot find the item | 5, 6 |
| `lazy` | yes | an all-fields `hashCode` reads a lazy collection: a query per product, or `LazyInitializationException` | 7 |
| `proxy` | yes | a product and a Hibernate proxy of the same row are not equal | 7 |

### `./inspect` — look inside the `HashSet`

A `HashSet` is a table of buckets. `./inspect` reads the real table (with reflection) and prints,
for every element, the bucket it sits in, the hash it had **when it was added**, the hash it has
**now**, and the bucket a lookup would go to today. Then it walks one lookup step by step: which
bucket, which hashes were compared, when `equals` was called.

For the database scenarios it also prints the rows in `line_item` next to the objects in the
order's `Set`, and the persistence context: every entity Hibernate holds for the transaction, and
whether it is a real object or a proxy.

```
./inspect                               equals-only: two equal amounts in two buckets
./inspect --scenario collision          "Aa" and "BB": same hash, not equal
./inspect --scenario mutable            the same list of scenarios as ./demo, plus collision
./inspect --scenario remove-item
./inspect --scenario proxy
```

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way (`*Test` are unit tests in plain Java,
`*IT` are integration tests against a Postgres started by Testcontainers).

The tests are the acceptance criteria. **Never edit, delete or disable a test.** None of them
measures time: they check what `equals`, `hashCode`, the `Set` and the database say.

## The code

```
start/src/main/java/com/amigoscode/equality/
├── value/
│   ├── Sku.java              a product code. No equals, no hashCode (Task 2)
│   ├── Money.java            amount + currency. equals, no hashCode (Task 2)
│   └── Bundle.java           a record used as a Map key (Task 4)
├── cart/
│   ├── CartLine.java         SKU + quantity, quantity in hashCode (Task 4)
│   └── Cart.java             a HashSet of lines. Nothing to change here
├── order/
│   ├── Order.java            @OneToMany Set<LineItem>, orphanRemoval. Nothing to change here
│   ├── LineItem.java         equals and hashCode on the generated id (Task 5)
│   └── OrderService.java     placeOrder: save, then drop out-of-stock lines. Nothing to change here
├── product/
│   ├── Product.java          all-fields equals and hashCode, lazy tags (Task 7)
│   └── Tag.java              no equals: Object identity. Exhibit, do not fix
├── db/                       resetting the data, recording SQL. Nothing to change here
└── demo/                     the demo and inspect tools. Nothing to change here
```

Every class you change has a `TODO Task N` comment at the line that matters.

The data: three products (`KEYBOARD-01`, `MOUSE-01`, and `HEADSET-01`, which is out of stock),
three tags, and no orders. `./demo`, `./inspect` and every integration test put it back first.

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same eight tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: equal-looking objects that are not equal, and an object lost in a `HashSet` | `./check 1` (passes: it documents the cause) |
| 2 | Fix the value objects: `Sku` and `Money` | `./check 2` |
| 3 | Inspect the hash table: buckets, the contract, collisions | `./check 3` (passes: it documents the contract) |
| 4 | Fix the keys that change: `CartLine` and the `Bundle` record | `./check 4` |
| 5 | Fix the line items: an entity whose id the database assigns | `./check 5` (Docker) |
| 6 | Inspect the persistence context: one object per row, and where that stops | `./check 6` (passes: it documents the guarantee) |
| 7 | Fix the product: all-fields equals, lazy loading and proxies | `./check 7` (Docker) |
| 8 | Compare the patterns, and pick one for each class | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 34 of 34.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**The contract.** If `a.equals(b)`, then `a.hashCode() == b.hashCode()`. The reverse is not
required: different objects may share a hash. A `HashSet` uses the hash to pick a bucket and calls
`equals` only on what it finds there. And the hash of an object must not change while it is in the
set, because the set never moves it.

| Class | Bug | Fix | Task |
|---|---|---|---|
| `Sku` | no `equals`: `Object.equals` is `==` | a record (`record Sku(String code)`), or `equals` and `hashCode` on `code` | 2 |
| `Money` | `equals` without `hashCode`: equal objects in different buckets | `hashCode` on the same fields as `equals` | 2 |
| `CartLine` | the quantity is in `hashCode` and changes while the line is in the set | `equals` and `hashCode` on the SKU only | 4 |
| `Bundle` | a record holding the caller's `ArrayList`: the caller changes it | `skus = List.copyOf(skus)` in the compact constructor | 4 |
| `LineItem` | `Objects.hash(id)`: every new item is "equal", and the hash changes when the id is assigned | equal only if both ids are non-null and the same; a constant `hashCode`; `instanceof` and `getId()` | 5 |
| `Product` | every field: loads the lazy tags, fails when detached, changes with the price, `getClass()` fails on a proxy | the business key: `@NaturalId sku`, `instanceof`, `other.getSku()` | 7 |

**Two patterns for entities, and when to use which.**

| | Business key (`Product.sku`) | Generated id + constant `hashCode` (`LineItem`) |
|---|---|---|
| Needs | A unique, immutable, always-set field | Nothing |
| New object (no id yet) | Equal to the saved one with the same key | Equal only to itself |
| Big `HashSet` | Normal speed | One bucket: every lookup walks all of them |
| On a proxy | `getSku()` loads the row | `getId()` does not |
| Use it when | The entity has a natural key: SKU, ISBN, email, IBAN | It does not: order lines, events, log entries |

Not overriding at all (`Object.equals`, like `Tag`) is also correct, as long as you never compare
objects from two different transactions: inside one persistence context Hibernate gives you one
Java object per row.

</details>
