# Interview Tasks — Caching with Redis

> **In `start/`, `./check` FAILS on purpose: 13 of 28 checks pass.** Tasks 2, 4, 5, 6, 7 and 8 turn
> the other 15 green. Tasks 1, 3 and 9 are inspection tasks: you run things, look, and answer
> questions. Some checks of Tasks 4 and 8 pass now only because nothing is cached yet. Expect Task 2
> to turn them red.

Do the tasks in order. A green test tells you the fix works; the inspection steps tell you **why**,
and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Keep the constructors of
`ProductController` and `ProductService` as they are: the baseline tests build them. Do not touch
`SlowProductSource`: it is the slow thing you are protecting, not the thing you fix. Everything you
need is already in `pom.xml`.

---

## Task 1: See Every Request Pay for the Slow Source (10 min)

**Story:** *The product page takes over 200 ms, and the most popular products are opened thousands
of times an hour. Before you add anything, measure what one request costs and what it is spent on.*

**Steps:**
1. `docker compose up -d`, then `./demo`. How many of the 20 requests called the slow source? How
   long did each one take?
2. Open `SlowProductSource` and `ProductService.findById`. What does one request do?
3. `./demo --requests 50 --delay-ms 500`. How does the total time grow?
4. `./inspect`. What is in Redis? Redis is running: why is it empty?
5. `./demo --scenario basket`. The basket shows 3 products. How many calls to the slow source per
   basket?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can say how many times the slow source is called for N requests, and why
- [ ] You can say what would have to be true about a product for a cache to be safe for it
- [ ] You can name one thing a cache would make worse

**Hints:**
- The price of a product changes a few times a day. It is read thousands of times an hour

---

## Task 2: Cache Products in Redis, as JSON (25 min)

**Story:** *Cache the product page in Redis. Somebody on the team will want to look at what is in
Redis during an incident, so it has to be readable. Change `CacheConfig` and `ProductService`.*

**Acceptance Criteria** (`./check 2`)
- [ ] Caching is switched on and backed by a `RedisCacheManager` — `CacheIT.theCacheIsRedis`
- [ ] 5 GETs for product 1 call the slow source once — `CacheIT.repeatedReadsHitTheCache`
- [ ] Every product has its own entry — `CacheIT.eachProductIsCachedSeparately`
- [ ] Product 1 is stored under the key `products::1` — `CacheIT.theKeyIsTheCacheNameAndTheId`
- [ ] The value in Redis is readable JSON with the name and price, not Java serialization bytes
      — `CacheIT.theValueIsJson`
- [ ] An unknown product is a 404 every time and leaves nothing in Redis
      — `CacheIT.anUnknownProductIsNotCached` (already passing: keep it that way)
- [ ] `./demo` prints `RESULT: OK` with 1 call to the slow source

**Hints:**
- Two annotations are enough to get something cached. Run `./demo` straight after adding them, and
  read the `Cause:` line
- The quick fix for that error works. Look at what it stored with `./inspect` before you keep it
- Spring Boot builds the `RedisCacheManager` for you. A `RedisCacheManagerBuilderCustomizer` bean
  lets you give one cache its own `RedisCacheConfiguration`
- Spring Data Redis 4 has `JacksonJsonRedisSerializer`, for one known type

**Then inspect:** `./inspect`. How many bytes is the entry now? What is its TTL? Run `./check`: which
checks of Task 4 and Task 8 were green before your change and are red now?

---

## Task 3: Inspect the Cache, and Watch It Go Stale (15 min)

**Story:** *The cache is live and the product page is fast. On the first day the back office lowers
a price, and the shop keeps showing the old one. Find out what is in Redis and why.*

**Steps:**
1. `./demo --scenario update`. Which step returned which price? Which steps called the slow source?
2. `./inspect`. Find product 1 in both tables. What does Postgres say, what does Redis say?
3. Read `ProductService.changePrice`. What does it change, and what does it not know about?
4. Look at the `ttl` column. If nothing changes in the code, when will the shop show the right
   price?
5. Somebody runs `update product set price = 70.00 where id = 2` straight in the database. Can any
   annotation in your code fix that case?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain why the cache and the database disagree
- [ ] You can explain why a TTL alone is not the fix, and why you still want one
- [ ] You can name two ways a price can change without `changePrice` being called

---

## Task 4: Fix the Stale Price After an Update (20 min)

**Story:** *When the price changes, the cached copy has to go. Fix `ProductService.changePrice`.*

**Acceptance Criteria** (`./check 4`)
- [ ] After `PUT` a new price, `GET` returns it — `StaleDataIT.getReturnsTheNewPrice`
- [ ] After the `PUT`, Redis no longer holds the old price — `StaleDataIT.redisDoesNotKeepTheOldPrice`
- [ ] Changing product 1 does not empty the whole cache — `StaleDataIT.otherProductsStayCached`
- [ ] The entry is removed after the new price is committed, so a `GET` in between cannot put the
      old price back — `StaleDataIT.evictionHappensAfterTheCommit`
- [ ] `./demo --scenario update` prints `RESULT: OK`

**Hints:**
- `@CacheEvict` and `@CachePut` both pass. Be ready to say which one you chose and why
- `changePrice` is `@Transactional`. When does the commit happen, and when does your eviction?
- Try `beforeInvocation = true` once and run `./check 4`. The demo says OK. Why does the test not?

**Then inspect:** `./demo --scenario update` and `./inspect`. Which step called the slow source now?
How many keys are in Redis, and what is in `PRICE CHANGES`?

---

## Task 5: Fix the Cache That the Basket Skips (15 min)

**Story:** *The product page is fast, but the basket page still takes over 600 ms, every time, even
for products that are in the cache. Find out why. Do not cache the basket as a whole.*

**Acceptance Criteria** (`./check 5`)
- [ ] A basket of products 1, 2 and 3, asked for twice, loads each product once
      — `SelfInvocationIT.theBasketIsCached`
- [ ] A product cached by the product page is not loaded again by the basket
      — `SelfInvocationIT.theBasketUsesWhatTheProductPageCached`
- [ ] What the basket loaded is cached for the product page too
      — `SelfInvocationIT.theProductPageUsesWhatTheBasketCached`
- [ ] `./demo --scenario basket` prints `RESULT: OK`
- [ ] The baseline is still green (`./check`)

**Hints:**
- `./demo --scenario basket` first. Product 1 is in Redis. Did the basket even look?
- Read `ProductService.findAll`. Who calls `findById` there, and is that caller the Spring proxy?
- [`../01-transactional`](../01-transactional) has the same bug with `@Transactional`
- Two fixes work here: call `findById` from another bean, or inject the proxy into
  `ProductService`. Which one would you choose in a real codebase?

---

## Task 6: Give Cached Products a TTL (15 min)

**Story:** *A supplier changes a price through a nightly SQL import, which never calls the API.
Those prices stay wrong in the shop for ever. Cached products must expire after
`catalogue.cache.products-ttl` (10 minutes). Change `CacheConfig`.*

**Acceptance Criteria** (`./check 6`)
- [ ] Redis reports a TTL of more than 0 and at most 10 minutes for `products::1`
      — `TtlIT.entriesHaveATtl`
- [ ] The TTL comes from `catalogue.cache.products-ttl`, not from a number in the code
      — `ShortTtlIT.theTtlIsConfigured`
- [ ] Once the entry expires, the next `GET` loads the product again and sees a price that was
      changed straight in the database — `ShortTtlIT.anExpiredEntryIsLoadedAgain`

**Hints:**
- `RedisCacheConfiguration` has a method for it
- `spring.cache.redis.time-to-live` looks like the answer. Try it and run `./inspect`. Why does it
  not apply to your `products` cache?

**Then inspect:** `./demo --requests 1 --ttl 15`, then `./inspect --watch`. Watch the `ttl` column.
What happens at 0? What does the next request cost?

---

## Task 7: Fix the Cache Stampede (25 min)

**Story:** *Product 1 is on the home page. Every 10 minutes its entry expires, and in that moment
hundreds of requests miss the cache together and all of them run the expensive query. The database
team calls it a thundering herd. Make sure only one request loads a missing product.*

**Acceptance Criteria** (`./check 7`)
- [ ] 10 requests for a product that is not cached call the slow source once
      — `StampedeIT.onlyOneRequestLoads`
- [ ] All 10 get the product — `StampedeIT.everybodyGetsTheProduct` (already passing)
- [ ] While a product loads, the lock is a key in Redis (`products~lock`), so other instances of the
      application wait for it too — `StampedeIT.theLockLivesInRedis`
- [ ] The lock has a TTL, so an instance that dies while loading cannot block the cache for ever
      — `StampedeIT.theLockExpires`
- [ ] `./demo --scenario stampede` prints `RESULT: OK`

**Hints:**
- `./demo --scenario stampede` first. Then add the textbook answer, `sync = true`, and run it again.
  What changed?
- `sync = true` asks the cache to load a missing entry only once. Whether it does is up to the
  cache. Look at `RedisCacheWriter`: there are two kinds
- `RedisCacheWriter.create(connectionFactory, writer -> ...)` and `RedisCacheManagerBuilder.cacheWriter`
- The default lock never expires

**Then inspect:** `./demo --scenario stampede` again and read the line for product 2. It was cached
the whole time: why did it take as long as the load? Then `./demo --scenario stampede --delay-ms 5000`
with `./inspect --watch` in a second terminal: find the lock key and its TTL. What happens if a load
takes as long as the lock's TTL? (`--delay-ms 10000` answers it, slowly.)

---

## Task 8: Keep the Shop Up When Redis Is Down (15 min)

**Story:** *Redis is restarted for an upgrade, and for 30 seconds every product page is a 500. The
cache was supposed to make the shop faster, not to become something it cannot live without. Change
`CacheConfig`.*

**Acceptance Criteria** (`./check 8`)
- [ ] With Redis unreachable, `GET` still returns the product, from the slow source
      — `RedisDownIT.readsStillWork`
- [ ] With Redis unreachable, `PUT` still changes the price — `RedisDownIT.writesStillWork`
      (green since the start: keep it that way)
- [ ] `./demo --scenario redis-down` prints `RESULT: OK`
- [ ] `./check` prints 28 passes and no failures

**Hints:**
- `./demo --scenario redis-down` first. Read the `Cause:` line
- Spring's cache abstraction lets you decide what happens when the cache itself fails: look for
  `CacheErrorHandler`, and how `CachingConfigurer` provides one
- Spring already ships an implementation that logs and carries on

**Then inspect:** what happens to the slow source, and to the database behind it, while Redis is
down? Why does the `PUT` work even without your change, and what does that mean for the cached price
when Redis comes back?

---

## Task 9: Compare, and Decide What to Cache (15 min)

**Story:** *"So we should cache everything?" is the interview question. Collect the numbers, then
give the honest answer.*

**Steps:**
1. In `solution/` (or your finished `start/`) run each scenario and note calls to the slow source
   and time taken: `./demo`, `./demo --scenario basket`, `./demo --scenario stampede`,
   `./demo --scenario stampede --requests 100`, `./demo --scenario redis-down`.
2. Compare with the same scenarios in a fresh copy of `start/`.
3. For each, say what could be wrong in the answer the user got, and for how long at most.
4. Which of these would you cache, and for how long? A product's name and price. A customer's
   basket. The stock level on a product page. The stock level checked when an order is placed. A
   user's account balance. The list of product categories.
5. Two instances of the application run behind a load balancer. Which of your fixes still work,
   and which assumptions break?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can say what a cache costs in correctness, not only what it saves in time
- [ ] You can explain cache-aside, and how it differs from write-through
- [ ] You can name data you would never cache, and say why
- [ ] You can say what `sync = true` does on Redis, and what it costs with the locking writer

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- How does `@Cacheable` work? (Spring wraps the bean in a proxy. Before the method runs, the proxy
  computes a key from the arguments and asks the cache. On a hit it returns the cached value and the
  method does not run at all. On a miss it runs the method and stores the result. Nothing happens
  without `@EnableCaching`, and nothing happens when the method is called from inside the same
  object.)
- What does Redis hold for `@Cacheable("products")` on `findById(1)`? (A string key `products::1`:
  the cache name, two colons, the key. The value is whatever the value serializer produced. With
  Spring Boot's defaults that is Java serialization: the class must be `Serializable`, the bytes
  are unreadable, other languages cannot read them, and renaming or changing the class breaks the
  entries already stored. Configure JSON.)
- A user changes a price and the shop still shows the old one. Why? (The cache is a copy. Nothing
  told it that the original changed. Remove the entry when you change the data (`@CacheEvict`), or
  write the new value (`@CachePut`). And give every entry a TTL, for the changes your code never
  sees: a SQL script, another service, a missed eviction.)
- `@CacheEvict` or `@CachePut`? (Evict by default. It is simple and the next read loads the
  current value. `@CachePut` saves that one slow read, but it stores what the update method
  returned, which must be exactly what a read would return, and two concurrent updates can write
  to the cache in a different order than they committed, leaving the older value cached.)
- When must the eviction happen, before or after the commit? (After. If you evict first, a reader
  can miss the cache, read the database before your commit, still see the old value, and put it
  back in the cache, where it stays until the TTL. Even after the commit there is a smaller window:
  a reader that loaded the old value just before the commit and writes it just after your
  eviction. TTLs bound that window.)
- Why does `@Cacheable` do nothing when another method in the same class calls it? (The annotation
  works through the proxy around the bean. `this.findById()` is a plain Java call on the object
  inside the proxy, so no caching code runs. Call it from another bean, inject the proxy, or use
  AspectJ weaving. The same is true for `@Transactional` and `@Async`.)
- What is a cache stampede? (A popular entry expires and many requests miss at the same moment.
  All of them go to the slow source for the same value, which can overload the database exactly
  when traffic is highest. Fixes: let one request load while the others wait (a lock, or
  `sync = true` on a cache that honours it), refresh hot entries before they expire, and add random
  jitter to TTLs so many entries do not expire together.)
- Does `@Cacheable(sync = true)` fix it on Redis? (Only with a locking cache writer. `sync = true`
  calls `Cache.get(key, loader)`, and Spring Data Redis's default writer does not lock, so every
  request still loads. With `RedisCacheWriter` in locking mode the lock is a key in Redis, so it
  works across instances, but it locks the whole cache, not one key: while one product loads,
  reads of every other product in that cache wait too. And the lock needs a timeout, or a crashed
  instance blocks the cache for ever.)
- What if Redis is down? (By default every cache operation throws, so every request fails, even
  though the data is right there in the database. A `CacheErrorHandler` that logs and carries on
  turns a cache failure into a miss: the application gets slower and keeps working. Then check the
  database can take the full load without a cache, and that a missed eviction cannot leave a stale
  value behind when Redis returns. That is one more reason for a TTL.)
- What would you not cache? (Anything where a stale answer causes real damage: an account balance,
  the stock checked when an order is placed, permissions. Anything per user, unless the user is
  part of the key and you are sure about it: a key that forgets the user shows one customer's data
  to another. And anything that is cheap to compute anyway.)
- Cache-aside or write-through? (Cache-aside, which is what `@Cacheable` does: the application
  reads the cache, and on a miss loads from the database and fills the cache. Writes go to the
  database and invalidate the cache. Write-through writes every change to the cache and the
  database together, so reads are always warm, at the cost of writing data nobody may read. Most
  Spring applications use cache-aside with eviction.)
- Local cache or Redis? (A local cache, such as Caffeine, is faster and needs no network, but every
  instance has its own copy: an eviction on one instance does not reach the others. Redis is
  shared, so an eviction is seen by everyone, at the cost of a network call and one more thing that
  can be down. Many systems use both: a short local cache in front of Redis.)

## Tips for Interviewers

- The most common weak answer is "I would add `@Cacheable`". Ask what is stored, under which key,
  for how long, and what happens on an update. Most candidates have never looked inside Redis.
- Ask the candidate to predict the result of `./demo --scenario update` after Task 2, before
  running it. A strong candidate says "stale" without running anything.
- In Task 4, ask when the eviction happens relative to the commit. A candidate who says "it does
  not matter" should be shown `beforeInvocation = true` failing the ordering check while the demo
  says OK.
- In Task 5, a candidate who caches the whole basket under its list of ids has hidden the bug, not
  fixed it. Ask what happens to that entry when one product's price changes.
- In Task 7, the textbook answer (`sync = true`) does not work on Redis's default writer. Ask the
  candidate how they would find that out. "Run it and count the calls" is the answer.
- For senior candidates: per-key locking instead of a cache-wide lock, refresh-ahead and
  probabilistic early expiration, TTL jitter, caching nulls to stop requests for ids that do not
  exist (and what it costs), versioned keys so a deploy that changes the JSON does not read old
  entries, and what the cache does during a Redis failover.
