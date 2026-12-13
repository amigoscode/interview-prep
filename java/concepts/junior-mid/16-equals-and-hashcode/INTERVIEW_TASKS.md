# Interview Tasks — equals and hashCode

> **In `start/`, `./check` FAILS on purpose: 14 of 34 checks pass.** Tasks 2, 4, 5 and 7 turn the
> other 20 green. Tasks 1, 3, 6 and 8 are inspection tasks: you run things, look, and answer
> questions.

Do the tasks in order. Every fix is followed by an inspection task: a green test tells you the fix
works, the inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Tasks 1 to 4 are plain Java and need no Docker. Before Task 5: `docker compose up -d`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not add Lombok: write every
`equals` and `hashCode` by hand, so you know what Lombok would have written. Do not fix `Tag`: it
stays on `Object.equals` so you can compare against it.

---

## Task 1: See It Break (10 min)

**Story:** *The price service cannot find the price of `KEYBOARD-01`, although it is in the map.
The basket shows the same amount twice. And a customer cannot remove a keyboard from the cart after
changing its quantity. Before you change anything, reproduce all three.*

**Steps:**
1. `./demo`. Two `Sku`s with the same code: what does `equals` say? What does `prices.get(b)`
   return, and why is `List.contains` no better?
2. `./demo --scenario equals-only`. `Money` has an `equals`. Which calls work and which do not?
   What does `List.contains` know that `HashSet` does not?
3. `./demo --scenario mutable`. Write down the `hashCode` before and after `changeQuantity(3)`.
   Is the line in the cart or not? How can the same object be in a `HashSet` twice?
4. Open `Sku`, `Money` and `CartLine`. For each one, say which methods it inherits from `Object`
   and which it overrides.
5. `./inspect` and `./inspect --scenario mutable`. Keep the output (copy it into a file): Task 3
   compares it with what the same commands print after your fixes.

**Acceptance Criteria** (`./check 1`, already passing: these tests document the cause)
- [ ] You can say what `Object.equals` and `Object.hashCode` do
- [ ] You can explain why `List.contains` works for `Money` and `HashSet.add` does not
- [ ] You can explain how one object ends up in a `HashSet` twice
- [ ] `ObjectIdentityTest` passes

**Hints:**
- A `List` only calls `equals`. A `HashSet` calls `hashCode` first, and `equals` only sometimes
- `./check 1` contains a test that counts the `equals` calls a `HashSet` makes

---

## Task 2: Fix the Value Objects (15 min)

**Story:** *A SKU is a value: `KEYBOARD-01` is `KEYBOARD-01`, whichever object holds it. The same
goes for 89.00 EUR. Make `Sku` and `Money` behave like values in every collection.*

**Acceptance Criteria** (`./check 2`)
- [ ] Two Skus with the same code are equal and have the same `hashCode` — `SkuTest.sameCodeIsEqual`
- [ ] `list.contains` and `map.get` find an equal Sku — `SkuTest.lookupsFindAnEqualSku`
- [ ] A `HashSet` keeps one of two equal Skus — `SkuTest.setKeepsOne`
- [ ] A Sku is not equal to another code, to `null` or to a `String` — `SkuTest.notEqualToOtherThings`
      (already passing: keep it that way)
- [ ] Equal `Money` has equal hash codes, also `10.5` and `10.50` — `MoneyTest.equalMoneyHasEqualHashCodes`
- [ ] `HashSet` and `HashMap` agree with `Money.equals` — `MoneyTest.hashCollectionsAgreeWithEquals`
- [ ] `./demo` and `./demo --scenario equals-only` print `RESULT: OK`

**Hints:**
- One of the two classes can stop being a class
- `hashCode` must use the same fields as `equals`, no more
- Why does the `Money` constructor call `setScale(2)`? What would `new BigDecimal("10.5").equals(new BigDecimal("10.50"))` say?

---

## Task 3: Inspect the Hash Table (15 min)

**Story:** *The tests are green. Now show what a `HashSet` really does with your objects.*

**Steps:**
1. Take the `./inspect` output you kept in Task 1. In which buckets are the two `Money` objects?
   When `contains(c)` runs, which bucket does it look in, and is `equals` called at all?
2. Run `./inspect` again, with your fix. How many elements now? Which line of the lookup calls
   `equals`?
3. `./inspect --scenario collision`. `"Aa"` and `"BB"` have the same hash. Where are they? What
   happens during `contains("BB")`?
4. In the `./inspect --scenario mutable` output from Task 1, compare "hash when added" with
   "hashCode() now" for the keyboard. Where does the lookup go, and what does it find there?
5. A table has 16 buckets. Your hash codes are 32-bit numbers. How does `HashMap` get from one to
   the other? (Read `Buckets.bucketOf`.)

**Acceptance Criteria** (`./check 3`, already passing: these tests document the contract)
- [ ] You can state the contract in two sentences: what equal objects must have, and what the same
      hash does not mean
- [ ] You can explain why a lookup with the wrong hash never even calls `equals`
- [ ] You can explain why a constant `hashCode` is legal and still a bad idea for a big set
- [ ] You can say why a `HashSet` does not notice that an element's hash changed

---

## Task 4: Fix the Keys That Change (20 min)

**Story:** *Two more ways to lose a key. A cart line's quantity changes while it is in the cart.
And the bundle price table loses "Desk set" after somebody reuses a list. Fix `CartLine` and
`Bundle` so that nothing a caller does can change their hash while they are in a set or a map.*

**Acceptance Criteria** (`./check 4`)
- [ ] After the quantity changes the cart still contains the line, and remove takes it out
      — `CartLineTest.stillFoundAfterTheQuantityChanges`
- [ ] Adding the same line again does not put it in the cart twice — `CartLineTest.notAddedTwice`
- [ ] `hashCode` does not change with the quantity — `CartLineTest.hashCodeDoesNotChange`
- [ ] Two bundles with the same name and SKUs are equal — `BundleTest.recordsWriteEqualsAndHashCode`
      (already passing: the record writes it)
- [ ] Changing the caller's list does not change the bundle, and its price is still found
      — `BundleTest.theCallersListCannotChangeTheBundle`
- [ ] `skus()` cannot be changed — `BundleTest.skusCannotBeChanged`
- [ ] A record with an array is compared by identity — `BundleTest.arraysInRecordsCompareByIdentity`
      (already passing: it documents the trap)
- [ ] `./demo --scenario mutable` and `./demo --scenario record` print `RESULT: OK`
- [ ] `./inspect --scenario mutable` shows no `WRONG BUCKET`

**Hints:**
- What makes a cart line *this* line? Could the cart hold two lines for the same SKU?
- A record's fields are `final`. A `final` field that points at an `ArrayList` is not immutable
- A record can have a compact constructor: `public Bundle { ... }`

---

## Task 5: Fix the Line Items (20 min)

**Story:** *Two bug reports from production. "I ordered a keyboard and a mouse, the confirmation
shows only the keyboard." And "the headset was out of stock and removed from my order, and I was
still charged for it." Both orders were placed by `OrderService.placeOrder`. Fix `LineItem`.
Leave `OrderService` as it is.*

`docker compose up -d` first.

**Acceptance Criteria** (`./check 5`)
- [ ] Two new items added before the save are both saved — `LineItemIT.twoNewItemsAreBothSaved`
- [ ] An out-of-stock line removed after the save is deleted — `LineItemIT.removedAfterTheSave`
- [ ] An item is still found in `order.getItems()` after the save gave it an id
      — `LineItemIT.stillFoundAfterTheIdIsAssigned`
- [ ] The same row loaded in two transactions gives two equal objects
      — `LineItemIT.sameRowInTwoTransactionsIsEqual` (already passing: keep it that way)
- [ ] An item is equal to a Hibernate proxy of the same row, without loading the row
      — `LineItemIT.equalToItsProxyWithoutLoadingIt`
- [ ] `./demo --scenario new-items` and `./demo --scenario remove-item` print `RESULT: OK`

**Hints:**
- Run both demo scenarios first, and `./inspect --scenario remove-item`: keep that output for
  Task 6. What is the id of a `LineItem` before the save? And after?
- `Objects.equals(null, null)` is `true`
- A line item has no business key: the same product can be ordered twice in two lines. What is
  left that never changes while the item is in the `Set`?
- `getClass()` of a Hibernate proxy is not `LineItem.class`

---

## Task 6: Inspect the Persistence Context (15 min)

**Story:** *Why do so many entities get away with no `equals` at all? And where does that stop?*

**Steps:**
1. Take the `./inspect --scenario remove-item` output you kept in Task 5, from before your fix.
   Read step 2: which bucket is the item in, and which bucket does `remove` look in? Read step 3:
   which SQL did the flush send? Which rows are left?
2. The same in your fixed version. What changed in the bucket table? Which SQL did the flush send?
3. `./inspect --scenario new-items`. Which hash do the two items have, before and after the save?
   (In `start/` the same command shows one element before the save, and after it one item with an
   id and one with `null`, and only one of them in the persistence context.)
4. Open `PersistenceContextIT`. `Tag` has no `equals`. Why does
   `keyboard.getTags().contains(gamingNow)` work and `contains(gamingFromEarlier)` not?
5. `./inspect --scenario proxy`. Which entity is a proxy? Which calls send SQL, which do not? Why is
   the field `proxy.sku` still `null` after the row is loaded?

**Acceptance Criteria** (`./check 6`, already passing: these tests document the guarantee)
- [ ] You can say what Hibernate guarantees about Java objects and rows inside one transaction
- [ ] You can name two ways an entity reaches you from outside that guarantee (another transaction,
      a cache, a detached object, an HTTP session, a test)
- [ ] You can explain why `Object.equals` is enough for `Tag`, and when it would stop being enough
- [ ] You can say what a Hibernate proxy is, and which methods on it load the row

---

## Task 7: Fix the Product (20 min)

**Story:** *Somebody generated `equals` and `hashCode` for `Product` with every field ticked "to be
safe": the same fields Lombok's `@Data` would use. Since then, a report that puts products in a
`Set` sends hundreds of extra queries, a batch job dies with `LazyInitializationException`, and the
"is the featured product in this order?" check is always false. Fix `Product`.*

**Acceptance Criteria** (`./check 7`)
- [ ] Putting loaded products in a `HashSet` sends no SQL — `ProductIT.hashingSendsNoSql`
- [ ] Products from a finished transaction can be put in a `HashSet` — `ProductIT.hashingWorksAfterTheTransaction`
- [ ] A product equals a proxy of the same row, both ways — `ProductIT.equalToItsProxyBothWays`
- [ ] The products of an order (proxies) contain the catalogue's product — `ProductIT.foundAmongTheProductsOfAnOrder`
- [ ] A new product is still found in its `HashSet` after the save — `ProductIT.stillFoundAfterTheIdIsAssigned`
- [ ] A price change does not change `hashCode` — `ProductTest.priceChangeDoesNotLoseIt`
- [ ] `./demo --scenario lazy` and `./demo --scenario proxy` print `RESULT: OK`
- [ ] All earlier checks still pass (`./check`)

**Hints:**
- Run both demo scenarios. Which field makes the extra queries? Which line makes `equals` false
  before it compares anything?
- A product has something a line item does not: a key the business already uses, unique, known
  before the save, never changed
- On a proxy, `other.sku` and `other.getSku()` are not the same thing. Try both
- Hibernate has an annotation that says "this column is the business key and it never changes"

---

## Task 8: Compare the Patterns (15 min)

**Story:** *"How do you write `equals` and `hashCode` for an entity?" is the interview question.
There are three good answers and the right one depends on the class. Collect the evidence, then
answer for every class in this project.*

**Steps:**
1. For each of `Sku`, `Money`, `CartLine`, `Bundle`, `Order`, `LineItem`, `Product` and `Tag`, write
   down: which fields `equals` uses, and why it is safe for that class.
2. `./inspect --scenario new-items` in your fixed version. Where do the two line items sit? What
   would a `HashSet` of 100,000 line items cost on every `contains`?
3. Change `LineItem.equals` to use `other.id` instead of `other.getId()` and run `./check 5`. Which
   test fails, and why? Put it back.
4. Change `Product.equals` to `getClass() != o.getClass()` (keep the rest). Run `./check 7`. Then try
   `Hibernate.getClass(this) != Hibernate.getClass(o)`. Which tests pass now, and what does
   `./inspect --scenario proxy` say `Hibernate.getClass` costs? Put `instanceof` back.
5. Why does `Order` not override `equals` at all, and is that a problem?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can give the three ways to write `equals` for an entity, and when each is right
- [ ] You can explain the cost of the constant `hashCode`, and why it is usually acceptable
- [ ] You can explain why entity `equals` must use getters and `instanceof` (or `Hibernate.getClass`)
- [ ] You can say why a business key must be immutable, and how Hibernate enforces it

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is the contract between `equals` and `hashCode`? (If two objects are equal according to
  `equals`, they must return the same `hashCode`. The reverse is not required: two different
  objects may have the same hash. Also, `hashCode` must return the same value as long as the fields
  `equals` uses do not change.)
- What happens if you override `equals` but not `hashCode`? (Equal objects get different identity
  hash codes, so they land in different buckets. A `HashSet` keeps both, and `HashMap.get` with an
  equal key returns `null`. A `List` still works, because it only calls `equals`. That is why the
  bug often survives the first tests.)
- And `hashCode` without `equals`? (Equal objects land in the same bucket, then `Object.equals`
  compares them with `==` and says no. Same result: duplicates and missed lookups.)
- Can two different objects have the same `hashCode`? (Yes. `"Aa"` and `"BB"` both hash to 2112.
  The set puts both in the same bucket and tells them apart with `equals`. Collisions only cost
  speed.)
- Why must a field in `hashCode` not change while the object is in a `HashSet`? (The set picks the
  bucket once, when the element is added, and never moves it. After the change, `contains` and
  `remove` compute a different hash, look in a different bucket, and do not find it. The object is
  still in the set, unreachable. Adding it again puts the same object in twice.)
- Do records solve this? (For value objects, mostly: a record writes `equals`, `hashCode` and
  `toString` from its components, and its fields are final. But it compares each component with
  that component's own `equals`. A `List` component can still be changed by whoever passed it in,
  so copy it with `List.copyOf`. An array component is compared with `==`, so two records with
  equal arrays are not equal: use a `List`, or override `equals` and `hashCode` with
  `Arrays.equals` and `Arrays.hashCode`.)
- Why is an `equals` on the generated id wrong for a JPA entity? (Before the save the id is
  `null`. With `Objects.equals(id, other.id)` every new entity is equal to every other new entity,
  so a `Set` keeps only one. And the id is assigned during the save, so `Objects.hash(id)` changes
  while the entity is in a `Set`, and it is lost there: `remove` returns `false` and
  `orphanRemoval` never deletes the row.)
- How do you write it then? (If the entity has a business key that is unique, always set and never
  changed, like a SKU or an ISBN: use only that, and mark it `@NaturalId`. If it has none: equal
  only when both ids are non-null and the same, and a `hashCode` that is the same for every
  instance, so it cannot change when the id is assigned. Or do not override at all, if objects
  from different transactions are never compared.)
- What is the cost of a constant `hashCode`? (Every instance lands in the same bucket, so a lookup
  compares with every element: O(n). For the dozens of items in one association that does not
  matter. For a `Set` of a million entities it does, and that is a sign you wanted a business key
  or a `Map` by id.)
- Why not Lombok's `@Data` or `@EqualsAndHashCode` on an entity? (It uses every field. That
  includes the generated id, so the hash changes on save; mutable fields like a price, so the hash
  changes on update; and lazy associations, so `hashCode` runs a query per entity, or throws
  `LazyInitializationException` outside a transaction. On a bidirectional association the two
  sides call each other's `hashCode` until `StackOverflowError`. If you use Lombok on entities, use
  `@Getter` and `@Setter` and write `equals` by hand, or `@EqualsAndHashCode(onlyExplicitlyIncluded = true)`
  with `@EqualsAndHashCode.Include` on the business key.)
- Why `instanceof` and not `getClass()`? (Hibernate returns a lazy reference as a proxy, a
  generated subclass such as `Product$HibernateProxy`. `getClass()` of the proxy is not
  `Product.class`, so a `getClass()` check says the same row is a different object.
  `instanceof Product` is true for the proxy. `Hibernate.getClass(o)` also works, but it loads the
  row to find the real class.)
- Why `other.getSku()` and not `other.sku`? (A proxy is an empty subclass instance: its own fields
  are never filled in, not even after the row is loaded. Only method calls are forwarded to the
  real object behind it. `other.sku` on a proxy is `null`.)
- Is `Object.equals` ever enough for an entity? (Yes, inside one persistence context: Hibernate
  guarantees one Java object per row there, so `==` and identity are correct. It stops working
  when objects from two transactions meet: a cached product, a detached entity merged back, an
  object kept in the HTTP session, an object from a test's setup transaction.)

## Tips for Interviewers

- The most common answer is the contract recited correctly and nothing else. Ask what a `HashSet`
  does on `contains`, in order. A candidate who knows the hash picks the bucket can derive every
  bug in this project from that.
- Ask the candidate to predict `./demo --scenario mutable` before running it, especially the last
  line: the same object in a `HashSet` twice surprises almost everyone.
- In Task 5, the usual first attempt is `id != null && id.equals(other.id)` with
  `hashCode = Objects.hash(id)`. It fixes the missing item and keeps the lost one. Ask what
  `hashCode` returns before and after the save.
- Ask why `LineItem` and `Product` use different patterns. "Because one has a business key and the
  other does not" is the answer that separates levels.
- For senior candidates: what does a constant `hashCode` cost, why is it acceptable here, and what
  would you do for an entity that is put in very large sets? What does `@NaturalId` give you beyond
  documentation (immutability checks, `bySimpleNaturalId`, the natural-id cache)?
