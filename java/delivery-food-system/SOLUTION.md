# Delivery Food System: Worked Solution

Read this after your own attempt. It has the review findings in the order a senior would raise them,
what changed for each task, the interpretations where the brief leaves room, and model answers for
the discussion questions.

## 1. Review findings, most important first

| # | Finding | Why it matters | Fixed in |
|---|---------|----------------|----------|
| 1 | `placeOrder()` calls `processOrder()` inline, and that sleeps 10 s | Every POST holds a Tomcat thread for 10 s. 200 concurrent customers and the server stops answering. | Task 10, 12 |
| 2 | Orders live in an `ArrayList` in a singleton | Lost on restart, not shared between instances, and `ArrayList` is not thread-safe: concurrent POSTs can lose orders or throw. | Task 6 |
| 3 | `"ORD" + random.nextInt(1000)` | Only 1000 possible ids. With 38 orders the chance of a duplicate is already about 50%. Once stored by id, a duplicate overwrites someone else's order. | Task 7 |
| 4 | No input validation | Negative or zero amounts, missing email, all accepted. A negative order over -100 would even get a "discount". | Task 3 |
| 5 | Money is a `double` | `150 * 0.9` happens to be exact, but `0.1 + 0.2` is not. Money is `BigDecimal` with an explicit rounding rule. | Task 8 |
| 6 | 200 + `"Order Placed!"` | The client gets no id, so it cannot ask about its order later. Creation is 201 with the resource and a `Location`. | Task 4 |
| 7 | Discount rule hardcoded inside the processing method | Cannot be tested alone or changed without a deploy. | Task 8 |
| 8 | Events are `System.out.println` | Nothing downstream can react to an order (invoicing, notifications). Kafka is in the POM and unused. | Task 12 |
| 9 | Package-private fields mutated from another class, no `@Id` | Any class in the package can change an order. Mongo would invent an `_id` the code never sees. | Task 1 |
| 10 | `System.out.println` for logging | No levels, no timestamps, no way to filter or ship logs. It also printed the customer's email on every order. | Task 2 |
| 11 | Field injection (`@Autowired OrderService orderService`) | Hidden dependencies, hard to unit test. Constructor injection everywhere now. | Task 11 |
| 12 | `OrderRequest` hides in `OrderApi.java`, everything in one package | Hard to find things; no boundary between HTTP shapes and the domain. | Tasks 5, 11 |
| 13 | `/order/hello` | A test endpoint in production code. Use Actuator's `/actuator/health` if you need one. | Task 4 |
| 14 | Kafka `trusted.packages` points at `com.foodtakeway.codechallenge.examples.event`, a package that does not exist | Any JSON consumer in the app would refuse every message. | Task 12 |
| 15 | `@SpringBootApplication` is in `com.foodtakeway`, the examples in `examples` | The example beans are never scanned, so `/test/mongo` and `/test/kafka` do not exist at runtime. Left as is: the examples are reference code, not part of the app. | (noted) |

## 2. What changed, task by task

The final layout (Task 11) is by feature, then by layer inside the feature:

```
com.foodtakeway
├── DeliveryFoodSystemApplication
└── order
    ├── api          OrderApi, OrderRequest, OrderResponse, ApiExceptionHandler
    ├── service      OrderService (interface), DefaultOrderService, OrderProcessor,
    │                OrderEventPublisher (port), OrderFulfilment (port), LongRunningOrderFulfilment
    ├── domain       Order, OrderStatus, DiscountPolicy, ThresholdDiscountPolicy, OrderNotFoundException
    ├── persistence  OrderRepository
    ├── events       OrderPlacedEvent, OrderProcessedEvent, KafkaOrderEventPublisher,
    │                OrderPlacedListener, OrderTopics, OrderKafkaConfiguration
    └── config       DiscountProperties, OrderConfiguration
```

**Task 1 (encapsulation).** `Order` has private fields, Lombok `@Getter`, `@Id` on `orderId` and
`@Version` for optimistic locking. No setters: state changes only through `applyDiscount()` and
`markProcessed()`, which refuse to run on a processed order. `OrderRequest` is a record (private
final fields and accessors for free). `longRunningOrderProcess()` is untouched, as the comment asks.

**Task 2 (logging).** `@Slf4j` everywhere, parameterised messages, `info` for business events,
`warn` for a duplicate event, `error` for a failed Kafka send or an unexpected exception. The email is
no longer logged: it is personal data and the order id is enough to find it.

**Task 3 (validation).** `spring-boot-starter-validation` (the POM only had the API, so the
annotations did nothing). `@NotBlank @Email userEmail`, `@NotNull @Positive amount`, `@Valid` on the
body. `ApiExceptionHandler` extends `ResponseEntityExceptionHandler` and answers with an RFC 9457
problem: `{"status":400,"detail":"Invalid order request","errors":{"amount":"must be greater than 0"}}`.
Malformed JSON and a non-number amount are 400 too (the parent class does that).

**Task 4 (HTTP responses).** `POST /order` returns `201`, `Location: /order/{orderId}` and
`{"orderId","userEmail","amount","status"}`. `/order/hello` is gone.

**Task 5 (DTO in its own file).** `order.api.OrderRequest` and `order.api.OrderResponse`. Other DTOs
worth having: the two Kafka events (they are DTOs too, with their own compatibility rules), an error
DTO (here `ProblemDetail`), and later `OrderSummary` for lists, `OrderItemRequest` once orders have
items.

**Task 6 (MongoDB).** `OrderRepository extends MongoRepository<Order, String>`, the list is gone.
Added `GET /order/{orderId}` (200 or 404) so a client, and a test, can see an order after placing it,
including after a restart. `amount` is stored as `Decimal128`, not a string.

**Task 7 (ids).** `"ORD-" + UUID.randomUUID()`, generated by `Order.place()`. See the trade-offs below.

**Task 8 (discount).** `DiscountPolicy` (strategy interface) and `ThresholdDiscountPolicy`. The values
come from `orders.discount.threshold` (100) and `orders.discount.percentage` (10), bound to a
validated `@ConfigurationProperties` record, so a typo like `percentage: 110` fails at start-up.

**Task 9 (unit tests).** `Task9OrderServiceTest` mocks the repository, the event publisher and
`OrderFulfilment`. That last one is the answer to the hint: the slow call is behind a one-method
interface, so unit tests never sleep, and `Order.longRunningOrderProcess()` itself is unchanged.

**Task 10 and 12 (async, Kafka).** One design covers both:

1. `POST /order` saves the order as `PLACED`, sends `OrderPlacedEvent` to `orders.placed` (async send,
   no waiting for the broker), returns 201. It takes milliseconds.
2. `OrderPlacedListener` (consumer group `order-processor`, 3 partitions, concurrency 3) calls
   `OrderProcessor.process(orderId)`: load, skip if already processed, discount, the 10 s step, mark
   `PROCESSED`, save, send `OrderProcessedEvent` to `orders.processed`.
3. Events are records serialised as JSON, keyed by order id so all events of one order stay in order
   on one partition.

**Task 11 (architecture).** The layout above. The service owns two ports (`OrderEventPublisher`,
`OrderFulfilment`), Kafka and HTTP are adapters around it, the domain knows neither.
`Task11LayeringTest` checks the imports, a cheap stand-in for ArchUnit.

## 3. Interpretations (where the brief leaves room)

- **Status values.** `PLACED`, then `PROCESSED`. The task says "unprocessed"; `PLACED` says what did
  happen rather than what did not. Anything other than `PROCESSED` means "not processed yet".
- **Which amount the API shows.** The current amount: the requested amount while `PLACED`, the
  discounted amount once `PROCESSED`. This keeps the skeleton's behaviour (`order.amount *= 0.9`).
  A real system would keep both (`subtotal`, `discount`, `total`); with one field the API cannot show
  what the discount was.
- **The boundary.** "Above 100 EUR" is strictly greater: 100.00 pays full price, 100.01 gets the
  discount. Same as the skeleton's `> 100`.
- **Rounding.** A discounted amount is rounded half-up to cents (100.55 becomes 90.50). Full-price
  amounts are returned untouched.
- **When the discount is applied.** At processing time, as in the skeleton. Applying it at placement
  would let the POST response show the final price; it would also mean the price is fixed before the
  invoice step runs, which is arguably more correct. Either is defensible; say which and why.
- **`@Email`.** Not asked for, added anyway: an order whose confirmation can never be delivered is a
  bad order. The checks do not test it.
- **GET /order/{orderId}.** Not asked for by any task, but without it "verify orders persist across
  requests" and "later marked as processed" cannot be seen through the API.

## 4. Discussion answers

### Task 7: id strategies

| Strategy | For | Against |
|----------|-----|---------|
| `UUID.randomUUID()` (chosen, with an `ORD-` prefix) | Unique without coordination, works across instances, no DB round trip, safe to create before saving (the event can carry it) | 36 characters, not sortable, random index inserts |
| Mongo `ObjectId` | Free, 12 bytes, roughly time-ordered | Ties the id format to the database; created at insert unless you create it yourself |
| Sequence (`ORD-000123`) | Short, readable on the phone | Needs a counter (a Mongo `findAndModify` on a counters document, or a DB sequence): a round trip and a hot spot. Leaks how many orders you take. |
| ULID / UUIDv7 | Unique and time-sortable, good for indexes | Extra library on Java 21 |
| Snowflake (time + node + counter) | Short, sortable, no coordination at runtime | Needs unique node ids and sane clocks |

If support staff read ids out over the phone, add a short human code next to the UUID rather than
making the primary key short.

### Task 10 / 12: failures, retries, dead letters, idempotency

- **Processing fails.** `DefaultErrorHandler` retries twice, one second apart (a blocking retry on the
  same partition). Then `DeadLetterPublishingRecoverer` writes the record to `orders.placed-dlt` with
  the exception in the headers, and the partition moves on. An unknown order id is not retried (it
  will never succeed). A record that is not valid JSON goes through `ErrorHandlingDeserializer`
  straight to the DLT instead of failing forever on the same offset (a poison pill).
  `Task12DeadLetterTest` covers both.
- **Longer outages.** Blocking retries hold up the partition. For a downstream outage of minutes, use
  non-blocking retry topics (`@RetryableTopic`: `orders.placed-retry-1`, `-retry-2`, then DLT) with
  backoff, plus an alert on DLT lag and a way to replay DLT records once fixed.
- **Idempotency.** Kafka delivers at least once, so the same event can arrive twice (a rebalance
  after processing but before the offset commit). `OrderProcessor` skips an order that is already
  `PROCESSED`, so the discount is never applied twice. `@Version` catches two consumers racing on the
  same order: the second save fails, the retry sees `PROCESSED` and skips. What it does not stop is
  the slow step running twice in that race. To stop that, claim the order atomically first
  (`findAndModify` status `PLACED` to `PROCESSING`) and make the side effects themselves idempotent
  (invoice keyed by order id).
- **The dual write.** Saving to Mongo and sending to Kafka are two writes with no shared transaction.
  If the app dies between them, the order stays `PLACED` forever. Fixes, simplest first: a scheduled
  sweeper that re-publishes orders `PLACED` for more than N minutes (safe because processing is
  idempotent); or the transactional outbox (write the event to an `outbox` collection in the same
  Mongo transaction, publish from there, or let Debezium read it); or make Kafka the source of truth
  and build the Mongo view from the events.
- **`@Async` instead.** Simplest (`@EnableAsync`, `@Async` on the processor, a bounded
  `ThreadPoolTaskExecutor`). But the work lives in one JVM's memory: a restart or crash loses every
  queued order, there is no retry or dead letter for free, and a full queue must reject or block.
  Fine for a demo or truly best-effort work; for orders, use the broker.

Event schema: `OrderPlacedEvent(orderId, amount, occurredAt)` and
`OrderProcessedEvent(orderId, finalAmount, occurredAt)`. Carry ids and the facts consumers need, not
the whole entity; add an `eventId` for de-duplication and a version once other teams consume them.
The email stays out of the events (personal data spreads with every copy); a notification service
looks it up by order id.

### Task 11: how the structure grows

- **By feature first** (`order`, later `restaurant`, `menu`, `delivery`), layers inside each. A change
  to one feature stays in one folder, and each feature could become its own service later. By layer
  (`controller/`, `service/`, `repository/`) is fine for a small app but scatters every feature
  across the tree.
- **Restaurants and menus:** a `restaurant` feature with its own API, domain and repository. An order
  refers to a restaurant by id, never by holding its entity.
- **Delivery tracking:** a `delivery` feature that listens to `orders.processed` and has its own
  states (`ASSIGNED`, `PICKED_UP`, `DELIVERED`). Orders and deliveries talk through events, not
  through each other's repositories.
- **Where things go:** the discount is a domain policy (`domain`), wired from configuration in
  `config`. Event dispatching sits behind a port in `service`, with Kafka as an adapter in `events`.
  Dependencies point inwards: `api` and `events` depend on `service`, `service` on `domain`, and
  `domain` on nothing in the app.
- **Trade-off taken:** `Order` carries Spring Data annotations (`@Document`, `@Id`). A purist keeps a
  separate `OrderDocument` and maps it. Annotations are only metadata, the domain logic does not call
  Spring, and a mapper would double the code for no behaviour. Split them when the stored shape and
  the domain really start to differ.

## 5. Tests

`./mvnw test` runs everything. Docker must be running: MongoDB comes from Testcontainers, Kafka is
in-memory (`@EmbeddedKafka`). Every HTTP test class gets a fresh app and broker, because processing
takes 10 s per order and a backlog left by one class would slow down the next one.

| Class | Task |
|-------|------|
| `Task1EncapsulationTest` | 1 |
| `Task2LoggingTest` | 2 |
| `Task3ValidationTest` | 3 |
| `Task4HttpResponsesTest` | 4 |
| `Task5OrderRequestTest` | 5 |
| `Task6PersistenceTest` | 6 |
| `Task7OrderIdTest`, `Task7OrderIdApiTest` | 7 |
| `Task8DiscountPolicyTest`, `Task8DiscountApiTest`, `Task8DiscountConfigurationTest` | 8 |
| `Task9OrderServiceTest`, `OrderTest` | 9 |
| `Task10AsyncProcessingTest` | 10 |
| `Task11LayeringTest` | 11 |
| `Task12KafkaEventsTest`, `Task12DeadLetterTest` | 12 |
