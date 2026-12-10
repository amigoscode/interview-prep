# Guided Tasks — Order API

The same five tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the code to write,
the test that proves it, the command to run, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/order-api` branch, in the order you build
it. Some methods grow from task to task: when a step shows a shorter version first, a later step
replaces it, and by the end of Task 5 every file matches the solution. Type the production code
rather than paste it if you can: the point is to understand each line well enough to explain it
in an interview. The test classes are long; paste those, then read each test and the note under
it. Budget **about two hours** for all five tasks.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times in the test output will differ on your machine. The test counts should match.

**Before you start**

```bash
cd java/order-api
./mvnw test
```

```
[WARNING] Tests run: 2, Failures: 0, Errors: 0, Skipped: 1
[INFO] BUILD SUCCESS
```

One test checks that Spring starts. The other is the disabled starter test for Task 1. You are
about to replace it with a fuller version.

**Where things go.** Production code is in `src/main/java/com/amigoscode/orderapi/`: the order code
in `order/`, the rate limiter in `ratelimit/`, and the application, configuration and error handler
at the top. Tests mirror that under `src/test/java/com/amigoscode/orderapi/`. Every path below is
relative to those two folders. When a step says "add to the class", paste the code inside the class,
before its last `}`.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the
end: one per test class, then a total. The HTTP tests are grouped in nested classes, so you will
see lines like `OrderApiTest$Story1CreateAndGet`, and a line with `Tests run: 0` for the outer
`OrderApiTest` class itself.

---

## Task 1: Create and Read an Order (25 min)

**The idea:** the client sends a customer, a restaurant and items. The server computes the total
itself, gives the order an id, stores it in memory, and answers `201 Created` with a `Location`
header. `GET /orders/{id}` reads it back, or answers `404`.

### Step 1: money in whole cents

Replace `order/OrderItem.java` with:

```java
package com.amigoscode.orderapi.order;

/** One line of an order, as stored and returned. */
public record OrderItem(String name, int quantity, long priceCents) {

    long lineTotalCents() {
        return Math.multiplyExact(quantity, priceCents);
    }
}
```

- Money is a `long` number of cents. `0.1 + 0.2` is not `0.3` in a `double`; `10 + 20` is always
  `30` in a `long`.
- `Math.multiplyExact` throws `ArithmeticException` if the result does not fit in a `long`. Plain
  `*` would silently wrap around to a wrong number, sometimes a negative one. A wrong total is much
  worse than an error.

### Step 2: the order

Replace `order/Order.java` with:

```java
package com.amigoscode.orderapi.order;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * An order. Immutable: every change produces a new instance, which is what lets the repository
 * swap it atomically.
 */
public record Order(
        UUID id,
        String customerId,
        String restaurantId,
        List<OrderItem> items,
        OrderStatus status,
        long totalCents,
        Instant createdAt) {

    public Order {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(status, "status");
        items = List.copyOf(items);
    }

    static Order create(String customerId, String restaurantId, List<OrderItem> items, Instant now) {
        return new Order(UUID.randomUUID(), customerId, restaurantId, items, OrderStatus.CREATED, totalOf(items), now);
    }

    private static long totalOf(List<OrderItem> items) {
        return items.stream().mapToLong(OrderItem::lineTotalCents).reduce(0L, Math::addExact);
    }
}
```

- `create` is the only way to make a new order. It always sets the status to `CREATED` and always
  computes the total from the items. There is no way to pass a total in.
- `List.copyOf` in the compact constructor makes a read-only copy. If the caller changes its own
  list later, the order does not change, and nobody can call `order.items().add(...)`.
- `reduce(0L, Math::addExact)` adds the line totals with the same overflow check as Step 1. A plain
  `.sum()` would wrap around.
- The record is **immutable**. In Task 2 that is what makes "change this order" safe when two
  threads do it at once.

### Step 3: request to item, and "not found"

Replace `order/OrderItemRequest.java` with (Task 3 adds the validation):

```java
package com.amigoscode.orderapi.order;

/**
 * One line of an incoming order. Boxed types so a missing field arrives as {@code null} rather
 * than silently becoming {@code 0}. What you do about that is up to you (story 3).
 */
public record OrderItemRequest(String name, Integer quantity, Long priceCents) {

    OrderItem toItem() {
        return new OrderItem(name, quantity, priceCents);
    }
}
```

Create `order/OrderNotFoundException.java`:

```java
package com.amigoscode.orderapi.order;

import java.util.UUID;

public class OrderNotFoundException extends RuntimeException {

    public OrderNotFoundException(UUID id) {
        super("Order " + id + " not found");
    }
}
```

The request record (what the client sends) and the `OrderItem` record (what we store) are
separate on purpose. The request may be incomplete or wrong; the stored item never is.

### Step 4: an in-memory repository

Create `order/InMemoryOrderRepository.java` (Task 2 adds two methods):

```java
package com.amigoscode.orderapi.order;

import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Repository
public class InMemoryOrderRepository {

    private final ConcurrentMap<UUID, Order> orders = new ConcurrentHashMap<>();

    public Order save(Order order) {
        orders.put(order.id(), order);
        return order;
    }

    public Optional<Order> findById(UUID id) {
        return Optional.ofNullable(orders.get(id));
    }
}
```

A web server handles many requests at once, on many threads, and they all share this one bean. A
plain `HashMap` can lose entries or break when two threads write to it at the same time. A
`ConcurrentHashMap` cannot.

### Step 5: the service

Replace `order/OrderService.java` with:

```java
package com.amigoscode.orderapi.order;

import org.springframework.stereotype.Service;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

@Service
public class OrderService {

    private final InMemoryOrderRepository repository;
    private final Clock clock;

    public OrderService(InMemoryOrderRepository repository, Clock clock) {
        this.repository = repository;
        this.clock = clock;
    }

    // Story 1

    public Order place(CreateOrderRequest request) {
        List<OrderItem> items = request.items().stream().map(OrderItemRequest::toItem).toList();
        return repository.save(Order.create(request.customerId(), request.restaurantId(), items, clock.instant()));
    }

    public Order get(UUID id) {
        return repository.findById(id).orElseThrow(() -> new OrderNotFoundException(id));
    }

    // Story 2

    public OrderPage listForCustomer(String customerId, int page, int size) {
        throw new UnsupportedOperationException("story 2");
    }

    public Order updateItems(UUID id, UpdateOrderItemsRequest request) {
        throw new UnsupportedOperationException("story 2");
    }

    public Order cancel(UUID id) {
        throw new UnsupportedOperationException("story 2");
    }

    // Story 4

    public Placement place(CreateOrderRequest request, String idempotencyKey) {
        throw new UnsupportedOperationException("story 4");
    }
}
```

- "Now" comes from the injected `Clock` bean, never from `Instant.now()`. In Task 2 a test moves the
  clock by hand to put orders in a known order.
- `get` throws `OrderNotFoundException`. The next step turns that into a `404`.
- The two `ConcurrentHashMap` imports are for Task 4. Leave them in.

### Step 6: errors as `ProblemDetail`

Create `ApiExceptionHandler.java` next to `OrderApiApplication.java`. This is a first version; Tasks 2
to 5 add one handler each.

```java
package com.amigoscode.orderapi;

import com.amigoscode.orderapi.order.OrderNotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Story 3. Every error is an RFC 9457 {@code application/problem+json} body. Extending
 * {@link ResponseEntityExceptionHandler} covers Spring's own 400s (malformed JSON, bad UUID in the
 * path, missing or invalid query parameters) the same way.
 */
@RestControllerAdvice
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {

    @ExceptionHandler(OrderNotFoundException.class)
    ProblemDetail notFound(OrderNotFoundException e) {
        return problem(HttpStatus.NOT_FOUND, "Order not found", e.getMessage());
    }

    private static ProblemDetail problem(HttpStatus status, String title, String detail) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(title);
        return problem;
    }
}
```

- `@RestControllerAdvice` applies to every controller. An `@ExceptionHandler` method catches one
  exception type and decides the response.
- `ProblemDetail` is Spring's class for RFC 9457 error bodies: `type`, `title`, `status`, `detail`
  and `instance` (the path), sent as `application/problem+json`.
- The comment says "Story 3" because that is where the full version belongs. Starting it now means
  the `404` already has a proper body.

### Step 7: the controller

Replace `order/OrderController.java` with:

```java
package com.amigoscode.orderapi.order;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/orders")
public class OrderController {

    private final OrderService orders;

    public OrderController(OrderService orders) {
        this.orders = orders;
    }

    /** Story 1. Task 4 adds the Idempotency-Key, Task 5 the rate limit. */
    @PostMapping
    public ResponseEntity<Order> create(
            @RequestHeader(name = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody CreateOrderRequest request) {
        Order order = orders.place(request);
        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(order.id())
                .toUri();
        return ResponseEntity.created(location).body(order);
    }

    /** Story 1. */
    @GetMapping("/{id}")
    public Order get(@PathVariable UUID id) {
        return orders.get(id);
    }

    /** Story 2: one page of a customer's orders. */
    @GetMapping
    public OrderPage list(@RequestParam String customerId,
                          @RequestParam(defaultValue = "0") int page,
                          @RequestParam(defaultValue = "20") int size) {
        throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "story 2");
    }

    /** Story 2: replace the items while the order is still CREATED. */
    @PutMapping("/{id}")
    public Order updateItems(@PathVariable UUID id, @RequestBody UpdateOrderItemsRequest request) {
        throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "story 2");
    }

    /** Story 2: cancel the order. */
    @PostMapping("/{id}/cancel")
    public Order cancel(@PathVariable UUID id) {
        throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, "story 2");
    }
}
```

- `ResponseEntity.created(location)` sets the status to `201` and the `Location` header in one call.
- `fromCurrentRequestUri()` starts from the URL the client called (`http://localhost:8080/orders`) and
  adds `/{id}`. The client gets the full address of the new order without building it.
- `get` returns the order directly: Spring answers `200` and turns the record into JSON. An unknown
  id throws inside `orders.get(id)`, and Step 6 turns that into a `404`.
- The `idempotencyKey` parameter is not used yet. Task 4 uses it.

### Step 8: test helpers

Two small files in the test folder, used by every test from now on.

Create `MutableClock.java` in `src/test/java/com/amigoscode/orderapi/`:

```java
package com.amigoscode.orderapi;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

/** A clock the test moves by hand. This is why the rate limiter takes a Clock. */
public final class MutableClock extends Clock {

    private volatile Instant now;

    public MutableClock(Instant start) {
        this.now = start;
    }

    public void advance(Duration by) {
        now = now.plus(by);
    }

    @Override public ZoneId getZone() { return ZoneOffset.UTC; }
    @Override public Clock withZone(ZoneId zone) { return this; }
    @Override public Instant instant() { return now; }
}
```

Create `OrderJson.java` in the same folder:

```java
package com.amigoscode.orderapi;

import java.util.UUID;

/** Request bodies for the HTTP tests. Plain JSON text so the tests read like the curl calls. */
public final class OrderJson {

    private OrderJson() {
    }

    public static String newCustomer() {
        return "customer-" + UUID.randomUUID();
    }

    /** Two pizzas at 9.50 and one cola at 2.50: total 2150 cents. */
    public static String order(String customerId) {
        return """
                {
                  "customerId": "%s",
                  "restaurantId": "rest-42",
                  "items": [
                    { "name": "Margherita", "quantity": 2, "priceCents": 950 },
                    { "name": "Cola", "quantity": 1, "priceCents": 250 }
                  ]
                }
                """.formatted(customerId);
    }

    public static String orderWithItems(String customerId, String itemsJson) {
        return """
                { "customerId": "%s", "restaurantId": "rest-42", "items": %s }
                """.formatted(customerId, itemsJson);
    }
}
```

`newCustomer()` gives every test its own customer. The HTTP tests share one Spring application
and one in-memory store, so this is how they stay out of each other's way: no test sees another
test's orders.

### Step 9: the tests

Create `order/OrderTest.java` in the test folder. These test the `Order` record alone, with no
Spring:

```java
package com.amigoscode.orderapi.order;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class OrderTest {

    static final Instant NOW = Instant.parse("2026-09-30T12:00:00Z");

    @Test
    void newOrderIsCreatedWithAComputedTotal() {
        Order order = Order.create("c1", "r1",
                List.of(new OrderItem("Pizza", 2, 950), new OrderItem("Cola", 1, 250)), NOW);
        assertThat(order.status()).isEqualTo(OrderStatus.CREATED);
        assertThat(order.totalCents()).isEqualTo(2150);
        assertThat(order.createdAt()).isEqualTo(NOW);
        assertThat(order.id()).isNotNull();
    }

    @Test
    void itemsCannotBeChangedFromOutside() {
        List<OrderItem> items = new ArrayList<>(List.of(new OrderItem("Pizza", 1, 950)));
        Order order = Order.create("c1", "r1", items, NOW);
        items.add(new OrderItem("Free lunch", 1, 1));
        assertThat(order.items()).hasSize(1);
        assertThatThrownBy(() -> order.items().add(new OrderItem("x", 1, 1)))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void overflowingTotalFailsLoudlyInsteadOfWrappingAround() {
        List<OrderItem> items = List.of(new OrderItem("Gold", 50, Long.MAX_VALUE / 10));
        assertThatThrownBy(() -> Order.create("c1", "r1", items, NOW)).isInstanceOf(ArithmeticException.class);
    }
}
```

Create `order/OrderServiceTest.java` in the test folder. The service without Spring or HTTP; it
grows in Tasks 2 and 4:

```java
package com.amigoscode.orderapi.order;

import com.amigoscode.orderapi.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The service without Spring or HTTP. */
class OrderServiceTest {

    final MutableClock clock = new MutableClock(Instant.parse("2026-09-30T12:00:00Z"));
    final OrderService service = new OrderService(new InMemoryOrderRepository(), clock);

    static CreateOrderRequest request(String customer, int quantity) {
        return new CreateOrderRequest(customer, "rest-42", List.of(new OrderItemRequest("Pizza", quantity, 950L)));
    }

    @Test
    void getUnknownOrderThrowsNotFound() {
        assertThatThrownBy(() -> service.get(UUID.randomUUID())).isInstanceOf(OrderNotFoundException.class);
    }
}
```

The imports are the full list the class needs by Task 4. Unused imports are allowed in Java.

Now the HTTP test. Replace the whole of `OrderApiTest.java` with:

```java
package com.amigoscode.orderapi;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static com.amigoscode.orderapi.OrderJson.newCustomer;
import static com.amigoscode.orderapi.OrderJson.order;
import static com.amigoscode.orderapi.OrderJson.orderWithItems;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.endsWith;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Stories 1 to 3 over HTTP. The rate limit is set high so it never gets in the way here. */
@SpringBootTest(properties = "orders.rate-limit.capacity=10000")
@AutoConfigureMockMvc
class OrderApiTest {

    @Autowired
    MockMvc mvc;

    @Test
    void projectIsWiredUp() {
        assertThat(mvc).isNotNull();
    }

    String create(String body) throws Exception {
        MvcResult result = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andReturn();
        return JsonPath.read(result.getResponse().getContentAsString(), "$.id");
    }

    @Nested
    class Story1CreateAndGet {

        @Test
        void createsAnOrderAndReadsItBack() throws Exception {
            String customer = newCustomer();
            MvcResult created = mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(customer)))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.id").isNotEmpty())
                    .andExpect(jsonPath("$.status").value("CREATED"))
                    .andExpect(jsonPath("$.totalCents").value(2150))
                    .andExpect(jsonPath("$.customerId").value(customer))
                    .andExpect(jsonPath("$.restaurantId").value("rest-42"))
                    .andExpect(jsonPath("$.items", hasSize(2)))
                    .andReturn();
            String id = JsonPath.read(created.getResponse().getContentAsString(), "$.id");
            assertThat(created.getResponse().getHeader("Location")).endsWith("/orders/" + id);

            mvc.perform(get("/orders/{id}", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.id").value(id))
                    .andExpect(jsonPath("$.status").value("CREATED"))
                    .andExpect(jsonPath("$.totalCents").value(2150))
                    .andExpect(jsonPath("$.items[0].name").value("Margherita"))
                    .andExpect(jsonPath("$.items[0].quantity").value(2))
                    .andExpect(jsonPath("$.items[0].priceCents").value(950));
        }

        @Test
        void totalIsComputedByTheServerAndAnyClientTotalIsIgnored() throws Exception {
            String body = """
                    { "customerId": "%s", "restaurantId": "rest-42", "totalCents": 1,
                      "items": [ { "name": "Burger", "quantity": 3, "priceCents": 1299 } ] }
                    """.formatted(newCustomer());
            mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isCreated())
                    .andExpect(jsonPath("$.totalCents").value(3897));
        }

        @Test
        void eachOrderGetsItsOwnId() throws Exception {
            String customer = newCustomer();
            assertThat(create(order(customer))).isNotEqualTo(create(order(customer)));
        }

        @Test
        void unknownOrderIs404() throws Exception {
            mvc.perform(get("/orders/{id}", "00000000-0000-0000-0000-000000000000"))
                    .andExpect(status().isNotFound());
        }
    }
}
```

- `@SpringBootTest` starts the whole application; `@AutoConfigureMockMvc` gives you `MockMvc`,
  which sends requests to it without opening a real port.
- The `properties` line sets the rate limit very high. There is no rate limit yet, so it does
  nothing now; in Task 5 it stops the limit from failing these tests.
- `@Nested` groups the tests by story. Tasks 2 and 3 each add one nested class.
- The second test sends `"totalCents": 1` and expects `3897`. `CreateOrderRequest` has no
  `totalCents` field, so Jackson ignores it. **Ask the interviewer what a malicious client would
  send** if the server trusted the total: `1` cent for a big order.
- Some imports are for the tests you add in Tasks 2 and 3.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.807 s -- in com.amigoscode.orderapi.OrderApiTest$Story1CreateAndGet
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.032 s -- in com.amigoscode.orderapi.OrderApiTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.017 s -- in com.amigoscode.orderapi.order.OrderServiceTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.024 s -- in com.amigoscode.orderapi.order.OrderTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

9 tests: 5 HTTP tests, 1 service test, 3 `Order` tests. `Story1CreateAndGet` has 4 tests but
shows 5: Maven counts `projectIsWiredUp`, from the outer class, in the first nested line it
prints. The outer `OrderApiTest` line shows 0. The total is what matters.

### Break it on purpose

In `OrderItem.java`, change `Math.multiplyExact(quantity, priceCents)` to `quantity * priceCents`
and run `./mvnw test` again:

```
[ERROR] Tests run: 3, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.099 s <<< FAILURE! -- in com.amigoscode.orderapi.order.OrderTest
[ERROR] com.amigoscode.orderapi.order.OrderTest.overflowingTotalFailsLoudlyInsteadOfWrappingAround -- Time elapsed: 0.004 s <<< FAILURE!
Expecting code to raise a throwable.
...
[ERROR] Tests run: 9, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

`50 × (Long.MAX_VALUE / 10)` does not fit in a `long`. With plain `*` it wraps around to a wrong
number, and the order is created anyway. Put `Math.multiplyExact` back.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/1`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=1
```

```
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.009 s -- in com.amigoscode.orderapi.Task1CreateAndReadCheck
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- `201` plus a `Location` header for a create. `404` for an unknown id, never `500` or `200` with
  an empty body.
- The server computes the total. Never trust a number the client could fake.
- Money is a whole number of cents in a `long`, with overflow checks.

---

## Task 2: List, Update, Cancel (30 min)

**The idea:** list one customer's orders a page at a time, newest first. While an order is still
`CREATED`, the customer can replace its items or cancel it. Cancelling does not delete anything:
it moves the order to `CANCELLED`, and a cancelled order cannot change any more.

### Step 1: the rules live in the order

Create `order/OrderNotModifiableException.java`:

```java
package com.amigoscode.orderapi.order;

import java.util.UUID;

public class OrderNotModifiableException extends RuntimeException {

    public OrderNotModifiableException(UUID id, OrderStatus status) {
        super("Order " + id + " is " + status + " and can no longer be changed");
    }
}
```

In `Order.java`, add these three methods above `totalOf`:

```java
    Order withItems(List<OrderItem> newItems) {
        requireModifiable();
        return new Order(id, customerId, restaurantId, newItems, status, totalOf(newItems), createdAt);
    }

    /** Cancelling twice is a no-op, so a retried cancel gets the same answer as the first. */
    Order cancel() {
        return status == OrderStatus.CANCELLED
                ? this
                : new Order(id, customerId, restaurantId, items, OrderStatus.CANCELLED, totalCents, createdAt);
    }

    private void requireModifiable() {
        if (status != OrderStatus.CREATED) {
            throw new OrderNotModifiableException(id, status);
        }
    }
```

- Each method returns a **new** `Order`. The old one never changes.
- `withItems` checks the status first. "Only a `CREATED` order can change" is a rule about orders,
  so it lives in `Order`, not in the controller.
- `cancel` on a cancelled order returns the same object. Cancelling twice is not an error: a client
  that retries a cancel after a timeout gets the same answer as the first time. That is the
  decision the task asks you to make and say out loud.

### Step 2: the repository, complete

Replace `order/InMemoryOrderRepository.java` with:

```java
package com.amigoscode.orderapi.order;

import org.springframework.stereotype.Repository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.UnaryOperator;

@Repository
public class InMemoryOrderRepository {

    /** Newest first; the id breaks ties so paging is stable when two orders share an instant. */
    private static final Comparator<Order> NEWEST_FIRST =
            Comparator.comparing(Order::createdAt).reversed().thenComparing(Order::id);

    private final ConcurrentMap<UUID, Order> orders = new ConcurrentHashMap<>();

    public Order save(Order order) {
        orders.put(order.id(), order);
        return order;
    }

    public Optional<Order> findById(UUID id) {
        return Optional.ofNullable(orders.get(id));
    }

    /**
     * Applies {@code change} atomically: two concurrent updates to the same order cannot both read
     * the old version. Empty when there is no such order.
     */
    public Optional<Order> update(UUID id, UnaryOperator<Order> change) {
        return Optional.ofNullable(orders.computeIfPresent(id, (key, current) -> change.apply(current)));
    }

    public List<Order> findByCustomerId(String customerId) {
        return orders.values().stream()
                .filter(order -> order.customerId().equals(customerId))
                .sorted(NEWEST_FIRST)
                .toList();
    }
}
```

`update` is the important one. Look at what could go wrong with the obvious version:

```java
Order current = orders.get(id);       // thread A reads CREATED; thread B reads CREATED
Order next = change.apply(current);   // A: new items; B: cancelled
orders.put(id, next);                 // A writes, then B writes, or the other way round
```

If B (the cancel) writes first and A (the update) writes second, the stored order has the new items
and status `CREATED`: the cancel is lost. `computeIfPresent` runs the function and stores its result
as one step: while it runs for this key, another `computeIfPresent` for the same key waits. So
`change.apply` always sees the latest order, and `withItems` sees `CANCELLED` and refuses.

If the function throws (an `OrderNotModifiableException`), nothing is stored and the exception
comes out of `update`.

`NEWEST_FIRST` sorts by `createdAt`, newest first, then by `id`. Two orders created in the same
instant would otherwise have no fixed order, and the same order could show up on page 1 and on
page 2.

### Step 3: the service

In `OrderService.java`, replace everything from `// Story 2` down to `// Story 4` with:

```java
    // Story 2

    public OrderPage listForCustomer(String customerId, int page, int size) {
        List<Order> all = repository.findByCustomerId(customerId);
        int from = (int) Math.min((long) page * size, all.size());
        int to = Math.min(from + size, all.size());
        int totalPages = (all.size() + size - 1) / size;
        return new OrderPage(all.subList(from, to), page, size, all.size(), totalPages);
    }

    public Order updateItems(UUID id, UpdateOrderItemsRequest request) {
        List<OrderItem> items = request.items().stream().map(OrderItemRequest::toItem).toList();
        return repository.update(id, order -> order.withItems(items))
                .orElseThrow(() -> new OrderNotFoundException(id));
    }

    public Order cancel(UUID id) {
        return repository.update(id, Order::cancel).orElseThrow(() -> new OrderNotFoundException(id));
    }

    // Story 4
```

- Paging is plain arithmetic on the sorted list. `from` is capped at the list size, so a page past
  the end gives an empty list, not an exception.
- `(long) page * size`: `page` can be up to `Integer.MAX_VALUE`, and `page * size` in `int` would
  overflow to a negative number. Multiplying as `long` first avoids that.
- `(all.size() + size - 1) / size` is "divide and round up": 5 orders at 2 per page is 3 pages.
- `updateItems` and `cancel` both go through `repository.update`, so both are atomic.

### Step 4: the controller

In `OrderController.java`, replace the import block with:

```java
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;
```

Then replace the three Story 2 stubs, from `/** Story 2: one page of a customer's orders. */` to
the end of the class, with:

```java
    /** Story 2. */
    @GetMapping
    public OrderPage list(@RequestParam @NotBlank String customerId,
                          @RequestParam(defaultValue = "0") @Min(0) int page,
                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return orders.listForCustomer(customerId, page, size);
    }

    /** Story 2. PUT because the body replaces the whole item list. */
    @PutMapping("/{id}")
    public Order updateItems(@PathVariable UUID id, @RequestBody UpdateOrderItemsRequest request) {
        return orders.updateItems(id, request);
    }

    /**
     * Story 2. Cancel is a state transition, not a deletion: the order stays readable (the customer,
     * support and the restaurant all still need it), so it is a POST to a sub-resource rather than
     * DELETE. Cancelling a cancelled order returns it unchanged, so retries are safe.
     */
    @PostMapping("/{id}/cancel")
    public Order cancel(@PathVariable UUID id) {
        return orders.cancel(id);
    }
```

- Task 3 adds `@Valid` to the `PUT` body. For now the body is not checked.
- `@NotBlank`, `@Min` and `@Max` on plain parameters: Spring checks them before the method runs and
  answers `400` if one fails. A missing `customerId` is also a `400`, because `@RequestParam` is
  required by default.
- `size` is capped at 100 so one request cannot ask for a million orders.
- **Cancel is `POST /orders/{id}/cancel`, not `DELETE /orders/{id}`.** The order still exists after a
  cancel: the customer, support and the restaurant all still need to read it. `DELETE` says "this
  resource is gone", and a later `GET` should then be `404`. A cancel is a change of state, so it is
  an action on the order. Both are acceptable in an interview if you justify the choice.
- **`PUT`, not `PATCH`**, because the body is the complete new list of items. `PATCH` would mean
  "change only these fields".

### Step 5: 409 for a cancelled order

In `ApiExceptionHandler.java`, add the import:

```java
import com.amigoscode.orderapi.order.OrderNotFoundException;
import com.amigoscode.orderapi.order.OrderNotModifiableException;
```

and this handler, below `notFound`:

```java
    @ExceptionHandler(OrderNotModifiableException.class)
    ProblemDetail notModifiable(OrderNotModifiableException e) {
        return problem(HttpStatus.CONFLICT, "Order can no longer be changed", e.getMessage());
    }
```

`409 Conflict` means "the request is valid, but it conflicts with the current state of the
resource". That is exactly "you cannot change an order that is already cancelled".

### Step 6: the tests

In `OrderTest.java`, add these two tests above `itemsCannotBeChangedFromOutside`:

```java
    @Test
    void changingItemsRecomputesTheTotalAndKeepsIdentity() {
        Order order = Order.create("c1", "r1", List.of(new OrderItem("Pizza", 1, 950)), NOW);
        Order updated = order.withItems(List.of(new OrderItem("Salad", 3, 700)));
        assertThat(updated.id()).isEqualTo(order.id());
        assertThat(updated.totalCents()).isEqualTo(2100);
        assertThat(order.totalCents()).isEqualTo(950); // the original is untouched
    }

    @Test
    void cancelledOrderCannotBeChangedButCanBeCancelledAgain() {
        Order cancelled = Order.create("c1", "r1", List.of(new OrderItem("Pizza", 1, 950)), NOW).cancel();
        assertThat(cancelled.status()).isEqualTo(OrderStatus.CANCELLED);
        assertThat(cancelled.cancel()).isSameAs(cancelled);
        assertThatThrownBy(() -> cancelled.withItems(List.of(new OrderItem("Salad", 1, 700))))
                .isInstanceOf(OrderNotModifiableException.class);
    }
```

Add to `OrderServiceTest`:

```java
    @Test
    void listsNewestFirstWithPagingMaths() {
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(service.place(request("alice", 1)).id());
            clock.advance(Duration.ofSeconds(1));
        }
        service.place(request("bob", 1));

        OrderPage first = service.listForCustomer("alice", 0, 2);
        assertThat(first.orders()).extracting(Order::id).containsExactly(ids.get(4), ids.get(3));
        assertThat(first.totalElements()).isEqualTo(5);
        assertThat(first.totalPages()).isEqualTo(3);

        OrderPage last = service.listForCustomer("alice", 2, 2);
        assertThat(last.orders()).extracting(Order::id).containsExactly(ids.get(0));

        assertThat(service.listForCustomer("alice", 3, 2).orders()).isEmpty();
        assertThat(service.listForCustomer("alice", Integer.MAX_VALUE, 100).orders()).isEmpty();
    }

    @Test
    void ordersPlacedAtTheSameInstantAreListedInIdOrder() {
        // The clock does not move, so all five share one createdAt. The id breaks the tie: every
        // call lists them in the same order, so page 2 never repeats an order from page 1.
        List<UUID> ids = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            ids.add(service.place(request("alice", 1)).id());
        }
        assertThat(service.listForCustomer("alice", 0, 5).orders())
                .extracting(Order::id)
                .containsExactlyElementsOf(ids.stream().sorted().toList());
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void anUpdateRacingACancelNeverChangesACancelledOrder() throws Exception {
        for (int round = 0; round < 200; round++) {
            UUID id = service.place(request("alice", 1)).id();
            UpdateOrderItemsRequest update = new UpdateOrderItemsRequest(List.of(new OrderItemRequest("Salad", 3, 700L)));

            ExecutorService pool = Executors.newFixedThreadPool(2);
            CountDownLatch start = new CountDownLatch(1);
            Future<Boolean> updated = pool.submit(() -> {
                start.await();
                try {
                    service.updateItems(id, update);
                    return true;
                } catch (OrderNotModifiableException e) {
                    return false;
                }
            });
            Future<Order> cancelled = pool.submit(() -> {
                start.await();
                return service.cancel(id);
            });
            start.countDown();
            boolean updateWon = updated.get();
            Order afterCancel = cancelled.get();
            pool.shutdown();

            // Either the update landed first and the cancel kept it, or the cancel won and the update was refused.
            Order finalOrder = service.get(id);
            assertThat(finalOrder.status()).isEqualTo(OrderStatus.CANCELLED);
            assertThat(finalOrder.totalCents()).isEqualTo(updateWon ? 2100 : 950);
            assertThat(afterCancel).isEqualTo(finalOrder);
        }
    }
```

- The first test moves the `MutableClock` one second between orders, so "newest first" has a known
  answer. The last two lines ask for pages far past the end, including `Integer.MAX_VALUE`, to prove
  the paging maths does not overflow.
- The second keeps the clock still, so all five orders have the same `createdAt`. Only the id
  decides the order.
- The third starts an update and a cancel at the same moment, 200 times. A `CountDownLatch` is the
  start gate: both threads wait on `start.await()`, and `start.countDown()` releases them together.
  There are only two correct endings. Either the update ran first (new total `3 × 700 = 2100`, then
  cancelled), or the cancel ran first (the update is refused, the total stays `950`). The order must
  be `CANCELLED` either way.

Add the Story 2 tests to `OrderApiTest`, after the `Story1CreateAndGet` class:

```java
    @Nested
    class Story2ListUpdateCancel {

        @Test
        void listsOnlyTheCustomersOrdersPaginated() throws Exception {
            String customer = newCustomer();
            for (int i = 0; i < 5; i++) create(order(customer));
            create(order(newCustomer())); // someone else's

            Set<String> seen = new HashSet<>();
            for (int page = 0; page < 3; page++) {
                MvcResult result = mvc.perform(get("/orders").param("customerId", customer)
                                .param("page", String.valueOf(page)).param("size", "2"))
                        .andExpect(status().isOk())
                        .andExpect(jsonPath("$.page").value(page))
                        .andExpect(jsonPath("$.size").value(2))
                        .andExpect(jsonPath("$.totalElements").value(5))
                        .andExpect(jsonPath("$.totalPages").value(3))
                        .andExpect(jsonPath("$.orders", hasSize(page < 2 ? 2 : 1)))
                        .andReturn();
                List<String> ids = JsonPath.read(result.getResponse().getContentAsString(), "$.orders[*].id");
                seen.addAll(ids);
            }
            assertThat(seen).hasSize(5); // pages do not overlap
        }

        @Test
        void pageBeyondTheEndIsEmptyNotAnError() throws Exception {
            String customer = newCustomer();
            create(order(customer));
            mvc.perform(get("/orders").param("customerId", customer).param("page", "7"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.orders", hasSize(0)))
                    .andExpect(jsonPath("$.totalElements").value(1));
        }

        @Test
        void customerWithNoOrdersGetsAnEmptyPage() throws Exception {
            mvc.perform(get("/orders").param("customerId", newCustomer()))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.orders", hasSize(0)))
                    .andExpect(jsonPath("$.totalPages").value(0));
        }

        @Test
        void listingWithoutCustomerIdOrWithBadPagingIs400() throws Exception {
            mvc.perform(get("/orders")).andExpect(status().isBadRequest());
            mvc.perform(get("/orders").param("customerId", " ")).andExpect(status().isBadRequest());
            mvc.perform(get("/orders").param("customerId", "c").param("page", "-1")).andExpect(status().isBadRequest());
            mvc.perform(get("/orders").param("customerId", "c").param("size", "0")).andExpect(status().isBadRequest());
            mvc.perform(get("/orders").param("customerId", "c").param("size", "101")).andExpect(status().isBadRequest());
        }

        @Test
        void pagingBoundariesAreAccepted() throws Exception {
            mvc.perform(get("/orders").param("customerId", "c").param("page", "0").param("size", "1"))
                    .andExpect(status().isOk());
            mvc.perform(get("/orders").param("customerId", "c").param("size", "100"))
                    .andExpect(status().isOk());
        }

        @Test
        void updatesItemsAndRecomputesTheTotal() throws Exception {
            String id = create(order(newCustomer()));
            String body = """
                    { "items": [ { "name": "Calzone", "quantity": 1, "priceCents": 1100 } ] }
                    """;
            mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.items", hasSize(1)))
                    .andExpect(jsonPath("$.totalCents").value(1100));
            mvc.perform(get("/orders/{id}", id)).andExpect(jsonPath("$.totalCents").value(1100));
        }

        @Test
        void cancelsAnOrderAndCancellingAgainIsHarmless() throws Exception {
            String id = create(order(newCustomer()));
            mvc.perform(post("/orders/{id}/cancel", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
            mvc.perform(post("/orders/{id}/cancel", id))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.status").value("CANCELLED"));
            mvc.perform(get("/orders/{id}", id)).andExpect(jsonPath("$.status").value("CANCELLED"));
        }

        @Test
        void updatingACancelledOrderIs409() throws Exception {
            String id = create(order(newCustomer()));
            mvc.perform(post("/orders/{id}/cancel", id)).andExpect(status().isOk());
            mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "items": [ { "name": "Calzone", "quantity": 1, "priceCents": 1100 } ] }
                                    """))
                    .andExpect(status().isConflict());
        }

        @Test
        void updatingOrCancellingAnUnknownOrderIs404() throws Exception {
            String unknown = "00000000-0000-0000-0000-000000000000";
            mvc.perform(put("/orders/{id}", unknown).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "items": [ { "name": "Calzone", "quantity": 1, "priceCents": 1100 } ] }
                                    """))
                    .andExpect(status().isNotFound());
            mvc.perform(post("/orders/{id}/cancel", unknown)).andExpect(status().isNotFound());
        }
    }
```

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.406 s -- in com.amigoscode.orderapi.OrderApiTest$Story2ListUpdateCancel
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.082 s -- in com.amigoscode.orderapi.OrderApiTest$Story1CreateAndGet
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.867 s -- in com.amigoscode.orderapi.OrderApiTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.415 s -- in com.amigoscode.orderapi.order.OrderServiceTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.013 s -- in com.amigoscode.orderapi.order.OrderTest
[INFO] Tests run: 23, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

23 tests: 14 over HTTP (`projectIsWiredUp` is counted in whichever nested class Maven prints first;
here `Story2ListUpdateCancel`), 4 for the service, 5 for `Order`.

### Break it on purpose

Make `update` in `InMemoryOrderRepository` non-atomic: replace its body with the obvious version.

```java
        Order current = orders.get(id);
        if (current == null) return Optional.empty();
        Order next = change.apply(current);
        orders.put(id, next);
        return Optional.of(next);
```

Run `./mvnw test`:

```
[ERROR] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.071 s <<< FAILURE! -- in com.amigoscode.orderapi.order.OrderServiceTest
[ERROR] com.amigoscode.orderapi.order.OrderServiceTest.anUpdateRacingACancelNeverChangesACancelledOrder -- Time elapsed: 0.054 s <<< FAILURE!
expected: CANCELLED
 but was: CREATED
...
[ERROR] Tests run: 23, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

In one of the 200 rounds, both threads read the `CREATED` order. The cancel wrote `CANCELLED`, then
the update wrote its copy, still `CREATED`, on top. The customer was told "cancelled" (the cancel
returned `200`), and the restaurant still sees a live order. In our runs it failed every time.
Sometimes it fails on the total check instead: the same race, the other way round.

Notice that every other test still passes. Each request alone is correct; only two at once break.

Put the `computeIfPresent` version back.

### Check it

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.423 s -- in com.amigoscode.orderapi.Task2ListUpdateCancelCheck
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- A cancel is a state change, so it is `POST .../cancel` and the order stays readable. Cancelling
  twice returns the same answer.
- `409` when the request is fine but the order's state does not allow it.
- Read, change, write on shared data is a race. `computeIfPresent` makes it one atomic step for one
  key, and an immutable `Order` makes the "change" part safe to retry or refuse.
- Related concept projects: [Thread safety](../concepts/junior-mid/06-thread-safety/) and
  [Pagination](../concepts/junior-mid/11-pagination/) (offset paging, which this is, and keyset
  paging, which scales better).

---

## Task 3: Validation and Error Bodies (25 min)

**The idea:** reject bad input before it reaches the service, with Bean Validation annotations on
the request records. Every error, whether yours or Spring's, comes back in the same shape: an RFC
9457 `ProblemDetail`, and for a `400` an `errors` map that names each bad field.

With the Task 2 code, nothing checks the input. We sent these to it (with a throwaway test) to see
what happens:

| Request body | Answer |
|---|---|
| one item with `"quantity": 0` | `201`, an order with `"totalCents": 0` |
| `"customerId": " "` | `201`, an order nobody can list |
| an item without `priceCents` | `NullPointerException`: `toItem()` unboxes a `null` `Long` |
| no `items` at all | `NullPointerException` in `place` |

A `NullPointerException` from a controller is a `500`. The client's mistake looks like our bug.

### Step 1: annotate the requests

Replace `order/CreateOrderRequest.java` with:

```java
package com.amigoscode.orderapi.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** Body of {@code POST /orders}. There is no total: the server computes it. */
public record CreateOrderRequest(
        @NotBlank String customerId,
        @NotBlank String restaurantId,
        @NotEmpty List<@Valid @NotNull OrderItemRequest> items) {
}
```

Replace `order/OrderItemRequest.java` with:

```java
package com.amigoscode.orderapi.order;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

/**
 * One line of an incoming order. Boxed types so a missing field arrives as {@code null} and fails
 * validation instead of silently becoming {@code 0}. The price has a ceiling (10,000.00) so that
 * no valid order can overflow a {@code long} total: without it, a price near {@code Long.MAX_VALUE}
 * made {@code Math.multiplyExact} throw and the client got a 500.
 */
public record OrderItemRequest(
        @NotBlank String name,
        @NotNull @Min(1) @Max(50) Integer quantity,
        @NotNull @Positive @Max(1_000_000) Long priceCents) {

    OrderItem toItem() {
        return new OrderItem(name, quantity, priceCents);
    }
}
```

Replace `order/UpdateOrderItemsRequest.java` with:

```java
package com.amigoscode.orderapi.order;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import java.util.List;

/** Body of {@code PUT /orders/{id}}: the full replacement list of items. */
public record UpdateOrderItemsRequest(@NotEmpty List<@Valid @NotNull OrderItemRequest> items) {
}
```

- `@NotBlank` rejects `null`, `""` and `"   "`. `@NotNull` would accept `"   "`.
- `@NotEmpty` on the list rejects a missing list and an empty one.
- `List<@Valid @NotNull OrderItemRequest>`: the annotations **inside** the `<...>` apply to each
  element. `@NotNull` rejects `[ null ]`. `@Valid` tells the validator to go into each item and
  check its own annotations. Without it, only the list itself is checked, and an item with
  `quantity` `0` gets through.
- `Integer` and `Long`, not `int` and `long`. A missing `quantity` is then `null`, and `@NotNull`
  rejects it. With `int` it would silently be `0`.
- `@Min(1) @Max(50)` includes both ends: 1 and 50 are allowed.
- `@Max(1_000_000)` on the price is a ceiling of 10,000.00 per item. It is not about expensive
  pizza: it guarantees the total always fits in a `long`. Without it, a price close to
  `Long.MAX_VALUE` makes `Math.multiplyExact` throw, and the client gets a `500`. You will see that
  below.

### Step 2: no silent rounding

Jackson, the JSON library, turns `"quantity": 1.5` into `1` and `"priceCents": 9.99` into `9`
without telling anyone. A client that sends euros by mistake would get its pizza for 9 cents. In
`src/main/resources/application.yml`, below `name: order-api`, add the `jackson` block so the top
of the file reads:

```yaml
spring:
  application:
    name: order-api
  jackson:
    deserialization:
      # "quantity": 1.5 or "priceCents": 9.99 is a 400, not silently cut down to 1 or 9.
      accept-float-as-int: false
```

Now a fraction where a whole number is expected fails to parse, and Spring answers `400`.

### Step 3: switch validation on in the controller

In `OrderController.java`, replace the three `jakarta.validation` imports with five:

```java
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
```

Change the two parameters of `create` to:

```java
            @RequestHeader(name = "Idempotency-Key", required = false) @Size(min = 1, max = 255) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
```

and the first line of `updateItems` to:

```java
    public Order updateItems(@PathVariable UUID id, @Valid @RequestBody UpdateOrderItemsRequest request) {
```

- Annotations on a record do nothing by themselves. `@Valid` on the `@RequestBody` tells Spring to
  validate the body before calling the method.
- `@Size(min = 1, max = 255)` on the header is for Task 4: an empty or huge `Idempotency-Key` is
  rejected now, while you are writing the validation. A missing header is still fine (`null` is
  valid for `@Size`).

### Step 4: one error format for everything

In `ApiExceptionHandler.java`, replace the imports with:

```java
import com.amigoscode.orderapi.order.OrderNotFoundException;
import com.amigoscode.orderapi.order.OrderNotModifiableException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

import java.util.Map;
import java.util.TreeMap;
```

and add these three methods above `problem`:

```java
    /** A {@code @Valid} request body failed: answer with a field-by-field {@code errors} map. */
    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> errors = new TreeMap<>();
        e.getBindingResult().getFieldErrors()
                .forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
        return invalid(e, errors, headers, status, request);
    }

    /**
     * Same thing when a handler also has constraints on plain parameters (the Idempotency-Key
     * header, page and size): Spring then validates the whole method and raises this instead.
     */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(
            HandlerMethodValidationException e, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        Map<String, String> errors = new TreeMap<>();
        for (ParameterValidationResult result : e.getParameterValidationResults()) {
            if (result instanceof ParameterErrors bodyErrors) {
                bodyErrors.getFieldErrors()
                        .forEach(error -> errors.putIfAbsent(error.getField(), error.getDefaultMessage()));
            } else {
                String name = result.getMethodParameter().getParameterName();
                result.getResolvableErrors()
                        .forEach(error -> errors.putIfAbsent(name, error.getDefaultMessage()));
            }
        }
        return invalid(e, errors, headers, status, request);
    }

    private ResponseEntity<Object> invalid(Exception e, Map<String, String> errors,
                                           HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ProblemDetail body = problem(HttpStatus.BAD_REQUEST, "Invalid request", "The request has invalid fields");
        body.setProperty("errors", errors);
        return handleExceptionInternal(e, body, headers, status, request);
    }
```

Two different exceptions mean "validation failed", and that surprises people:

| The handler method has... | Spring throws |
|---|---|
| `@Valid @RequestBody` only | `MethodArgumentNotValidException` |
| also a constraint on a plain parameter (`@Size` on a header, `@Min` on `page`) | `HandlerMethodValidationException` |

After Step 3, `create` has `@Size` on its header, so a bad body on `POST /orders` raises the
**second** one. `PUT` has only `@Valid @RequestBody`, so it raises the first. If you override only
one, half your `400`s lose their `errors` map.

- Both overrides build the same thing: a `TreeMap` from field name (`items[0].quantity`) to message.
  `TreeMap` keeps the keys sorted, so the body is the same every time.
- `putIfAbsent` keeps one message per field when a field breaks two rules.
- For a plain parameter, the name comes from the Java parameter (`size`, `idempotencyKey`). Spring
  Boot's Maven setup compiles with `-parameters`, so those names are available at runtime.
- `handleExceptionInternal` is the parent class's method that writes the response. Calling it keeps
  the rest of Spring's error handling the same.
- Malformed JSON, a non-UUID id, a fraction for a whole number, a missing `customerId`, a wrong
  `Content-Type`: Spring raises its own exceptions for those, and `ResponseEntityExceptionHandler`
  already turns each one into a `ProblemDetail`. That is why the class extends it.

### Step 5: the tests

Add the Story 3 tests to `OrderApiTest`, after `Story2ListUpdateCancel`:

```java
    @Nested
    class Story3ValidationAndErrors {

        void expectInvalid(String body, String field) throws Exception {
            mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(body))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(400))
                    .andExpect(jsonPath("$.title").value("Invalid request"))
                    .andExpect(jsonPath("$.errors['" + field + "']").isNotEmpty());
        }

        @Test
        void emptyOrMissingItemsAreRejected() throws Exception {
            expectInvalid(orderWithItems(newCustomer(), "[]"), "items");
            expectInvalid("""
                    { "customerId": "c", "restaurantId": "r" }
                    """, "items");
        }

        @Test
        void quantityMustBeBetween1And50() throws Exception {
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "quantity": 0, "priceCents": 900 } ]"""), "items[0].quantity");
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "quantity": 51, "priceCents": 900 } ]"""), "items[0].quantity");
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "priceCents": 900 } ]"""), "items[0].quantity");
        }

        @Test
        void missingPriceAndNullItemsAreErrorsNotZeros() throws Exception {
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "quantity": 1 } ]"""), "items[0].priceCents");
            expectInvalid(orderWithItems(newCustomer(), "[ null ]"), "items[0]");
        }

        @Test
        void boundaryQuantitiesAreAccepted() throws Exception {
            create(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "quantity": 1, "priceCents": 900 },
                      { "name": "Water", "quantity": 50, "priceCents": 100 } ]"""));
        }

        @Test
        void priceMustBePositive() throws Exception {
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "quantity": 1, "priceCents": 0 } ]"""), "items[0].priceCents");
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Pizza", "quantity": 1, "priceCents": -5 } ]"""), "items[0].priceCents");
        }

        @Test
        void priceHasACeilingSoTheTotalCannotOverflow() throws Exception {
            // Without the ceiling, this one overflows in Math.multiplyExact and the client gets a 500.
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Gold", "quantity": 2, "priceCents": 9223372036854775807 } ]"""), "items[0].priceCents");
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "Caviar", "quantity": 1, "priceCents": 1000001 } ]"""), "items[0].priceCents");
            create(orderWithItems(newCustomer(), """
                    [ { "name": "Caviar", "quantity": 50, "priceCents": 1000000 } ]"""));
        }

        @Test
        void fractionsAreRejectedNotRoundedDown() throws Exception {
            for (String item : List.of(
                    "{ \"name\": \"Pizza\", \"quantity\": 1.5, \"priceCents\": 900 }",
                    "{ \"name\": \"Pizza\", \"quantity\": 1, \"priceCents\": 9.99 }")) {
                mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON)
                                .content(orderWithItems(newCustomer(), "[" + item + "]")))
                        .andExpect(status().isBadRequest())
                        .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
            }
        }

        @Test
        void everyInvalidFieldIsNamedInOneResponse() throws Exception {
            mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(orderWithItems(" ", """
                            [ { "name": "", "quantity": 0, "priceCents": 0 } ]""")))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.customerId").isNotEmpty())
                    .andExpect(jsonPath("$.errors['items[0].name']").isNotEmpty())
                    .andExpect(jsonPath("$.errors['items[0].quantity']").isNotEmpty())
                    .andExpect(jsonPath("$.errors['items[0].priceCents']").isNotEmpty());
        }

        @Test
        void namesAndIdsMustNotBeBlank() throws Exception {
            expectInvalid(orderWithItems(" ", """
                    [ { "name": "Pizza", "quantity": 1, "priceCents": 900 } ]"""), "customerId");
            expectInvalid(orderWithItems(newCustomer(), """
                    [ { "name": "", "quantity": 1, "priceCents": 900 } ]"""), "items[0].name");
            expectInvalid("""
                    { "customerId": "c", "items": [ { "name": "Pizza", "quantity": 1, "priceCents": 900 } ] }
                    """, "restaurantId");
            expectInvalid("""
                    { "customerId": "c", "restaurantId": " ", "items": [ { "name": "Pizza", "quantity": 1, "priceCents": 900 } ] }
                    """, "restaurantId");
        }

        @Test
        void updateIsValidatedToo() throws Exception {
            String id = create(order(newCustomer()));
            mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content("{ \"items\": [] }"))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.items").isNotEmpty());
            mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON).content("""
                            { "items": [ { "name": "Calzone", "quantity": 0, "priceCents": 1100 } ] }
                            """))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors['items[0].quantity']").isNotEmpty());
            mvc.perform(get("/orders/{id}", id)).andExpect(jsonPath("$.totalCents").value(2150));
        }

        @Test
        void badPagingNamesTheOffendingParameter() throws Exception {
            mvc.perform(get("/orders").param("customerId", "c").param("size", "500"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.errors.size").isNotEmpty());
        }

        @Test
        void blankIdempotencyKeyIsNamedInTheErrors() throws Exception {
            mvc.perform(post("/orders").header("Idempotency-Key", "")
                            .contentType(MediaType.APPLICATION_JSON).content(order(newCustomer())))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.idempotencyKey").isNotEmpty());
        }

        @Test
        void notFoundIsAProblemDetail() throws Exception {
            mvc.perform(get("/orders/{id}", "00000000-0000-0000-0000-000000000000"))
                    .andExpect(status().isNotFound())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(404))
                    .andExpect(jsonPath("$.title").value("Order not found"))
                    .andExpect(jsonPath("$.detail").value(endsWith("not found")))
                    .andExpect(jsonPath("$.instance").value("/orders/00000000-0000-0000-0000-000000000000"));
        }

        @Test
        void conflictIsAProblemDetail() throws Exception {
            String id = create(order(newCustomer()));
            mvc.perform(post("/orders/{id}/cancel", id));
            mvc.perform(put("/orders/{id}", id).contentType(MediaType.APPLICATION_JSON)
                            .content("""
                                    { "items": [ { "name": "Calzone", "quantity": 1, "priceCents": 1100 } ] }
                                    """))
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .andExpect(jsonPath("$.status").value(409));
        }

        @Test
        void malformedJsonAndBadIdsAreProblemDetails() throws Exception {
            mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content("{ not json"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
            mvc.perform(get("/orders/{id}", "not-a-uuid"))
                    .andExpect(status().isBadRequest())
                    .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON));
        }

        @Test
        void locationHeaderPointsAtTheNewOrder() throws Exception {
            mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(newCustomer())))
                    .andExpect(header().string("Location", matchesPattern(".*/orders/[0-9a-f-]{36}")));
        }
    }
```

- `expectInvalid` checks four things at once: `400`, the `application/problem+json` content type,
  the title, and an entry in `errors` for the field you name. `errors['items[0].quantity']` uses
  brackets because the key itself contains dots and brackets.
- `boundaryQuantitiesAreAccepted` and the last line of `priceHasACeiling...` prove the limits are
  inclusive. A test that only checks bad values would pass with `@Min(2)` too.
- `updateIsValidatedToo` sends a `PUT` with `quantity` `0` and then checks that the order did not
  change.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.681 s -- in com.amigoscode.orderapi.OrderApiTest$Story2ListUpdateCancel
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.113 s -- in com.amigoscode.orderapi.OrderApiTest$Story1CreateAndGet
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.353 s -- in com.amigoscode.orderapi.OrderApiTest$Story3ValidationAndErrors
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.822 s -- in com.amigoscode.orderapi.OrderApiTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.251 s -- in com.amigoscode.orderapi.order.OrderServiceTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.003 s -- in com.amigoscode.orderapi.order.OrderTest
[INFO] Tests run: 39, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

39 tests: 16 more, all in `Story3ValidationAndErrors`.

### Break it on purpose

**1. The overflow.** In `OrderItemRequest.java`, delete `@Max(1_000_000)` from `priceCents` and run
`./mvnw test`:

```
[ERROR] Tests run: 16, Failures: 0, Errors: 1, Skipped: 0, Time elapsed: 0.280 s <<< FAILURE! -- in com.amigoscode.orderapi.OrderApiTest$Story3ValidationAndErrors
[ERROR] com.amigoscode.orderapi.OrderApiTest.priceHasACeilingSoTheTotalCannotOverflow -- Time elapsed: 0.019 s <<< ERROR!
jakarta.servlet.ServletException: Request processing failed: java.lang.ArithmeticException: long overflow
...
[ERROR] Tests run: 39, Failures: 0, Errors: 1, Skipped: 0
[INFO] BUILD FAILURE
```

The request was valid as far as the validator knew, so it reached `Order.create`, and
`Math.multiplyExact` threw. Nothing handles `ArithmeticException`, so it is a `500` with Spring's
default error body. (In `MockMvc` the exception reaches the test itself, which is what you see
here.) Overflow checks stop wrong totals, but they are a last line of defence. Validation should
make the overflow impossible. Put `@Max(1_000_000)` back.

**2. Silent rounding.** In `application.yml`, change `accept-float-as-int: false` to `true`:

```
[ERROR] Tests run: 16, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.308 s <<< FAILURE! -- in com.amigoscode.orderapi.OrderApiTest$Story3ValidationAndErrors
[ERROR] com.amigoscode.orderapi.OrderApiTest.fractionsAreRejectedNotRoundedDown -- Time elapsed: 0.013 s <<< FAILURE!
java.lang.AssertionError: Status expected:<400> but was:<201>
...
[ERROR] Tests run: 39, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

Scroll up in the output: `MockMvc` prints the request and the response of a failing test. The
request said `"quantity": 1.5`; the response says `"quantity":1` and `"totalCents":900`. Jackson
cut the fraction off, validation saw a valid `1`, and the order was created. Put `false` back.

**3. Only one of the two overrides.** Delete `handleHandlerMethodValidationException` (and its
javadoc) from `ApiExceptionHandler`, and run only the HTTP tests:

```bash
./mvnw test -Dtest='OrderApiTest*'
```

```
[ERROR]   OrderApiTest.badPagingNamesTheOffendingParameter No value at JSON path "$.errors.size"
[ERROR]   OrderApiTest.blankIdempotencyKeyIsNamedInTheErrors No value at JSON path "$.errors.idempotencyKey"
[ERROR]   OrderApiTest.emptyOrMissingItemsAreRejected JSON path "$.title" expected:<Invalid request> but was:<Bad Request>
[ERROR]   OrderApiTest.everyInvalidFieldIsNamedInOneResponse No value at JSON path "$.errors.customerId"
[ERROR]   OrderApiTest.missingPriceAndNullItemsAreErrorsNotZeros JSON path "$.title" expected:<Invalid request> but was:<Bad Request>
[ERROR]   OrderApiTest.namesAndIdsMustNotBeBlank JSON path "$.title" expected:<Invalid request> but was:<Bad Request>
[ERROR]   OrderApiTest.priceHasACeilingSoTheTotalCannotOverflow JSON path "$.title" expected:<Invalid request> but was:<Bad Request>
[ERROR]   OrderApiTest.priceMustBePositive JSON path "$.title" expected:<Invalid request> but was:<Bad Request>
[ERROR]   OrderApiTest.quantityMustBeBetween1And50 JSON path "$.title" expected:<Invalid request> but was:<Bad Request>
[ERROR] Tests run: 30, Failures: 9, Errors: 0, Skipped: 0
```

Every bad `POST` body still gets a `400`, but Spring's plain one, with no `errors` map, because
`create` has `@Size` on its header and so raises `HandlerMethodValidationException`. The bad paging
parameters fail for the same reason. `updateIsValidatedToo` still passes: the `PUT` method has no
plain-parameter constraints, so its errors come through `handleMethodArgumentNotValid`. That is the
table above, proven. Put the method back.

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.944 s -- in com.amigoscode.orderapi.Task3ValidationCheck
[INFO] Tests run: 14, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Validate at the edge with annotations: `@NotBlank`, `@NotEmpty`, `@NotNull`, `@Min`, `@Max`,
  `@Positive`, and `@Valid` to go into nested objects and list elements.
- Boxed types (`Integer`, `Long`) in requests, so "missing" is not the same as `0`.
- One `@RestControllerAdvice` extending `ResponseEntityExceptionHandler`: every error is a
  `ProblemDetail`, including Spring's own.
- Override both `handleMethodArgumentNotValid` and `handleHandlerMethodValidationException`.
- Related concept projects: [REST and error handling](../concepts/junior-mid/05-rest-and-error-handling/)
  and [Money as double](../concepts/junior-mid/13-money-as-double/).

---

## Task 4: Idempotent Retries (20 min)

**The idea:** the mobile app sends `POST /orders`, the answer is slow, the app gives up and sends
the same request again. Did the first one create an order? The app cannot know. With an
`Idempotency-Key` header, it does not need to: the server remembers each key and the order it
created, and a retry with the same key gets the same order back instead of a second one.

### Step 1: the exception for a reused key

Create `order/IdempotencyKeyReusedException.java`:

```java
package com.amigoscode.orderapi.order;

public class IdempotencyKeyReusedException extends RuntimeException {

    public IdempotencyKeyReusedException(String key) {
        super("Idempotency-Key '" + key + "' was already used with a different request body");
    }
}
```

### Step 2: remember each key

In `OrderService.java`, below `private final Clock clock;`, add the store of keys:

```java
    private final Clock clock;

    /**
     * Idempotency key (scoped to the customer) to the request that first used it and the order it
     * created. In production this lives in Redis or a DB table with a TTL (24h is common).
     */
    private final ConcurrentMap<String, IdempotencyRecord> idempotencyKeys = new ConcurrentHashMap<>();

    private record IdempotencyRecord(CreateOrderRequest request, UUID orderId) {
    }
```

Then replace the Story 4 stub at the bottom with:

```java
    /**
     * Places an order at most once per key. {@code computeIfAbsent} runs the creation atomically
     * for a given key, so two simultaneous requests with the same key create exactly one order;
     * the loser waits and then sees the winner's record.
     */
    public Placement place(CreateOrderRequest request, String idempotencyKey) {
        String scopedKey = request.customerId() + ":" + idempotencyKey;
        UUID[] created = new UUID[1];
        IdempotencyRecord record = idempotencyKeys.computeIfAbsent(scopedKey, key -> {
            created[0] = place(request).id();
            return new IdempotencyRecord(request, created[0]);
        });
        if (!record.request().equals(request)) {
            throw new IdempotencyKeyReusedException(idempotencyKey);
        }
        boolean replayed = !record.orderId().equals(created[0]);
        return new Placement(get(record.orderId()), replayed);
    }
```

Read it slowly. Each line answers one of the acceptance criteria.

- **The key is scoped to the customer:** `"alice:5f1c2a"` and `"bob:5f1c2a"` are different keys. Keys
  are picked by clients, and two clients can pick the same one.
- **`computeIfAbsent` creates at most one order per key.** If the key is missing, it runs the
  function, stores the result and returns it, as one atomic step. If two threads call it with the
  same key at the same moment, one runs the function and the other **waits**, then gets the
  stored record. No second order.
- **`created[0]`** records whether *this* call ran the function. A lambda cannot assign a local
  variable, so a one-element array is the usual trick. If the stored order id is not the one we
  just created, this call is a replay.
- **Same key, different body:** the stored request is compared with the new one. Records compare
  field by field, including the list of items. A different body throws, and the handler answers
  `422`.
- **Replay returns the order as it is now.** `get(record.orderId())` reads the current order, so a
  replay after a cancel returns the cancelled order. It never creates a new one.
- The function passed to `computeIfAbsent` must be short and must not change the same map. Here
  it calls `place(request)`, which writes to the repository's map, a different one. That is fine.

**Why not `synchronized` on the method?** It would also be correct. But then every order from every
customer waits for one lock. `computeIfAbsent` only makes requests with the **same key** wait for
each other.

### Step 3: the controller

In `OrderController.java`, add the two header names above the `orders` field:

```java
    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final OrderService orders;
```

Then replace the whole `create` method, javadoc included, with:

```java
    /**
     * Stories 1, 4, 5. A replay answers exactly like the original (201 and the same Location) so a
     * retrying client needs no special case; the {@code Idempotent-Replayed} header tells logs and
     * curious clients which one it was.
     */
    @PostMapping
    public ResponseEntity<Order> create(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Size(min = 1, max = 255) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        Placement placement = idempotencyKey == null
                ? new Placement(orders.place(request), false)
                : orders.place(request, idempotencyKey);

        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(placement.order().id())
                .toUri();
        ResponseEntity.BodyBuilder response = ResponseEntity.created(location);
        if (placement.replayed()) {
            response.header(IDEMPOTENT_REPLAYED, "true");
        }
        return response.body(placement.order());
    }
```

- **No key: exactly the Task 1 behaviour.** The key is optional, so old clients keep working.
- **A replay answers `201`, with the same body and `Location`, not `200`.** The client asked "create
  this order" and the answer is "here is your order". A client that sent the request once and a
  client that sent it three times get the same response, so the retry code needs no special case.
  `200` is also a defensible choice; say which one you chose and why.
- The extra `Idempotent-Replayed: true` header is for logs and for anyone who wants to know.
  Clients can ignore it.
- Task 5 adds the rate limit check at the top of this method.

### Step 4: 422 for a reused key

In `ApiExceptionHandler.java`, add the import above `OrderNotFoundException`:

```java
import com.amigoscode.orderapi.order.IdempotencyKeyReusedException;
import com.amigoscode.orderapi.order.OrderNotFoundException;
```

and this handler below `notModifiable`:

```java
    @ExceptionHandler(IdempotencyKeyReusedException.class)
    ProblemDetail idempotencyKeyReused(IdempotencyKeyReusedException e) {
        return problem(HttpStatus.UNPROCESSABLE_CONTENT, "Idempotency-Key reused", e.getMessage());
    }
```

`422 Unprocessable Content`: the request is well formed, but the server will not process it,
because this key already means a different order. `409 Conflict` is the other common choice (the
IETF draft for the `Idempotency-Key` header suggests `422`). Pick one and justify it.

### Step 5: the tests

In `OrderServiceTest`, add these two tests above `anUpdateRacingACancelNeverChangesACancelledOrder`:

```java
    @Test
    void idempotentPlacementReplaysAndRejectsADifferentBody() {
        Placement first = service.place(request("alice", 1), "k1");
        Placement retry = service.place(request("alice", 1), "k1");

        assertThat(first.replayed()).isFalse();
        assertThat(retry.replayed()).isTrue();
        assertThat(retry.order().id()).isEqualTo(first.order().id());
        assertThatThrownBy(() -> service.place(request("alice", 2), "k1"))
                .isInstanceOf(IdempotencyKeyReusedException.class);
        assertThat(service.listForCustomer("alice", 0, 10).totalElements()).isEqualTo(1);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void simultaneousPlacementsWithOneKeyCreateOneOrder() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Placement>> results = new ArrayList<>();
        for (int i = 0; i < 100; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return service.place(request("alice", 1), "same-key");
            }));
        }
        start.countDown();
        List<Placement> placements = new ArrayList<>();
        for (Future<Placement> r : results) placements.add(r.get());
        pool.shutdown();

        assertThat(placements).extracting(p -> p.order().id()).containsOnly(placements.getFirst().order().id());
        assertThat(placements).filteredOn(p -> !p.replayed()).hasSize(1);
        assertThat(service.listForCustomer("alice", 0, 10).totalElements()).isEqualTo(1);
    }
```

The second test is the one the task asks for: 100 placements with one key, on 8 threads, released
together by a `CountDownLatch`. Exactly one is not a replay, all 100 got the same order, and the
customer has 1 order.

Create `IdempotencyApiTest.java` next to `OrderApiTest.java`:

```java
package com.amigoscode.orderapi;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static com.amigoscode.orderapi.OrderJson.newCustomer;
import static com.amigoscode.orderapi.OrderJson.order;
import static com.amigoscode.orderapi.OrderJson.orderWithItems;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Story 4: the app retries POST /orders after a timeout. */
@SpringBootTest(properties = "orders.rate-limit.capacity=10000")
@AutoConfigureMockMvc
class IdempotencyApiTest {

    @Autowired
    MockMvc mvc;

    MockHttpServletResponse send(String key, String body) throws Exception {
        var request = post("/orders")
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (key != null) request.header("Idempotency-Key", key);
        return mvc.perform(request).andReturn().getResponse();
    }

    static String id(MockHttpServletResponse response) throws Exception {
        return JsonPath.read(response.getContentAsString(), "$.id");
    }

    int ordersFor(String customer) throws Exception {
        String json = mvc.perform(get("/orders").param("customerId", customer)).andReturn().getResponse().getContentAsString();
        return JsonPath.<Integer>read(json, "$.totalElements");
    }

    @Test
    void sameKeyAndSameBodyReturnsTheOriginalOrder() throws Exception {
        String customer = newCustomer();
        String key = UUID.randomUUID().toString();

        MockHttpServletResponse first = send(key, order(customer));
        MockHttpServletResponse retry = send(key, order(customer));

        assertThat(first.getStatus()).isEqualTo(201);
        assertThat(retry.getStatus()).isEqualTo(201);
        assertThat(id(retry)).isEqualTo(id(first));
        assertThat(retry.getHeader("Location")).isEqualTo(first.getHeader("Location"));
        assertThat(first.getHeader("Idempotent-Replayed")).isNull();
        assertThat(retry.getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(ordersFor(customer)).isEqualTo(1);
    }

    @Test
    void sameKeyWithADifferentBodyIs422() throws Exception {
        String customer = newCustomer();
        String key = UUID.randomUUID().toString();
        send(key, order(customer));

        MockHttpServletResponse different = send(key, orderWithItems(customer, """
                [ { "name": "Sushi", "quantity": 1, "priceCents": 1800 } ]"""));

        assertThat(different.getStatus()).isEqualTo(422);
        assertThat(different.getContentType()).startsWith(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        assertThat(ordersFor(customer)).isEqualTo(1);
    }

    @Test
    void differentKeysCreateDifferentOrders() throws Exception {
        String customer = newCustomer();
        assertThat(id(send("key-a", order(customer)))).isNotEqualTo(id(send("key-b", order(customer))));
        assertThat(ordersFor(customer)).isEqualTo(2);
    }

    @Test
    void keysAreScopedToTheCustomer() throws Exception {
        String key = UUID.randomUUID().toString();
        MockHttpServletResponse alice = send(key, order(newCustomer()));
        MockHttpServletResponse bob = send(key, order(newCustomer()));
        assertThat(bob.getStatus()).isEqualTo(201);
        assertThat(id(bob)).isNotEqualTo(id(alice));
    }

    @Test
    void withoutAKeyEveryPostCreatesANewOrder() throws Exception {
        String customer = newCustomer();
        assertThat(id(send(null, order(customer)))).isNotEqualTo(id(send(null, order(customer))));
    }

    @Test
    void blankOrOverlongKeyIs400() throws Exception {
        assertThat(send("", order(newCustomer())).getStatus()).isEqualTo(400);
        assertThat(send("k".repeat(256), order(newCustomer())).getStatus()).isEqualTo(400);
    }

    @Test
    void keysOfOneAnd255CharactersAreAccepted() throws Exception {
        assertThat(send("k", order(newCustomer())).getStatus()).isEqualTo(201);
        assertThat(send("k".repeat(255), order(newCustomer())).getStatus()).isEqualTo(201);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void simultaneousRequestsWithTheSameKeyCreateExactlyOneOrder() throws Exception {
        String customer = newCustomer();
        String key = UUID.randomUUID().toString();
        int threads = 16;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<MockHttpServletResponse>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            results.add(pool.submit(() -> {
                start.await();
                return send(key, order(customer));
            }));
        }
        start.countDown();

        List<String> ids = new ArrayList<>();
        for (Future<MockHttpServletResponse> result : results) {
            MockHttpServletResponse response = result.get();
            assertThat(response.getStatus()).isEqualTo(201);
            ids.add(id(response));
        }
        pool.shutdown();

        assertThat(ids).containsOnly(ids.getFirst());
        assertThat(ordersFor(customer)).isEqualTo(1);
    }

    @Test
    void replayAfterCancelReturnsTheSameOrderNotANewOne() throws Exception {
        String customer = newCustomer();
        String key = UUID.randomUUID().toString();
        String id = id(send(key, order(customer)));
        mvc.perform(post("/orders/{id}/cancel", id)).andExpect(status().isOk());

        mvc.perform(post("/orders")
                        .header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(order(customer)))
                .andExpect(status().isCreated())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.id").value(id))
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }
}
```

- `send` returns the raw response so a test can compare two of them: same `id`, same `Location`.
- `ordersFor` counts the customer's orders through the API. "No second order" is checked by
  counting, not by trusting the response.
- `simultaneousRequestsWithTheSameKeyCreateExactlyOneOrder` is the same race over HTTP: 16 threads,
  one key. Every thread gets `201` and the same id.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.991 s -- in com.amigoscode.orderapi.OrderApiTest$Story2ListUpdateCancel
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.075 s -- in com.amigoscode.orderapi.OrderApiTest$Story1CreateAndGet
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.291 s -- in com.amigoscode.orderapi.OrderApiTest$Story3ValidationAndErrors
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.368 s -- in com.amigoscode.orderapi.OrderApiTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.378 s -- in com.amigoscode.orderapi.order.OrderServiceTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.002 s -- in com.amigoscode.orderapi.order.OrderTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.113 s -- in com.amigoscode.orderapi.IdempotencyApiTest
[INFO] Tests run: 50, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

50 tests: 2 more for the service and 9 in `IdempotencyApiTest`.

### Break it on purpose

Replace the `computeIfAbsent` call with the obvious "look, then create":

```java
        IdempotencyRecord record = idempotencyKeys.get(scopedKey);
        if (record == null) {
            created[0] = place(request).id();
            record = new IdempotencyRecord(request, created[0]);
            idempotencyKeys.put(scopedKey, record);
        }
```

Run `./mvnw test`:

```
[ERROR] Tests run: 6, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.314 s <<< FAILURE! -- in com.amigoscode.orderapi.order.OrderServiceTest
[ERROR] com.amigoscode.orderapi.order.OrderServiceTest.simultaneousPlacementsWithOneKeyCreateOneOrder -- Time elapsed: 0.012 s <<< FAILURE!
java.lang.AssertionError:

Expecting ArrayList:
  [8a85a518-4230-4954-b2a9-cc2fcc7eac18,
    69dc7dcf-a574-4e5b-a471-22cf4d863403,
    8a85a518-4230-4954-b2a9-cc2fcc7eac18,
    ...
to contain only:
  [8a85a518-4230-4954-b2a9-cc2fcc7eac18]
but the following element(s) were unexpected:
  [69dc7dcf-a574-4e5b-a471-22cf4d863403,
    69dc7dcf-a574-4e5b-a471-22cf4d863403,
    69dc7dcf-a574-4e5b-a471-22cf4d863403,
    69dc7dcf-a574-4e5b-a471-22cf4d863403,
    69dc7dcf-a574-4e5b-a471-22cf4d863403,
    69dc7dcf-a574-4e5b-a471-22cf4d863403]
...
[ERROR] Tests run: 50, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

Two orders for one key. Two threads both ran `get`, both saw no record, both created an order, and
both `put` their own record; the second `put` replaced the first. 94 callers got one order and 6 got
the other. The customer pays twice, and the restaurant cooks twice.

`IdempotencyApiTest` passed in most of our runs (it caught the race in 1 run out of 5): its 16 HTTP
requests are slower and collide less often. That is why the race is also tested at the service
level, with 100 calls. A race test that passes proves little, so test the race where it is easiest
to hit.

Put `computeIfAbsent` back.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.393 s -- in com.amigoscode.orderapi.Task4IdempotencyCheck
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- An `Idempotency-Key` turns "retry and hope" into "retry safely": same key, same body, same order.
- Scope keys to the customer, compare the body, and answer `422` (or `409`) when the body differs.
- `get` then `put` is a race. `computeIfAbsent` makes "create once per key" atomic, and only
  requests with the same key wait for each other.
- In production the keys live in Redis or a database table with a unique constraint and a TTL (see
  the answers at the end).
- Related concept project: [Idempotency](../concepts/junior-mid/08-idempotency/), the same idea
  with a real database and a payment that must not be charged twice.

---

## Task 5: Rate Limit a Noisy Customer (20 min)

**The idea:** a **token bucket** per customer. Each bucket holds up to `capacity` tokens and starts
full. Every order takes one token. Tokens come back at `refillPerSecond`. An empty bucket means
`429 Too Many Requests`, with a `Retry-After` header saying how many seconds until the next token.

With the settings in `application.yml` (capacity 10, refill 0.5 per second), a customer can place
10 orders in a burst, then one every 2 seconds.

### Step 1: the token bucket

Replace `ratelimit/RateLimiter.java` with:

```java
package com.amigoscode.orderapi.ratelimit;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/**
 * Per-key token bucket: {@code capacity} requests at once, refilled at {@code refillPerSecond}.
 * Refill is computed lazily from the injected clock, so tests move time instead of sleeping.
 * For the full exercise see java/rate-limiter in this repo.
 */
public final class RateLimiter {

    public record Decision(boolean allowed, Duration retryAfter) {

        static Decision allow() {
            return new Decision(true, Duration.ZERO);
        }
    }

    private final int capacity;
    private final double refillPerSecond;
    private final Clock clock;
    private final ConcurrentMap<String, Bucket> buckets = new ConcurrentHashMap<>();

    public RateLimiter(int capacity, double refillPerSecond, Clock clock) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity must be positive");
        if (refillPerSecond <= 0) throw new IllegalArgumentException("refillPerSecond must be positive");
        this.capacity = capacity;
        this.refillPerSecond = refillPerSecond;
        this.clock = Objects.requireNonNull(clock, "clock");
    }

    public Decision tryAcquire(String key) {
        return buckets.computeIfAbsent(key, k -> new Bucket(capacity, clock.instant())).tryTake();
    }

    private final class Bucket {

        private double tokens;
        private Instant lastRefill;

        Bucket(double tokens, Instant now) {
            this.tokens = tokens;
            this.lastRefill = now;
        }

        synchronized Decision tryTake() {
            Instant now = clock.instant();
            if (now.isAfter(lastRefill)) { // a clock going backwards must not mint tokens
                double elapsedSeconds = Duration.between(lastRefill, now).toNanos() / 1e9;
                tokens = Math.min(capacity, tokens + elapsedSeconds * refillPerSecond);
                lastRefill = now;
            }
            if (tokens >= 1) {
                tokens -= 1;
                return Decision.allow();
            }
            long waitNanos = (long) Math.ceil((1 - tokens) / refillPerSecond * 1e9);
            return new Decision(false, Duration.ofNanos(waitNanos));
        }
    }
}
```

- **Lazy refill.** No background thread adds tokens. Each call works out how much time has passed
  since the last refill and adds `elapsed × refillPerSecond`, capped at `capacity`. Time comes from
  the injected `Clock`, so a test can move it.
- **`synchronized tryTake()`** locks one bucket, not the whole limiter. Reading `tokens`, checking it
  and subtracting 1 must happen as one step, or two threads can take the same last token. Customers
  with different buckets never wait for each other.
- **`computeIfAbsent`** creates each customer's bucket exactly once, the same trick as Task 4.
- **A clock going backwards** (the system clock was corrected) must not create tokens. The
  `now.isAfter(lastRefill)` check skips the refill and leaves `lastRefill` where it was.
- **How long to wait:** the bucket needs `1 - tokens` more tokens, at `refillPerSecond` per second.
  `Math.ceil` on the nanoseconds rounds up, so the client is never told to come back too early.

Create `ratelimit/RateLimitExceededException.java`:

```java
package com.amigoscode.orderapi.ratelimit;

import java.time.Duration;

public class RateLimitExceededException extends RuntimeException {

    private final Duration retryAfter;

    public RateLimitExceededException(Duration retryAfter) {
        super("Too many orders; retry in " + retryAfter.toMillis() + " ms");
        this.retryAfter = retryAfter;
    }

    /** Whole seconds for the {@code Retry-After} header, rounded up and never 0. */
    public long retryAfterSeconds() {
        long seconds = retryAfter.toSeconds() + (retryAfter.toNanosPart() > 0 ? 1 : 0);
        return Math.max(1, seconds);
    }
}
```

`Retry-After` takes whole seconds. 500 ms must become `1`, not `0` (which would mean "retry now"),
and 2.001 s must become `3`, not `2`. So: whole seconds, plus one if there is any part of a second
left, and never less than 1.

### Step 2: make it a bean

Replace `OrderApiConfiguration.java` with:

```java
package com.amigoscode.orderapi;

import com.amigoscode.orderapi.ratelimit.RateLimiter;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration
public class OrderApiConfiguration {

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    RateLimiter orderRateLimiter(@Value("${orders.rate-limit.capacity}") int capacity,
                                 @Value("${orders.rate-limit.refill-per-second}") double refillPerSecond,
                                 Clock clock) {
        return new RateLimiter(capacity, refillPerSecond, clock);
    }
}
```

The two numbers come from `application.yml`, so each test class can set its own with
`@SpringBootTest(properties = ...)`. That is why `OrderApiTest` and `IdempotencyApiTest` set the
capacity to 10000: their many `POST`s for one customer must never hit the limit.

### Step 3: the controller

This is the last change to `OrderController.java`. Replace the whole file with:

```java
package com.amigoscode.orderapi.order;

import com.amigoscode.orderapi.ratelimit.RateLimitExceededException;
import com.amigoscode.orderapi.ratelimit.RateLimiter;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.net.URI;
import java.util.UUID;

@RestController
@RequestMapping("/orders")
public class OrderController {

    static final String IDEMPOTENCY_KEY = "Idempotency-Key";
    static final String IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private final OrderService orders;
    private final RateLimiter rateLimiter;

    public OrderController(OrderService orders, RateLimiter rateLimiter) {
        this.orders = orders;
        this.rateLimiter = rateLimiter;
    }

    /**
     * Stories 1, 4, 5. A replay answers exactly like the original (201 and the same Location) so a
     * retrying client needs no special case; the {@code Idempotent-Replayed} header tells logs and
     * curious clients which one it was.
     */
    @PostMapping
    public ResponseEntity<Order> create(
            @RequestHeader(name = IDEMPOTENCY_KEY, required = false) @Size(min = 1, max = 255) String idempotencyKey,
            @Valid @RequestBody CreateOrderRequest request) {
        RateLimiter.Decision decision = rateLimiter.tryAcquire(request.customerId());
        if (!decision.allowed()) {
            throw new RateLimitExceededException(decision.retryAfter());
        }

        Placement placement = idempotencyKey == null
                ? new Placement(orders.place(request), false)
                : orders.place(request, idempotencyKey);

        URI location = ServletUriComponentsBuilder.fromCurrentRequestUri()
                .path("/{id}")
                .buildAndExpand(placement.order().id())
                .toUri();
        ResponseEntity.BodyBuilder response = ResponseEntity.created(location);
        if (placement.replayed()) {
            response.header(IDEMPOTENT_REPLAYED, "true");
        }
        return response.body(placement.order());
    }

    /** Story 1. */
    @GetMapping("/{id}")
    public Order get(@PathVariable UUID id) {
        return orders.get(id);
    }

    /** Story 2. */
    @GetMapping
    public OrderPage list(@RequestParam @NotBlank String customerId,
                          @RequestParam(defaultValue = "0") @Min(0) int page,
                          @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size) {
        return orders.listForCustomer(customerId, page, size);
    }

    /** Story 2. PUT because the body replaces the whole item list. */
    @PutMapping("/{id}")
    public Order updateItems(@PathVariable UUID id, @Valid @RequestBody UpdateOrderItemsRequest request) {
        return orders.updateItems(id, request);
    }

    /**
     * Story 2. Cancel is a state transition, not a deletion: the order stays readable (the customer,
     * support and the restaurant all still need it), so it is a POST to a sub-resource rather than
     * DELETE. Cancelling a cancelled order returns it unchanged, so retries are safe.
     */
    @PostMapping("/{id}/cancel")
    public Order cancel(@PathVariable UUID id) {
        return orders.cancel(id);
    }
}
```

Compared with Task 4: two imports, the `RateLimiter` field and constructor parameter, and the
first four lines of `create`.

- **The limit is checked before anything is created.** A rejected request creates no order and
  does not touch the idempotency keys.
- **Only `POST /orders` is limited.** Reads are cheap, and a customer who is refreshing the order
  page should not be blocked from it.
- **The key is the `customerId` from the body.** Validation runs before the method, so it is never
  blank here. In a real system it comes from the login token (see the questions at the end).
- **An idempotent replay also takes a token.** There is no single right answer to "should it?"; the
  point is to notice the question.

### Step 4: 429 with `Retry-After`

In `ApiExceptionHandler.java`, add the import below `OrderNotModifiableException`:

```java
import com.amigoscode.orderapi.order.OrderNotModifiableException;
import com.amigoscode.orderapi.ratelimit.RateLimitExceededException;
```

and this handler below `idempotencyKeyReused`:

```java
    @ExceptionHandler(RateLimitExceededException.class)
    ResponseEntity<ProblemDetail> rateLimited(RateLimitExceededException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.retryAfterSeconds()))
                .body(problem(HttpStatus.TOO_MANY_REQUESTS, "Too many requests", e.getMessage()));
    }
```

This handler returns a `ResponseEntity` instead of a bare `ProblemDetail`, because it needs to add
a header.

### Step 5: the tests

Create `ratelimit/RateLimiterTest.java` in the test folder. The bucket alone, no Spring:

```java
package com.amigoscode.orderapi.ratelimit;

import com.amigoscode.orderapi.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Story 5, without Spring. The deep version of this exercise is java/rate-limiter. */
class RateLimiterTest {

    final MutableClock clock = new MutableClock(Instant.parse("2026-09-30T12:00:00Z"));

    @Test
    void allowsCapacityThenRejectsWithHowLongToWait() {
        RateLimiter limiter = new RateLimiter(2, 0.5, clock);
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();

        RateLimiter.Decision rejected = limiter.tryAcquire("alice");
        assertThat(rejected.allowed()).isFalse();
        assertThat(rejected.retryAfter()).isEqualTo(Duration.ofSeconds(2));
    }

    @Test
    void refillsOverTimeButNeverBeyondCapacity() {
        RateLimiter limiter = new RateLimiter(2, 1.0, clock);
        limiter.tryAcquire("alice");
        limiter.tryAcquire("alice");

        clock.advance(Duration.ofMillis(500));
        RateLimiter.Decision halfway = limiter.tryAcquire("alice");
        assertThat(halfway.allowed()).isFalse();
        assertThat(halfway.retryAfter()).isEqualTo(Duration.ofMillis(500));

        clock.advance(Duration.ofMillis(500));
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();

        clock.advance(Duration.ofHours(1));
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
    }

    @Test
    void keysAreIndependent() {
        RateLimiter limiter = new RateLimiter(1, 1.0, clock);
        assertThat(limiter.tryAcquire("alice").allowed()).isTrue();
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        assertThat(limiter.tryAcquire("bob").allowed()).isTrue();
    }

    @Test
    void clockGoingBackwardsDoesNotMintTokens() {
        RateLimiter limiter = new RateLimiter(1, 1.0, clock);
        limiter.tryAcquire("alice");
        clock.advance(Duration.ofSeconds(-5));
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
        // Back to where it was: no real time has passed, so there is still nothing to take.
        clock.advance(Duration.ofSeconds(5));
        assertThat(limiter.tryAcquire("alice").allowed()).isFalse();
    }

    @Test
    void rejectsBadConfiguration() {
        assertThatThrownBy(() -> new RateLimiter(0, 1, clock)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(1, 0, clock)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RateLimiter(1, 1, null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void retryAfterHeaderRoundsUpToWholeSeconds() {
        assertThat(new RateLimitExceededException(Duration.ofMillis(1)).retryAfterSeconds()).isEqualTo(1);
        assertThat(new RateLimitExceededException(Duration.ofMillis(2001)).retryAfterSeconds()).isEqualTo(3);
        assertThat(new RateLimitExceededException(Duration.ofSeconds(2)).retryAfterSeconds()).isEqualTo(2);
    }

    @Test
    @Timeout(value = 20, unit = TimeUnit.SECONDS)
    void exactlyCapacityRequestsSucceedUnderContention() throws Exception {
        RateLimiter limiter = new RateLimiter(10_000, 1.0, clock); // the clock is not moving
        int threads = 8;
        int callsPerThread = 5_000;

        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int t = 0; t < threads; t++) {
            results.add(pool.submit(() -> {
                start.await();
                int allowed = 0;
                for (int i = 0; i < callsPerThread; i++) {
                    if (limiter.tryAcquire("alice").allowed()) allowed++;
                }
                return allowed;
            }));
        }
        start.countDown();
        int allowed = 0;
        for (Future<Integer> r : results) allowed += r.get();
        pool.shutdown();

        // 40,000 calls for 10,000 tokens. Without synchronized, two threads can both take the same
        // token (tokens -= 1 is a read and a write), and more than 10,000 get through.
        assertThat(allowed).isEqualTo(10_000);
    }
}
```

- Every test moves the `MutableClock` by hand. Half a second takes no time at all to "wait".
- `clockGoingBackwardsDoesNotMintTokens` moves the clock back 5 seconds and then forward 5 seconds.
  No real time has passed, so there must still be no token. A version that sets `lastRefill` to the
  earlier time would hand out 5 free tokens on the way forward.
- `exactlyCapacityRequestsSucceedUnderContention`: 8 threads, 5,000 calls each, 10,000 tokens, and
  a clock that does not move. Exactly 10,000 calls may succeed. Each thread calls in a tight loop,
  so the threads really do hit the same bucket at the same time.

Create `RateLimitApiTest.java` next to `OrderApiTest.java`:

```java
package com.amigoscode.orderapi;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import java.time.Duration;
import java.time.Instant;

import static com.amigoscode.orderapi.OrderJson.newCustomer;
import static com.amigoscode.orderapi.OrderJson.order;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Story 5: 3 orders at once per customer, then one more every 2 seconds. */
@SpringBootTest(properties = {"orders.rate-limit.capacity=3", "orders.rate-limit.refill-per-second=0.5"})
@AutoConfigureMockMvc
class RateLimitApiTest {

    @TestConfiguration
    static class FrozenTime {
        @Bean
        @Primary
        MutableClock mutableClock() {
            return new MutableClock(Instant.parse("2026-09-30T12:00:00Z"));
        }
    }

    @Autowired
    MockMvc mvc;

    @Autowired
    MutableClock clock;

    String customer;

    @BeforeEach
    void freshCustomer() {
        customer = newCustomer();
    }

    ResultActions placeOrder(String customerId) throws Exception {
        return mvc.perform(post("/orders").contentType(MediaType.APPLICATION_JSON).content(order(customerId)));
    }

    @Test
    void allowsTheBurstThenReturns429WithRetryAfter() throws Exception {
        for (int i = 0; i < 3; i++) placeOrder(customer).andExpect(status().isCreated());

        placeOrder(customer)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "2"))
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(429));
    }

    @Test
    void rejectedRequestsDoNotCreateOrders() throws Exception {
        for (int i = 0; i < 5; i++) placeOrder(customer);
        mvc.perform(get("/orders").param("customerId", customer))
                .andExpect(jsonPath("$.totalElements").value(3));
    }

    @Test
    void allowsAgainAfterRetryAfterHasPassed() throws Exception {
        for (int i = 0; i < 3; i++) placeOrder(customer);
        placeOrder(customer).andExpect(status().isTooManyRequests());

        clock.advance(Duration.ofSeconds(1));
        placeOrder(customer)
                .andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "1"));

        clock.advance(Duration.ofSeconds(1));
        placeOrder(customer).andExpect(status().isCreated());
        placeOrder(customer).andExpect(status().isTooManyRequests());
    }

    @Test
    void oneCustomerCannotStarveAnother() throws Exception {
        for (int i = 0; i < 10; i++) placeOrder(customer);
        placeOrder(newCustomer()).andExpect(status().isCreated());
    }

    @Test
    void readsAreNotRateLimited() throws Exception {
        for (int i = 0; i < 5; i++) placeOrder(customer);
        for (int i = 0; i < 10; i++) {
            mvc.perform(get("/orders").param("customerId", customer)).andExpect(status().isOk());
        }
    }
}
```

- The nested `@TestConfiguration` adds a `MutableClock` bean, and `@Primary` makes Spring inject it
  wherever a `Clock` is needed, instead of the system clock from `OrderApiConfiguration`. The test
  then autowires the same `MutableClock` to move it.
- Capacity 3 and refill 0.5 per second: after 3 orders, the next token is 2 seconds away, so
  `Retry-After` is `2`. One second later it is `1`. One more second and an order goes through.
- `freshCustomer` gives each test its own bucket: the tests share one application and one limiter.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.284 s -- in com.amigoscode.orderapi.OrderApiTest$Story2ListUpdateCancel
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.030 s -- in com.amigoscode.orderapi.OrderApiTest$Story1CreateAndGet
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.096 s -- in com.amigoscode.orderapi.OrderApiTest$Story3ValidationAndErrors
[INFO] Tests run: 0, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.119 s -- in com.amigoscode.orderapi.OrderApiTest
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.093 s -- in com.amigoscode.orderapi.order.OrderServiceTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.003 s -- in com.amigoscode.orderapi.order.OrderTest
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.054 s -- in com.amigoscode.orderapi.IdempotencyApiTest
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.226 s -- in com.amigoscode.orderapi.RateLimitApiTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.022 s -- in com.amigoscode.orderapi.ratelimit.RateLimiterTest
[INFO] Tests run: 62, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

That is the full solution: the same 62 tests as `git checkout solutions/order-api`.

### Break it on purpose

Remove the word `synchronized` from `tryTake()` and run `./mvnw test`:

```
[ERROR] Tests run: 7, Failures: 1, Errors: 0, Skipped: 0, Time elapsed: 0.024 s <<< FAILURE! -- in com.amigoscode.orderapi.ratelimit.RateLimiterTest
[ERROR] com.amigoscode.orderapi.ratelimit.RateLimiterTest.exactlyCapacityRequestsSucceedUnderContention -- Time elapsed: 0.020 s <<< FAILURE!
expected: 10000
 but was: 15663
...
[ERROR] Tests run: 62, Failures: 1, Errors: 0, Skipped: 0
[INFO] BUILD FAILURE
```

5,663 calls got through with no token. `tokens -= 1` is a read, a subtraction and a write. Two
threads read the same value, both see a token, both subtract one from that value, and one
subtraction is lost. In our runs the number let through was anywhere from 10,070 to 18,758, and it
failed every time.

An earlier version of this test submitted 1,000 small tasks to a thread pool instead of looping
inside each thread. It caught the missing `synchronized` in only 1 run out of 3: the threads spent
most of their time getting the next task, not inside `tryTake`. If you want a race test to fail,
make the threads spend their time in the code under test.

Put `synchronized` back.

### Check it

Task 5 has two check classes: the `RateLimiter` on its own, and the limit over HTTP.

```bash
./mvnw test -Dcheck=5
```

```
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.224 s -- in com.amigoscode.orderapi.ratelimit.Task5RateLimiterCheck
[INFO] Tests run: 6, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.102 s -- in com.amigoscode.orderapi.Task5RateLimitApiCheck
[INFO] Tests run: 12, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- A token bucket allows a burst up to `capacity`, then a steady rate. Refill lazily from an
  injected `Clock`.
- `429` with `Retry-After` in whole seconds, rounded up, and a `ProblemDetail` body.
- One lock per bucket: customers never wait for each other.
- Tests move a clock; they never `Thread.sleep`. Fifty sleeping tests would take minutes, and they
  would still be flaky.
- For the full exercise (fractional refill, more edge cases, contention), see
  [`java/rate-limiter`](../rate-limiter/).

---

## The Questions, Answered

The questions at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), with a model answer for
each. Say them out loud until they come without notes.

**How does rate limiting work across many instances?**
The buckets in this exercise live in one JVM's memory. With three instances behind a load balancer,
each instance has its own buckets, and a customer gets three times the limit. Two common fixes. One:
keep the counters in Redis, shared by every instance. A Lua script reads the bucket, refills it and
takes a token in one atomic step; a simpler fixed window is `INCR key` plus `EXPIRE`. Two: limit at
the API gateway (Kong, Envoy, AWS API Gateway, nginx), before the request reaches the service. The
gateway is the usual place for "per customer" or "per IP" limits; the service keeps limits that need
business knowledge.

**Where are idempotency keys stored in production, and for how long? What about a request still in
flight?**
In a shared store, so a retry that lands on another instance still finds the key: Redis, or a
database table with a unique constraint on `(customer_id, idempotency_key)`. In the database you can
insert the key in the same transaction as the order, so either both exist or neither does. Keep keys
for about 24 hours (Stripe removes them after 24 hours): long enough for any client retry, short enough
that the store does not grow for ever. This exercise never removes a key, which is fine for an
interview and a memory leak in production. For a request still in flight, store the key first with
a status `IN_PROGRESS`. A second request with the same key then finds it and answers `409 Conflict`
("still working, retry later"), or waits a little and returns the result. Here `computeIfAbsent`
does the waiting, but only inside one JVM.

**`PUT` vs `PATCH` for changing the items: which did you use and why?**
`PUT`, because the body is the complete new list of items and it replaces the old one. `PUT` is
idempotent: sending the same body twice leaves the same result. `PATCH` means "change only what I
send", for example `{"op": "add", "item": ...}`. It needs a format for describing changes (JSON
Merge Patch or JSON Patch), and it is not idempotent in general ("add one pizza" twice is two
pizzas). For a short list that the app always sends whole, `PUT` is simpler.

**How would you secure this API?**
Authentication: the client sends a JWT from the identity provider in the `Authorization` header, and
Spring Security (as an OAuth2 resource server) checks its signature and expiry. Authorization:
being logged in is not enough. A customer may only read, change and cancel their **own** orders. So
`customerId` must come from the token, never from the query string or the body; otherwise any
customer can list another's orders by changing one parameter. For `GET /orders/{id}`, load the order
and check its owner; answer `404` rather than `403`, so the API does not confirm that the id
exists. Then the usual: HTTPS only, the rate limit from Task 5, and validation from Task 3. See
[Authorisation and JWT](../concepts/junior-mid/14-authorisation-and-jwt/).

**What is CORS, and when would this API need it?**
Browsers block a web page from reading responses from another origin (scheme, host and port)
unless that server allows it. CORS is how the server allows it: the browser sends an `Origin`
header, sometimes first an `OPTIONS` "preflight" request, and the server answers with
`Access-Control-Allow-Origin` and related headers. This API needs it only if a web app served from
another origin (for example `https://app.example.com` calling `https://api.example.com`) calls it
from the browser. The mobile app does not need it: CORS is enforced by browsers only. It is not a
security control for the server: `curl` ignores it. In Spring, configure the allowed origins with
`@CrossOrigin` or a `CorsConfigurationSource`, never `*` together with credentials.

**What would you log and measure?**
Metrics (Micrometer, exported to Prometheus or similar): orders created; responses by endpoint and
status (`4xx` and `5xx` separately); `429`s per customer, to spot abusive clients; idempotent replays
(a sudden rise means clients are timing out); `409`s on update (a UI showing stale orders); and
latency percentiles (p50, p95, p99), not averages. Logs: one line per request with a request id or
trace id, the customer id, the order id and the status. Never log payment data or tokens, and be
careful with personal data. Alert on the `5xx` rate and on p99 latency.

**After an order is placed it must reach payment and the restaurant. How?**
Not with direct HTTP calls inside the request: if payment is down, ordering is down, and if the call
succeeds but the save fails, you charged for an order that does not exist. Instead, publish an event
such as `OrderPlaced`. To publish it **exactly when** the order is saved, use a **transactional
outbox**: write the order and the event to the same database in one transaction, and a separate
process sends rows from the outbox table to Kafka or RabbitMQ. Payment and the restaurant service
react to the event. The flow across services is a **saga**: each step has a compensating action
(payment failed, so cancel the order; the restaurant rejected it, so refund). Consumers must be
idempotent, because messages can arrive twice.

---

## Going Further

- [REST and error handling](../concepts/junior-mid/05-rest-and-error-handling/): status codes and
  `ProblemDetail` in more depth.
- [Thread safety](../concepts/junior-mid/06-thread-safety/): shared state in Spring beans, the bug
  class behind Tasks 2, 4 and 5.
- [Idempotency](../concepts/junior-mid/08-idempotency/): idempotency keys with a real database,
  including the request still in flight.
- [Pagination](../concepts/junior-mid/11-pagination/): offset paging (Task 2) against keyset paging.
- [Money as double](../concepts/junior-mid/13-money-as-double/): why cents in a `long`.
- [Authorisation and JWT](../concepts/junior-mid/14-authorisation-and-jwt/): the "customer only sees
  their own orders" answer, built.
- [`java/rate-limiter`](../rate-limiter/): the token bucket as a full exercise.
