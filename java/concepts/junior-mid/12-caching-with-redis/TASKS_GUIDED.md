# Guided Tasks — Caching with Redis

The same nine tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

Timings will differ on your machine, and so will the TTLs you see in `./inspect`. The number of
calls to the slow source and the `RESULT` line should match.

**Before you start**

```bash
cd start
docker compose up -d
```

---

## Task 1: See Every Request Pay for the Slow Source

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Scenario: repeat | requests: 20 | slow source: 200 ms
The same product page is opened 20 times, one request after the other.

  Request  1     GET /api/products/1                <- 200 price 89.00              331 ms  slow source called
  Request  2     GET /api/products/1                <- 200 price 89.00              210 ms  slow source called
  Request  3     GET /api/products/1                <- 200 price 89.00              211 ms  slow source called
  Request  4     GET /api/products/1                <- 200 price 89.00              224 ms  slow source called
  Request  5     GET /api/products/1                <- 200 price 89.00              207 ms  slow source called
  ...
  Request 20     GET /api/products/1                <- 200 price 89.00              211 ms  slow source called

Requests:                  20
Calls to the slow source:  20
Time taken:                4328 ms (216 ms per request)

RESULT: NO CACHE. 20 requests, 20 calls to the slow source: every request paid the full 200 ms.
```

Twenty requests for the same product, with the same answer every time, and every one of them paid
the full 200 ms. `SlowProductSource` stands for an expensive query (a product joined with prices,
stock and reviews) or a call to another service. `ProductService.findById` calls it every time.

### Look at Redis

```bash
./inspect
```

```
REDIS localhost:6390 (0 keys)
  empty. Nothing has been cached.

POSTGRES NEXT TO THE CACHE
  id  name                 price_in_db  cached_as  price_in_cache  verdict
  --  -------------------  -----------  ---------  --------------  ----------
  1   Mechanical keyboard  89.00                                   not cached
  2   4K monitor           329.00                                  not cached
  3   USB-C dock           149.00                                  not cached
```

Redis is running and Spring Data Redis is on the classpath, and nothing uses them. Having Redis
available caches nothing.

### The basket

```bash
./demo --scenario basket
```

```
  Basket 1       GET /api/products?ids=1,2,3        <- 200 price 89.00, 329.00, 149.00   636 ms  slow source called 3 times
  ...
Calls to the slow source, basket (5 requests x 3 products): 15

RESULT: NOT CACHED. Nothing is cached yet: the product page and the basket call the slow source for every product, every time.
```

Three products, three slow calls, 600 ms per basket. Keep this number: it comes back in Task 5.

### Is this data safe to cache?

A product's name and price change a few times a day and are read thousands of times an hour. The
same answer, computed again and again: that is what a cache is for. What a cache costs you is that
for a while the answer can be **out of date**. The rest of this project is about that cost.

---

## Task 2: Cache Products in Redis, as JSON

### Step 1: switch caching on

In `CacheConfig`, add `@EnableCaching`:

```java
@Configuration
@EnableCaching
public class CacheConfig {
```

Import `org.springframework.cache.annotation.EnableCaching`. Without it, every cache annotation in
the project is ignored, silently.

In `ProductService`, annotate `findById`:

```java
@Cacheable(cacheNames = CacheConfig.PRODUCTS, key = "#productId")
public ProductView findById(long productId) {
    return source.load(productId);
}
```

Imports: `org.springframework.cache.annotation.Cacheable` and `com.amigoscode.caching.cache.CacheConfig`.
`key = "#productId"` is what Spring would
pick by itself for a method with one argument; writing it down makes the key obvious.

You did not configure Redis anywhere. Spring Boot sees `@EnableCaching` and a
`RedisConnectionFactory`, and builds a `RedisCacheManager`.

### Look before you go on

```bash
./demo --requests 3
```

```
  Request 1      GET /api/products/1                <- 500 Cannot serialize         281 ms  slow source called
  Request 2      GET /api/products/1                <- 500 Cannot serialize         208 ms  slow source called
  Request 3      GET /api/products/1                <- 500 Cannot serialize         213 ms  slow source called

RESULT: ERROR. 3 of 3 requests failed: 500 Cannot serialize
        Cause: IllegalArgumentException: DefaultSerializer requires a Serializable payload but received an object of type [com.amigoscode.caching.product.ProductView]
```

Worse than before: the slow source still runs, and then the request fails. The method worked; it
is storing the result that failed. Spring Boot's `RedisCacheManager` stores values with **Java
serialization** by default (`JdkSerializationRedisSerializer`), and Java serialization only
accepts classes that implement `Serializable`.

### Step 2: the quick fix

Make `ProductView` serializable (import `java.io.Serializable`):

```java
public record ProductView(long id, String name, BigDecimal price) implements Serializable {
```

`./demo` now says `RESULT: OK. 20 requests, 1 call to the slow source.` Run `./inspect` to see
what got stored:

```
REDIS localhost:6390 (1 key)
  key          ttl                 bytes  value
  -----------  ------------------  -----  ---------------------------------------------------------------------------
  products::1  -1 (never expires)  447    \xac\xed\x00\x05sr\x00*com.amigoscode.caching.product.ProductView\x00\x0...

POSTGRES NEXT TO THE CACHE
  id  name                 price_in_db  cached_as    price_in_cache  verdict
  --  -------------------  -----------  -----------  --------------  -------------------------------
  1   Mechanical keyboard  89.00        products::1  (not JSON)      cannot tell: Java serialization
```

- **The key** is `products::1`: the cache name, two colons, the key. Readable.
- **The value** is 447 bytes of Java serialization: `\xac\xed` is its magic number, followed by the
  full class name. Nobody can read it during an incident, no other language can use it, and if you
  rename `ProductView` or change its fields, every entry already in Redis fails to deserialize.
- **The TTL** is `-1`: this entry never expires. Remember that for Task 6.

```bash
./check 2
```

```
  [FAIL] Cache: the value in Redis is readable JSON with the name and price, not Java serialization bytes
           products::1 should be JSON like {"id":1,"name":"Mechanical keyboard","price":89.00}
           but Redis holds 447 bytes: \xac\xed\x00\x05sr\x00*com.amigoscode.caching.product.ProductView\x00\x00\x00\x00\x00\x00\...
  5 of 6 pass
```

### Step 3: JSON

Remove `implements Serializable` again: it is not needed any more. Then give the `products` cache
its own configuration in `CacheConfig`:

```java
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String PRODUCTS = "products";

    @Bean
    RedisCacheManagerBuilderCustomizer productsCache() {
        return builder -> builder.withCacheConfiguration(PRODUCTS, RedisCacheConfiguration.defaultCacheConfig()
                .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(ProductView.class))));
    }
}
```

Imports: `RedisCacheManagerBuilderCustomizer` (from `org.springframework.boot.cache.autoconfigure`),
`Bean`, `RedisCacheConfiguration`, `JacksonJsonRedisSerializer`,
`RedisSerializationContext.SerializationPair` and `ProductView`. Your IDE finds them.

- Spring Boot still builds the `RedisCacheManager`. The customizer bean changes the builder before
  it does, and `withCacheConfiguration` gives one cache its own settings.
- `JacksonJsonRedisSerializer` (Spring Data Redis 4, Jackson 3) reads and writes one known type.
  `GenericJacksonJsonRedisSerializer` stores the class name inside the JSON so one cache can hold
  any type; typed is simpler and does not let the JSON decide which class gets created.

### After

`./demo`, then `./inspect`:

```
RESULT: OK. 20 requests, 1 call to the slow source. The other 19 were answered from Redis.

REDIS localhost:6390 (1 key)
  key          ttl                 bytes  value
  -----------  ------------------  -----  ---------------------------------------------------
  products::1  -1 (never expires)  51     {"id":1,"name":"Mechanical keyboard","price":89.00}
```

51 readable bytes instead of 447. Request 1 still took the full 200 ms and more: a cache never
makes the first request faster. Requests 2 to 20 took about 5 ms.

### Check, and see what you broke

```bash
./check
```

```
Task 2: Cache products in Redis, as JSON
  6 of 6 pass
Task 4: Fix the stale price after an update
  ...
  [FAIL] Update: after PUT a new price, GET returns the new price
           Assertion condition defined as a Lambda expression in com.amigoscode.caching.StaleDataIT [price returned by GET]
           expected: 79.00
           but was: 89.00 within 3 seconds.
  ...
  1 of 4 pass
...
Task 8: Keep the shop up when Redis is down
  [FAIL] Redis down: GET still returns the product, loaded from the slow source, instead of a 500
           [status (body: {"timestamp":"2026-11-27T14:48:29.374Z","status":500,"error":"Internal Server Error","path":"/api/products/1"})]
           expected: 200
           but was: 500
  1 of 2 pass
```

Before your change those checks were green. Nothing was cached, so nothing could be stale, and
nothing depended on Redis. **Adding a cache added two new ways to be wrong.** Task 3 looks at the
first one.

### What about a product that does not exist?

`GET /api/products/999` is a 404 every time, and each time it calls the slow source:
`CacheIT.anUnknownProductIsNotCached` checks exactly that. The source throws
`ProductNotFoundException`, and **exceptions are never cached**.

If a method *returned* `null` instead, `defaultCacheConfig()` caches it: tried here, Redis held a
64-byte Java-serialized `org.springframework.cache.support.NullValue` under `products::999`, even
with the JSON serializer. That keeps requests for ids that do not exist away from the database, and
a product created a minute later stays "not found" until the entry expires.
`.disableCachingNullValues()` turns it off; a `null` result then fails with `Cache 'products' does
not allow 'null' values; Avoid storing null via '@Cacheable(unless="#result == null")'`.

---

## Task 3: Inspect the Cache, and Watch It Go Stale

### Step 1: change a price

```bash
./demo --scenario update
```

```
  Step 1         GET /api/products/1                <- 200 price 89.00              327 ms  slow source called
  Step 2         GET /api/products/1                <- 200 price 89.00               22 ms  slow source not called
  Step 3         PUT /api/products/1/price 79.00    <- 200 price 79.00               31 ms  slow source not called
  Step 4         GET /api/products/1                <- 200 price 89.00                3 ms  slow source not called

Price in the database:     79.00
Price GET returned:        89.00

RESULT: STALE. The price was changed to 79.00, but GET still returns 89.00 from the cache.
```

The `PUT` worked: it answered 79.00, and the database says 79.00. The next `GET` answered 89.00,
in 3 ms, without asking anybody.

### Step 2: both copies, side by side

```bash
./inspect
```

```
REDIS localhost:6390 (1 key)
  key          ttl                 bytes  value
  -----------  ------------------  -----  ---------------------------------------------------
  products::1  -1 (never expires)  51     {"id":1,"name":"Mechanical keyboard","price":89.00}

POSTGRES NEXT TO THE CACHE
  id  name                 price_in_db  cached_as    price_in_cache  verdict
  --  -------------------  -----------  -----------  --------------  ----------
  1   Mechanical keyboard  79.00        products::1  89.00           STALE

PRICE CHANGES (newest first)
  product_id  old_price  new_price  changed_at
  ----------  ---------  ---------  ------------
  1           89.00      79.00      14:49:47.460
```

### Steps 3 and 4: why

A cache is a **copy**. `changePrice` updates the original, in Postgres, and writes the change into
`price_change`. Nothing tells the copy. `@Cacheable` only decides what happens on a read; it has no
idea that some other method changes the same data.

And the copy has `ttl -1`. Without a code change, this shop shows 89.00 **for ever**, or until
somebody restarts Redis.

### Step 5: the change you cannot see

`update product set price = 70.00 where id = 2`, run by hand or by a nightly import, never goes
through `changePrice`. No annotation on any method can react to it. That is why Task 4 alone is not
enough, and Task 6 (a TTL) is not optional: the TTL is the upper bound on how long *any* change,
including the ones your code never sees, can stay invisible.

---

## Task 4: Fix the Stale Price After an Update

**The idea:** when the price changes, remove the cached copy. The next read loads the new price.

### The trap first

In `ProductService`, add an eviction to `changePrice`, removing the entry *before* the method runs:

```java
@Transactional
@CacheEvict(cacheNames = CacheConfig.PRODUCTS, key = "#productId", beforeInvocation = true)
public ProductView changePrice(long productId, BigDecimal newPrice) {
```

Import `org.springframework.cache.annotation.CacheEvict`. Run the demo: it says
`RESULT: OK. GET returns the new price, 79.00.` Now run the check:

```bash
./check 4
```

```
  [FAIL] Update: the entry is removed after the new price is committed, so a GET in between cannot put the old price back
           Assertion condition defined as a Lambda expression in com.amigoscode.caching.StaleDataIT [price returned by GET after the PUT has finished]
           expected: 79.00
           but was: 89.00 within 3 seconds.
  3 of 4 pass
```

That test stops the `PUT` transaction just before it commits (`ControllablePriceHistory`) and sends
a `GET` in that moment:

| Time | PUT (changePrice) | GET in between | Redis | Postgres (committed) |
|---|---|---|---|---|
| 1 | evicts `products::1` | | empty | 89.00 |
| 2 | changes the price, not committed yet | | empty | 89.00 |
| 3 | | misses the cache, loads, reads **89.00** | | 89.00 |
| 4 | | stores 89.00 | **89.00** | 89.00 |
| 5 | commits | | 89.00 | 79.00 |

The old price is back in the cache, and nothing will remove it. The demo cannot show this because
nothing else is reading at that moment. In production something always is.

### The fix

Remove `beforeInvocation = true`:

```java
@Transactional
@CacheEvict(cacheNames = CacheConfig.PRODUCTS, key = "#productId")
public ProductView changePrice(long productId, BigDecimal newPrice) {
```

The proxy now runs two pieces of advice around this method, the cache's and the transaction's. The
cache advice is the outer one here, so the order is: transaction starts, method runs,
**transaction commits**, then the entry is evicted. You can see it with
`--logging.level.org.springframework.cache=TRACE` and the `JpaTransactionManager` at `DEBUG`:
`Committing JPA transaction` is logged before `Invalidating cache key [1]`. That order is what
`StaleDataIT.evictionHappensAfterTheCommit` pins down, so it will tell you if it ever changes.

Do not use `allEntries = true`: it empties the whole cache for one price change.
`StaleDataIT.otherProductsStayCached` fails with `[Redis still has products::2]`.

### After

```bash
./demo --scenario update
./inspect
```

```
  Step 3         PUT /api/products/1/price 79.00    <- 200 price 79.00               36 ms  slow source not called
  Step 4         GET /api/products/1                <- 200 price 79.00              211 ms  slow source called

RESULT: OK. GET returns the new price, 79.00.

  products::1  -1 (never expires)  51     {"id":1,"name":"Mechanical keyboard","price":79.00}
  1   Mechanical keyboard  79.00        products::1  79.00           same
```

Step 4 is slow again: the first read after an eviction pays for the load. That is the price of
evicting.

```bash
./check 4
```

4 of 4 pass.

### Evict or put?

`@CachePut(cacheNames = CacheConfig.PRODUCTS, key = "#productId")` on `changePrice` also passes
every check: it stores the `ProductView` the method returns, so step 4 would be fast. Two costs:

- The method's return value must be exactly what `findById` would return. Here it is. When the
  update returns a slimmer object, or the read adds data from elsewhere, the cache is now wrong.
- Two concurrent updates can commit in one order and write to the cache in the other. The database
  ends with the second price and the cache with the first, until the TTL.

Eviction has a smaller version of that second problem, and this project explains it rather than
demonstrates it: a reader that loaded the old row *just before* your commit, and stores it *just
after* your eviction, puts the old price back. It needs a slow reader and bad timing, and the TTL
caps how long it lasts. Evict is the safe default. Use put when reads right after a write matter
and you control both methods.

Why do the tests wait up to 3 seconds for the new price? Spring Data Redis 4 sends evictions to
Redis in the background by default. In 300 PUT-then-GET round trips no GET here saw the old price,
but a test should not bet on it. `writer.immediateWrites()` on the cache writer (Task 7) makes them
synchronous.

---

## Task 5: Fix the Cache That the Basket Skips

### See it

```bash
./demo --scenario basket
```

```
  Product page   GET /api/products/1                <- 200 price 89.00              326 ms  slow source called
  Product page   GET /api/products/1                <- 200 price 89.00               25 ms  slow source not called
  Basket 1       GET /api/products?ids=1,2,3        <- 200 price 89.00, 329.00, 149.00   619 ms  slow source called 3 times
  Basket 2       GET /api/products?ids=1,2,3        <- 200 price 89.00, 329.00, 149.00   620 ms  slow source called 3 times
  ...
Calls to the slow source, product page (2 requests):        1
Calls to the slow source, basket (5 requests x 3 products): 15

RESULT: NOT CACHED. The basket called the slow source 15 times for 3 products. Product 1 was already in the cache, and the basket did not even look.
```

The product page is cached. The basket asks for the same products through the same method, and
every call reaches the slow source.

### Why

```java
public List<ProductView> findAll(List<Long> productIds) {
    return productIds.stream().map(this::findById).toList();
}
```

The annotation does nothing inside `findById` itself. Spring creates a **proxy**, a generated
subclass of `ProductService`, and gives it to every bean that asks for a `ProductService`. The
proxy's `findById` checks the cache, then calls the real one.

```
ProductController --> [proxy: cache check] --> ProductService.findAll --> this.findById
                                                                          (plain Java call:
                                                                           no proxy, no cache)
```

The controller calls `findAll` through the proxy, but `findAll` has no annotation. Inside it,
`this` is the real object, not the proxy, so `this.findById` is a plain method call. No cache.
This is the same bug as `@Transactional` on a method called from its own class: see
[`../01-transactional`](../01-transactional).

### The fix

Make the call come from outside the bean. The controller is the natural caller: let it call
`findById` for each id, through the proxy it was given. In `ProductController`:

```java
@GetMapping(params = "ids")
public List<ProductView> basket(@RequestParam List<Long> ids) {
    if (ids.isEmpty() || ids.size() > 50) {
        throw new InvalidRequestException("ids must list 1 to 50 product ids");
    }
    return ids.stream().map(productService::findById).toList();
}
```

Then delete `findAll` from `ProductService` (and its `java.util.List` import), so nobody calls it
by mistake.

Other fixes that work: a separate `BasketService` bean (the better home once the basket has its
own logic; here it would change the controller's constructor, which the baseline tests build), or
keeping `findAll` and injecting the proxy into `ProductService` itself: a field
`@Autowired @Lazy private ProductService self;` and `self::findById` in the loop. That passes every
check too, and it reads as a workaround, because it is one. What does **not** work is
`@Cacheable` on `findAll`: that caches the list under the key `[1, 2, 3]`, a basket of `[1, 2]`
misses it, and a price change on product 1 has to evict every basket that contains it.

### After

```bash
./demo --scenario basket
```

```
  Basket 1       GET /api/products?ids=1,2,3        <- 200 price 89.00, 329.00, 149.00   428 ms  slow source called 2 times
  Basket 2       GET /api/products?ids=1,2,3        <- 200 price 89.00, 329.00, 149.00     4 ms  slow source not called
  ...
RESULT: OK. The basket called the slow source 2 times: only for the products that were not cached yet.
```

Basket 1 loaded products 2 and 3 only: product 1 came from the product page's entry. `./check 5`:
3 of 3 pass. Run `./check` too: the baseline must still be green.

---

## Task 6: Give Cached Products a TTL

### The fix

In `CacheConfig`, read the TTL from the configuration and give it to the `products` cache:

```java
@Bean
RedisCacheManagerBuilderCustomizer productsCache(@Value("${catalogue.cache.products-ttl}") Duration ttl) {
    return builder -> builder.withCacheConfiguration(PRODUCTS, RedisCacheConfiguration.defaultCacheConfig()
            .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(ProductView.class)))
            .entryTtl(ttl));
}
```

Imports: `java.time.Duration` and `org.springframework.beans.factory.annotation.Value`.
`application.properties` already has `catalogue.cache.products-ttl=10m`; Spring turns `10m` into a
`Duration`. (You can now delete "Nothing reads this yet." from the comment above it.)

### Why not `spring.cache.redis.time-to-live`?

It only applies to the configuration Spring Boot builds by default. Your `products` cache starts
from `RedisCacheConfiguration.defaultCacheConfig()`, so no `spring.cache.redis.*` property reaches
it. Tried here with the property at 30 seconds: `./inspect` still showed `-1 (never expires)`, and
without your customizer the same property did apply.

### After

`./demo --requests 2`, then `./inspect`:

```
  key          ttl    bytes  value
  -----------  -----  -----  ---------------------------------------------------
  products::1  597 s  51     {"id":1,"name":"Mechanical keyboard","price":89.00}
```

`./check 6`: 3 of 3 pass. `ShortTtlIT` starts the application with a 2 second TTL, changes the
price straight in the database, waits until Redis has dropped the key (no fixed sleep), and checks
that the next `GET` sees the new price.

### Watch it expire

```bash
./demo --requests 1 --ttl 15
./inspect --watch
```

The `ttl` column counts down, and when it reaches 0 the key disappears. Redis removed it; nothing in
the application did. The next request pays for the slow source again.

How long should it be? As long as you can live with the answer being wrong: a business decision,
not a technical one. It also sets the load: one slow call per product per TTL, plus one per
eviction.

---

## Task 7: Fix the Cache Stampede

### See it

```bash
./demo --scenario stampede
```

```
Products 1 and 2 are read once, to fill the cache. Then the entry for product 1 expires, and 20 requests for it arrive at the same moment.

  products::1 removed from Redis, as if its TTL had just run out.

Requests for product 1:          20, all at the same moment
Slow source calls for product 1: 20
Failed requests:                 0
Time taken:                      233 ms
Meanwhile, GET /api/products/2:  23 ms

RESULT: STAMPEDE. 20 requests missed the cache together and 20 of them called the slow source for the same product.
```

Every request looked in Redis before any of them had finished loading, so all 20 missed, and all 20
ran the same expensive query. With a real hot product it is hundreds, all hitting the database at
the moment traffic is highest.

### Step 1: the textbook answer

```java
@Cacheable(cacheNames = CacheConfig.PRODUCTS, key = "#productId", sync = true)
public ProductView findById(long productId) {
```

```bash
./demo --scenario stampede
```

```
Slow source calls for product 1: 20

RESULT: STAMPEDE. 20 requests missed the cache together and 20 of them called the slow source for the same product.
```

Nothing changed. `sync = true` does not lock anything itself: it makes Spring call
`Cache.get(key, valueLoader)` instead of "get, and on a miss run the method and put". Whether only
one caller runs the loader is up to the cache. Spring Data Redis's `RedisCache` passes it to its
`RedisCacheWriter`, and the writer Spring Boot uses by default is the **non-locking** one: it reads,
misses, loads and stores, for every caller.

`./check 7` still shows `expected: 1 but was: 10`.

### Step 2: a locking cache writer

Give the cache manager a writer that locks. In `CacheConfig`, the customizer also needs the
connection factory:

```java
@Bean
RedisCacheManagerBuilderCustomizer productsCache(RedisConnectionFactory connectionFactory,
                                                 @Value("${catalogue.cache.products-ttl}") Duration ttl) {
    return builder -> builder
            .cacheWriter(RedisCacheWriter.lockingRedisCacheWriter(connectionFactory))
            .withCacheConfiguration(PRODUCTS, RedisCacheConfiguration.defaultCacheConfig()
                    .serializeValuesWith(SerializationPair.fromSerializer(new JacksonJsonRedisSerializer<>(ProductView.class)))
                    .entryTtl(ttl));
}
```

Imports: `RedisCacheWriter` (`org.springframework.data.redis.cache`) and `RedisConnectionFactory`.
Then `./check 7`:

```
  [PASS] Stampede: 10 requests for a product that is not in the cache call the slow source once
  [PASS] Stampede: while product 1 loads, the lock is a key in Redis (products~lock), so other instances wait for it too
  [PASS] Stampede: all 10 requests get the product, none of them fails
  [FAIL] Stampede: the lock has a TTL, so an instance that dies while loading cannot block the cache for ever
           [TTL of products~lock in seconds (-1 means never, -2 that there is no lock key)]
           Expecting actual:
           -1L
           to be greater than:
           0L
  3 of 4 pass
```

The stampede is gone. But the lock is a key in Redis that never expires: if this instance is killed
in the middle of a load, `products~lock` stays, and every instance waits for it for ever.

### Step 3: a lock that expires

```java
.cacheWriter(RedisCacheWriter.create(connectionFactory, writer -> writer
        .enableLocking(lock -> lock.lockTimeout(TtlFunction.just(Duration.ofSeconds(10))))))
```

Import `org.springframework.data.redis.cache.RedisCacheWriter.TtlFunction`. `./check 7`: 4 of 4
pass.

### After

```bash
./demo --scenario stampede
```

```
Requests for product 1:          20, all at the same moment
Slow source calls for product 1: 1
Failed requests:                 0
Time taken:                      420 ms
Meanwhile, GET /api/products/2:  175 ms

RESULT: OK. 20 requests missed the cache together, 1 called the slow source, the others waited and read the result from Redis.
```

### What the lock really is

Look at the last line before `RESULT`. Product 2 was in the cache the whole time, and it still
waited for most of product 1's load (before the fix it took 23 ms). Now a slow load, with a second
terminal open:

```bash
./demo --scenario stampede --delay-ms 10000    # terminal 1: takes about 40 seconds
./inspect --watch                              # terminal 2, while it runs
```

```
REDIS localhost:6390 (2 keys)
  key            ttl    bytes  value
  -------------  -----  -----  -------------------------------------------
  products::2    598 s  43     {"id":2,"name":"4K monitor","price":329.00}
  products~lock  8 s    0
```

- The lock is **one key per cache**, `products~lock`, not one per product. While any product of
  this cache is loading, every operation on the cache waits for it: reads of other products too.
  Waiters poll for it every 50 ms (the default): 420 ms in total above, for a 200 ms load.
- It lives in Redis, so a second instance of the application waits for it too. An in-memory cache
  does the opposite: Spring's `ConcurrentMapCache` implements `sync = true` with
  `ConcurrentHashMap.computeIfAbsent`, which waits per key, and only inside one JVM.
- It has a TTL, and the TTL must be longer than a load. This load took as long as the lock's
  10 seconds, and terminal 1 ended with `Slow source calls for product 1: 2` and
  `Meanwhile, GET /api/products/2:  10033 ms`: the lock expired, a second request took it and
  loaded again, and a cached product waited ten seconds.

So the locking writer fixes the stampede at a real price. When that price is too high, the other
tools are: refresh popular entries before they expire, add random jitter to TTLs so they do not all
expire together, or put a small local cache with per-key loading in front of Redis.

---

## Task 8: Keep the Shop Up When Redis Is Down

### See it

```bash
./demo --scenario redis-down
```

```
  Request 1      GET /api/products/1                <- 500 Unable to connect to Redis   203 ms  slow source not called
  Request 2      GET /api/products/1                <- 500 Unable to connect to Redis     6 ms  slow source not called
  ...
RESULT: DOWN. Redis is not reachable, so 5 of 5 requests failed: 500 Unable to connect to Redis
        Cause: ConnectException: Connection refused
```

The database is up. The product is right there. The shop is down because the copy is unavailable.

### The fix

Spring's cache abstraction sends every exception from the cache itself (not from your method) to a
`CacheErrorHandler`. The default one rethrows. Spring ships `LoggingCacheErrorHandler`, which logs
and carries on, and the caching code then behaves as if the cache had missed. In `CacheConfig`:

```java
@Configuration
@EnableCaching
public class CacheConfig implements CachingConfigurer {

    // ... PRODUCTS and productsCache stay as they are

    @Override
    public CacheErrorHandler errorHandler() {
        return new LoggingCacheErrorHandler();
    }
}
```

Imports: `org.springframework.cache.annotation.CachingConfigurer`,
`org.springframework.cache.interceptor.CacheErrorHandler` and
`org.springframework.cache.interceptor.LoggingCacheErrorHandler`.

### After

```bash
./demo --scenario redis-down
```

```
2026-11-27T14:53:28.622Z  WARN 70777 --- [caching-with-redis] [o-auto-1-exec-2] o.s.c.i.LoggingCacheErrorHandler         : Cache 'products' failed to get entry with key '1'
  Request 1      GET /api/products/1                <- 200 price 89.00              483 ms  slow source called
  ...
Requests:                  5
Failed requests:           0
Calls to the slow source:  5

RESULT: OK. Redis is not reachable, and all 5 requests were answered from the slow source instead.
```

`./check`: 28 passes and no failures.

### What you traded

- **Every request now reaches the slow source.** The shop is slower instead of down, which is only
  better if the database can carry the whole load without a cache. Find that out before Redis goes
  down, not while.
- **The `PUT` worked even before your change.** Evictions are sent to Redis in the background
  (Task 4), so a failed eviction is never seen by anybody. If Redis was only unreachable for a
  moment, it comes back still holding the old price, until the TTL. One more reason Task 6 is not
  optional.
- **One gap remains, verified on this version of Spring.** With `sync = true` and Redis down, an
  unknown product comes back as a 500 `Unable to connect to Redis` instead of a 404. Without
  `sync = true` it is a 404. On that path Spring Framework 7.0.3 (the version Spring Boot 4.0.2
  uses) reports the cache's exception, not your method's.

---

## Task 9: Compare, and Decide What to Cache

### Step 1 and 2: the numbers

One run of each scenario on a laptop, with the default 200 ms source. Yours will differ, the shape
will not.

| Scenario | `start/` | `solution/` |
|---|---|---|
| `./demo` (20 requests) | 20 calls, 4328 ms, `NO CACHE` | 1 call, 451 ms, `OK` |
| `--scenario update` | `OK` (nothing cached) | `OK` |
| `--scenario basket` (5 baskets) | 15 calls, `NOT CACHED` | 2 calls, `OK` |
| `--scenario stampede` (20 at once) | 20 calls, `STAMPEDE` | 1 call, `OK`, product 2 waits |
| `--scenario stampede --requests 100` | 100 calls, `STAMPEDE` | 1 call, `OK` |
| `--scenario redis-down` | `OK` (Redis not used) | `OK`, 5 calls, one warning each |

`start/` was correct the whole time, just slow. Every row where `solution/` says OK cost you code
and a new way to be wrong, and you only found the stale price because you went looking.

### Step 3: what can be wrong, and for how long

- A price changed through the API: until the eviction, a few milliseconds.
- A price changed anywhere else: up to the TTL, 10 minutes.
- A reader that raced an update (Task 4): up to the TTL.
- Redis unreachable during an update: up to the TTL after it comes back.

The TTL is the real promise you make: "never more than 10 minutes out of date".

### Step 4: what to cache

| Data | Cache it? | Why |
|---|---|---|
| Product name and price on the product page | Yes, minutes | Read constantly, changed rarely, a few minutes out of date is acceptable |
| The list of categories | Yes, longer | Almost never changes |
| Stock on the product page ("only 3 left") | Short TTL, maybe | Approximate is fine for display |
| Stock checked when an order is placed | No | It must be exact: read it from the database, inside the transaction that reserves it (see [`../07-locking`](../07-locking)) |
| A customer's basket or account balance | No | Per user, changes often, and a wrong value is a real bug |
| Anything per user or per permission | Only with the user in the key | A key without the user shows one customer's data to another |

### Step 5: two instances, and the pattern you built

Both instances share Redis, so an eviction on one is seen by the other, and the lock works across
them. A local in-memory cache would give you neither. What you built is **cache-aside**: read the
cache, on a miss load from the database and fill the cache, write to the database and evict.
**Write-through** writes every change to the cache and the database together: reads are always
warm, and you pay to keep data nobody may read. `@CachePut` is the step towards it.

### How to say it in an interview

> "I'd cache read-heavy data that can be a little out of date, like a product page, with
> `@Cacheable` and Redis, cache-aside. I'd configure a JSON serializer, because Spring Boot's
> default is Java serialization, and give every cache a TTL, because entries live for ever by
> default and the TTL is the upper bound on staleness for changes my code never sees. On updates I
> evict, after the commit, because evicting before lets a concurrent reader put the old value back;
> `@CachePut` is an option when the update returns exactly what a read would. I'd watch out for
> self-invocation, because the annotation only works through the Spring proxy. For hot keys I'd
> think about stampedes: on Redis, `sync = true` only helps with a locking cache writer, and that
> lock covers the whole cache and needs a timeout. And I'd add a `CacheErrorHandler`, so Redis being
> down makes the application slower, not broken, after checking the database can take that load. I
> would not cache balances, stock at checkout, or anything per user unless the user is in the key."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
