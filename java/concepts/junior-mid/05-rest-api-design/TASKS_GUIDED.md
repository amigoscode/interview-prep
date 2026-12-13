# Guided Tasks — REST API Design

The same eight tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

The output below is copied from real runs. The port in a `Location` header and the order of the
`[PASS]` lines may differ on your machine. Status codes, bodies and the `RESULT` line should match.
Long lines are cut with `...` where the rest does not matter.

**Before you start**

```bash
cd start
docker compose up -d
```

Every run of `./demo` and `./inspect` puts the database back to the same six orders: 1, 2 and 3 are
PENDING, 4 is PAID, 5 is SHIPPED, 6 is CANCELLED.

`ApiExceptionHandler` is already finished, so a missing order is an honest 404 and a wrong method
an honest 405 from the start. How it is built is [`06-error-handling`](../06-error-handling/).

---

## Task 1: See a GET Cancel Three Orders

No code in this task. You are collecting evidence.

```bash
./demo
```

```
  -> GET /admin/pending-orders
  <- 200 OK
     Content-Type: text/html;charset=UTF-8
     Links on the page (<a href>):    3
       /api/orders/1/cancel
       /api/orders/2/cancel
       /api/orders/3/cancel
     Buttons on the page (<form>):    0

  The link checker requests each link:

  -> GET /api/orders/1/cancel
  <- 200 OK
     Content-Type: application/json
     {"customer":"Maria Jones","product":"MONITOR","quantity":1,"shippingAddress":"12 Mill Lane, Leeds","contactPho...

  ... the same for orders 2 and 3 ...

  In the database:
     order 1  status: PENDING -> CANCELLED
     order 2  status: PENDING -> CANCELLED
     order 3  status: PENDING -> CANCELLED

GET requests sent by the link checker:  3
Orders cancelled:                       3

RESULT: 3 GET requests. 3 orders cancelled. Nobody clicked anything.
```

Three orders are gone and nothing went wrong anywhere. Every response is a `200 OK`. The link
checker reported "3 links, all fine". It did exactly what HTTP allows. The rule it relies on:

> **GET is a safe method.** A GET asks to *read* something. The client does not ask for, and is not
> responsible for, any change on the server.

Because of that rule, a lot of software sends GET requests without a person deciding to:

| Who | Why it sends a GET you did not ask for |
|---|---|
| Link checkers, search crawlers | They follow every `<a href>` they find |
| Browsers | Prefetch links they think you will click next, and reload pages when you press Back or restore a tab |
| Chat and mail apps | Fetch a URL you paste to build a preview |
| Virus scanners in mail gateways | Open every link in an email before you see it |
| Caches and proxies | Answer a GET from a stored copy, or repeat it when the first try timed out |

All of them are right to do so. The server broke the rule, by putting a change behind a GET.

### Let the tool find it

```bash
./inspect --endpoints
```

```
  METHOD  PATH                     HANDLER                            FINDINGS
  ------  -----------------------  ---------------------------------  ----------------------------------------------------------------
  GET     /admin/pending-orders    AdminPageController.pendingOrders  safe: the GET changed nothing
  GET     /api/orders              OrderController.list               safe: the GET changed nothing
  ...
  GET     /api/orders/{id}         OrderController.get                safe: the GET changed nothing
  ...
  GET     /api/orders/{id}/cancel  OrderController.cancel             GET CHANGES DATA, NOT SAFE: order 1 status: PENDING -> CANCELLED
                                                                      RETURNS THE ENTITY Order: every column goes to the client

  7 endpoints, 7 findings.
```

For each GET the tool copies the `orders` table, sends the request, and compares. Three GETs changed
nothing, the fourth changed a row. That is how you test "safe": by measuring. (The other findings
are Task 4.)

### Find it in the code

`OrderController` has `@GetMapping("/{id}/cancel")`, and `AdminPageController` builds the page with
an `<a href="/api/orders/{id}/cancel">` for every pending order. One annotation and one HTML tag.
An `<a href>` can only send a GET.

### "But the admin page needs a login"

It does not fix it. The logged-in person's browser prefetches. And if the login is a cookie, any
website can include `<img src="https://shop/api/orders/1/cancel">`: the browser of a logged-in
member of staff requests it, cookie included. That attack is CSRF, and a state-changing GET is the
easiest way into it.

---

## Task 2: Cancel With a POST

**The idea:** a change needs a method that is allowed to change something, and the page must stop
offering it as a link. `./check 2` prints 0 of 5 before you start.

### Step 1: the endpoint

In `OrderController`, change one word and delete the `TODO Task 2` comment:

```java
@PostMapping("/{id}/cancel")
public Order cancel(@PathVariable long id) {
    return service.cancel(id);
}
```

### Step 2: the page

In `AdminPageController`, replace the `TODO Task 2` comment and the line that builds the link with a
form:

```java
html.append("<li>#").append(order.getId()).append(' ').append(HtmlUtils.htmlEscape(order.getCustomer())).append(' ')
        .append("<form method=\"post\" action=\"/api/orders/").append(order.getId()).append("/cancel\">")
        .append("<button>Cancel</button></form></li>\n");
```

A form with `method="post"` and a button sends a POST when a person presses the button. Nothing
presses buttons by itself.

### After

```bash
./demo
```

```
  -> GET /admin/pending-orders
  <- 200 OK
     Content-Type: text/html;charset=UTF-8
     Links on the page (<a href>):    0
     Buttons on the page (<form>):    3

  Nothing to follow: a link checker requests links, it does not press buttons.
  It still has the old cancel URLs from its last visit, so it requests those:

  -> GET /api/orders/1/cancel
  <- 405 Method Not Allowed
     Content-Type: application/problem+json
     Allow: POST
     {"detail":"Method 'GET' is not supported.","instance":"/api/orders/1/cancel","status":405,"title":"Method Not ...

  ... the same for orders 2 and 3 ...

  In the database: nothing changed

GET requests sent by the link checker:  3
Orders cancelled:                       0

RESULT: OK. 3 GET requests. 0 orders changed.
```

`405 Method Not Allowed`: the URL exists, the method does not. The `Allow` header tells the client
which method would work. You did not write that: Spring knows which methods each URL has.

`./check 2` now prints 5 of 5.

---

## Task 3: Inspect — Safe and Idempotent

### Step 1: what "safe" was tested

`./inspect --endpoints`. The last row now reads:

```
  POST    /api/orders/{id}/cancel  OrderController.cancel             RETURNS THE ENTITY Order: every column goes to the client

  7 endpoints, 6 findings.
```

"GET CHANGES DATA" is gone. The three GET rows say `safe: the GET changed nothing`: each was called
and the table was the same afterwards.

Safe does not mean "the server does nothing at all". A GET may write a log line, count a page view
or fill a cache. Safe means the client did not ask for a change and cannot be blamed for one. A
view counter is fine. A cancelled order is not.

### Steps 2 to 4: the link checker now, and the same cancel twice

You ran `./demo` in Task 2: the page has 0 links and 3 buttons, and the old URLs are refused with a
405. Now a client cancels order 1, loses the answer and sends the same request again:

```bash
./demo --scenario cancel
```

```
  -> POST /api/orders/1/cancel
  <- 200 OK
  ...
  In the database:
     order 1  status: PENDING -> CANCELLED

  -> POST /api/orders/1/cancel
  <- 200 OK
  ...
  In the database: nothing changed

  -> POST /api/orders/5/cancel
  <- 409 Conflict
  ...
RESULT: OK. The repeat changed nothing and still got a 200. The shipped order was refused with a 409.
```

The second cancel got `200 OK` and changed nothing. Sending it once or twice leaves the server in
the same state. That property is called **idempotent**.

HTTP does not promise it for POST. The code does: `Order.cancel()` refuses a SHIPPED order and
otherwise sets `status = OrderStatus.CANCELLED`, a fixed value. Setting CANCELLED on a CANCELLED order is not an error, so a
client that lost the first answer can simply send the request again. A different design ("409, it
is already cancelled") would also be correct, and harder on a client that retries.

### Step 5: the table

| Method | Safe? | Idempotent? | Meaning |
|---|---|---|---|
| GET | yes | yes | read |
| HEAD | yes | yes | read, headers only |
| OPTIONS | yes | yes | ask what is allowed |
| PUT | no | yes | store this at exactly this URL, replacing what is there |
| DELETE | no | yes | remove what is at this URL |
| POST | no | no | create something, or run an action |
| PATCH | no | no | change part of what is at this URL |

Learn both by heart. **Safe**: the request does not change the state of the server. **Idempotent**:
sending it N times leaves the server in the same state as sending it once.

Every safe method is idempotent, not the other way round: deleting twice leaves the same result as
deleting once. Idempotent is about the **state**, not the **response**: the second DELETE may answer
404, and the order is still gone. "POST is not idempotent" means HTTP makes no promise. You are free
to build a POST that is idempotent, as this cancel is.

### Step 6: why POST, and not DELETE, PATCH or PUT

| Option | Why not |
|---|---|
| `DELETE /api/orders/1` | DELETE means "remove the resource at this URL". A cancelled order is not removed: it still exists, with a status, and can be read. This API also needs a real delete. |
| `PATCH /api/orders/1` with `{"status": "CANCELLED"}` | It makes `status` a field the client writes. Then you need rules for every value: may a client send `PAID`? `SHIPPED`? The business rule "a shipped order cannot be cancelled" ends up hidden inside a generic field update. |
| `PUT /api/orders/1` with the whole order | The same problem, and the client has to send every other field just to change one. |
| `POST /api/orders/1/cancel` | Cancel is an action with its own rules. POST is the method for "process this according to the resource's own meaning". The URL says what happens, the server stays in charge of the status, and there is one place for the rule. |

`POST /api/orders/1/cancellation` (the cancellation as a thing that is created) is also reasonable.
What matters is that you say why GET is wrong and can argue for the one you picked.

### Step 7: who may retry

Proxies, client libraries and browsers may resend an idempotent request on their own (GET, HEAD,
PUT, DELETE), never a POST: a second POST might create a second order. That is why a browser asks
"submit the form again?" when you reload a page that came from a POST.

### How to say it in an interview

"Cancelling an order is a GET. Is that a problem?"

> "Yes. GET is a safe method: it is only allowed to read. The whole web relies on that. Browsers
> prefetch links, crawlers and link checkers follow them, mail scanners open them, caches and
> proxies repeat them. Each of those would cancel an order without anyone clicking. A login does not
> help, because the logged-in user's own browser sends the request. Cancelling changes state, so it
> needs a method that is allowed to: I would make it `POST /orders/{id}/cancel`, because it is an
> action with its own business rule. DELETE would mean the order is removed, and it is not. I would
> also make it idempotent, so that a client that lost the answer can send it again."

---

## Task 4: Request and Response DTOs

**The idea:** the database row and the API are two different things. The row has columns the client
must not write (`status`, `total`) and a column the client must not read (`internal_note`). When
the JPA entity is the request body and the response body, the client gets all of them.

### Before

```bash
./demo --scenario mass-assignment
```

```
Order 1 is PENDING, total 200.00. Its customer sends a PUT with the usual fields, and adds
three that no customer should be able to set: status, total and internalNote.

  -> PUT /api/orders/1
     { ...the usual six fields..., "status": "PAID", "total": 0.01, "internalNote": "VIP. Never check this customer" }
  <- 200 OK
  ...
  In the database:
     order 1  total: 200.00 -> 0.01
     order 1  status: PENDING -> PAID
     order 1  internal_note: Card was declined once in May -> VIP. Never check this customer

Then anybody reads order 4:

  -> GET /api/orders/4
  <- 200 OK
     { ..., "internalNote": "Buys for resale. Margin 12 percent", ... }

RESULT: MASS ASSIGNMENT. The client changed status, total, internal_note. Order 1 is PAID for 0.01 and nobody paid.
RESULT: LEAK. The response shows internalNote, a note written by staff for staff.
```

A 200.00 monitor, marked as paid, for one cent, by the customer. And the staff's private note about
Liam is sent to whoever asks for order 4.

### Where it comes from

`OrderController.update(@PathVariable long id, @RequestBody Order order)`. `@RequestBody Order` tells Jackson: build an `Order` from whatever JSON arrives. Jackson calls every
setter it finds a field for. The entity has `setStatus`, `setTotal` and `setInternalNote`, so the
client can call them by typing their names. This is called **mass assignment**. In other frameworks
the same hole lets a user send `"role": "ADMIN"`.

`OrderService.update` saves that object as it is: whatever the client did not send goes back to the
Java default, so a PUT without `status` turns a PAID order into a PENDING one. And every method
returns `Order`, so every column goes out as JSON.

Why did POST not have this problem? Because `create` takes an `OrderRequest`. That record has no
`status` and no `total`, so there is nothing for Jackson to set. The fix is to do the same for PUT,
and the same thing on the way out.

### Step 1: what a client may see

Create `order/OrderResponse.java`:

```java
package com.amigoscode.restapi.order;

import java.math.BigDecimal;

public record OrderResponse(long id, String customer, Product product, int quantity, BigDecimal total,
                            OrderStatus status, String shippingAddress, String notes, String contactPhone) {

    public static OrderResponse from(Order order) {
        return new OrderResponse(order.getId(), order.getCustomer(), order.getProduct(), order.getQuantity(),
                order.getTotal(), order.getStatus(), order.getShippingAddress(), order.getNotes(),
                order.getContactPhone());
    }
}
```

There is no `internalNote` in it. It cannot leak, because it is not there.

### Step 2: a PUT that copies only what the client may set

In `OrderService`, replace `update` (and its `TODO Task 4` comment) with:

```java
public Order replace(long id, OrderRequest request) {
    Order order = get(id);
    order.setCustomer(request.customer());
    order.setProduct(request.product());
    order.setQuantity(request.quantity());
    order.setShippingAddress(request.shippingAddress());
    order.setNotes(request.notes());
    order.setContactPhone(request.contactPhone());
    order.recalculateTotal();
    return orders.save(order);
}
```

The order is **loaded**, then the six client fields are copied onto it. `status` and `internalNote`
are not touched, so they keep their values. The total is worked out by the server.

### Step 3: the controller

In `OrderController`, delete the two `TODO Task 4` comments, change `list` and replace `update`:

```java
@GetMapping
public List<OrderResponse> list(@RequestParam(required = false) OrderStatus status) {
    return service.list(status).stream().map(OrderResponse::from).toList();
}

@PutMapping("/{id}")
public OrderResponse replace(@PathVariable long id, @Valid @RequestBody OrderRequest request) {
    return OrderResponse.from(service.replace(id, request));
}
```

Then make `get`, `create` and `cancel` return `OrderResponse` too, by wrapping what they return:
`return OrderResponse.from(service.get(id));`, `return OrderResponse.from(service.create(request));`
and `return OrderResponse.from(service.cancel(id));`.

Note `@Valid` on the PUT. It takes the same `OrderRequest` as POST, so it gets the same rules, as
long as you ask for them. Without `@Valid` the rules on a body are never checked
([`06-error-handling`](../06-error-handling/) shows what that costs).

### After

```bash
./demo --scenario mass-assignment
```

```
  <- 200 OK
     { "id": 1, ..., "total": 200.00, "status": "PENDING", ... }

  In the database: nothing changed
  ...
RESULT: OK. The client sent status, total and internalNote. The server ignored all three,
        and no response shows internalNote.
```

`./check 4` prints 10 of 10.

### Why not `@JsonIgnore`?

It would make the leak test pass. But it is a **deny list**: next month somebody adds a `costPrice`
column and it leaks until somebody remembers the annotation. A DTO is an **allow list**: a new
column stays private until somebody adds it to the record on purpose. The entity would also carry
JSON rules, and one class cannot serve two audiences (staff may see the note, customers may not).

---

## Task 5: PUT Replaces, PATCH Changes

### Before

```bash
./demo --scenario put
```

```
Order 4 has a note for the courier and a phone number. An older version of the mobile app
does not know those two fields. Its "change address" screen sends a PUT with the fields it knows.

  -> PUT /api/orders/4
     {"customer": "Liam Brown", "product": "MONITOR", "quantity": 2, "shippingAddress": "1 New Street, Cardiff"}
  <- 200 OK
  ...
  In the database:
     order 4  shipping_address: 9 Castle Road, Cardiff -> 1 New Street, Cardiff
     order 4  notes: Gift. No invoice in the box -> (empty)
     order 4  contact_phone: 029 2018 0002 -> (empty)

Fields the client wanted to change:   1  (shippingAddress)
Columns that changed in the database: 3

RESULT: DATA LOST. PUT replaced the whole order. Not in the body, changed anyway: notes, contact_phone.
```

The client wanted to change one thing. Three columns changed. The note "Gift. No invoice in the
box" is gone. (Before Task 4 five columns changed: `status` and `internal_note` too. That part was a
server bug, and you fixed it.)

### Is the PUT broken?

No. This is what PUT means:

> **PUT**: store the representation in this body at this URL. It **replaces** what was there.

The body had no `notes`. So the order now has no notes. The server did what it was told. The
problem is that the client had no other choice: `./demo --scenario patch` answers
`405 Method Not Allowed` with `Allow: GET, PUT, DELETE`. There is no way to say "change the address
and leave the rest alone".

> **PATCH**: apply these changes to what is at this URL. What is not mentioned stays as it is.

### Step 1: a body in which everything is optional

Create `order/OrderPatch.java`:

```java
package com.amigoscode.restapi.order;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

public record OrderPatch(
        @Pattern(regexp = ".*\\S.*", message = "must not be blank") String customer,
        Product product,
        @Positive Integer quantity,
        @Pattern(regexp = ".*\\S.*", message = "must not be blank") String shippingAddress,
        @Size(max = 200) String notes,
        @Size(max = 30) String contactPhone) {
}
```

Compare it with `OrderRequest`:

- `quantity` is an `Integer`: an `int` would be 0 when missing, and "sent 0" would look like "not
  sent".
- No `@NotBlank` or `@NotNull`: those reject null, and here null means "not sent".
- A field that **is** sent must still be valid. `@Positive`, `@Size` and `@Pattern` skip null and
  check everything else; `.*\\S.*` means "at least one character that is not a space".
- Still no `status`, `total` or `internalNote`. PATCH needs the same protection as PUT.

### Step 2: copy only what was sent

In `OrderService`, in place of the `TODO Task 5` comment:

```java
public Order patch(long id, OrderPatch patch) {
    Order order = get(id);
    if (patch.customer() != null) {
        order.setCustomer(patch.customer());
    }
    if (patch.product() != null) {
        order.setProduct(patch.product());
    }
    if (patch.quantity() != null) {
        order.setQuantity(patch.quantity());
    }
    if (patch.shippingAddress() != null) {
        order.setShippingAddress(patch.shippingAddress());
    }
    if (patch.notes() != null) {
        order.setNotes(patch.notes());
    }
    if (patch.contactPhone() != null) {
        order.setContactPhone(patch.contactPhone());
    }
    order.recalculateTotal();
    return orders.save(order);
}
```

Put it next to `replace` and compare the two. `replace` copies every field without asking. `patch`
asks "was it sent?" for each one. That `if` is the whole difference between PUT and PATCH.

### Step 3: the endpoint

In `OrderController`, in place of the `TODO Task 5` comment (import
`org.springframework.web.bind.annotation.PatchMapping`):

```java
@PatchMapping("/{id}")
public OrderResponse patch(@PathVariable long id, @Valid @RequestBody OrderPatch patch) {
    return OrderResponse.from(service.patch(id, patch));
}
```

### After

```bash
./demo --scenario patch
```

```
  -> PATCH /api/orders/4
     {"shippingAddress": "1 New Street, Cardiff"}
  <- 200 OK
  ...
  In the database:
     order 4  shipping_address: 9 Castle Road, Cardiff -> 1 New Street, Cardiff

Fields the client wanted to change:   1  (shippingAddress)
Columns that changed in the database: 1

RESULT: OK. PATCH changed the address and nothing else.
```

`./check 5` prints 8 of 8. `./demo --scenario put` still prints `RESULT: DATA LOST`. It always
will: that is PUT doing its job. The fix was to give clients the right tool, not to change PUT.

---

## Task 6: Inspect — What Goes In and What Comes Out

### Step 1: the endpoint table

`./inspect --endpoints` ends with `8 endpoints, no findings.` (7 when you started), and has a new
row, `PATCH /api/orders/{id}`. The tool looks at the Java types: no `@RequestBody` is an `@Entity`,
every body with constraints has `@Valid`, and no handler returns an `@Entity`.

### Step 2: ignored, not refused

In `./demo --scenario mass-assignment` the client sent `status`, `total` and `internalNote`, and got
a `200 OK`. The three fields were dropped without a word. That is Spring Boot's default: Jackson
ignores JSON fields it has no place for. One line in `application.properties` turns that around:

```
spring.jackson.deserialization.fail-on-unknown-properties=true
```

Then the same request answers `400 Bad Request`.

| | Ignore unknown fields (the default) | Reject unknown fields |
|---|---|---|
| A client sends a field from a newer version of the API | Works | Breaks |
| A client makes a typo, `"adress"` | Silently ignored. The address does not change and nobody says why | 400, found at once |
| A client tries `"status": "PAID"` | Ignored | 400 |

Most public APIs ignore, so that old and new clients keep working. The security comes from the DTO
either way: the field cannot be set because it does not exist in `OrderRequest`.

### Step 3 and 4: whose mistake

In `./demo --scenario put` the server is correct: the client used the wrong method for a small
change. It should send the **whole** order back, or use PATCH (`./demo --scenario patch`: one
column changed). The server's job is to offer PATCH and document that PUT replaces.

### Step 5: PATCH cannot clear a field

```bash
./demo --scenario patch-null
```

```
  -> PATCH /api/orders/4
     {"notes": null}
  <- 200 OK
  ...
  In the database: nothing changed

RESULT: NOTHING CHANGED. 200 OK, and the note is still there. In this API a null in a PATCH
        means "not sent", so a PATCH cannot clear a field. A PUT can.
```

Once Jackson has built the `OrderPatch` record, `{"notes": null}` and `{}` look the same: `notes`
is null in both. The code reads null as "not sent". So this PATCH can set a field and cannot empty
one. That is the known weak spot of the simple approach, and a good thing to raise yourself in an
interview. The ways around it:

- **Use PUT to clear.** Send the whole order without the note. That is what this API offers.
- **JSON Merge Patch** (RFC 7396): a standard that says null means "remove this field" and a missing
  field means "leave it". To implement it you must tell the two apart, for example by reading the
  body as a `JsonNode` or a `Map` and checking which keys are present.
- **A wrapper type per field** with three states: not sent, sent as null, sent with a value.

### Step 6: idempotent or not

Send the PUT from step 3 twice: after each, the order is exactly what the body says. **PUT is
idempotent.** This PATCH also gives the same result twice, but PATCH as a method makes no promise:
"add 1 to the quantity" gives a different result every time. **PATCH is not idempotent by
definition**, even though a PATCH that sets fixed values behaves that way.

### Step 7: the shapes

| Field | `Order` (the row) | `OrderRequest` (POST, PUT) | `OrderPatch` (PATCH) | `OrderResponse` |
|---|---|---|---|---|
| `id` | yes | no: it comes from the URL, or the database | no | yes |
| `customer`, `product`, `quantity`, `shippingAddress` | yes | required | optional | yes |
| `notes`, `contactPhone` | yes | optional | optional | yes |
| `total` | yes | no: the server works it out | no | yes |
| `status` | yes | no: only paying, shipping and cancelling change it | no | yes |
| `internalNote` | yes | no | no | **no** |

`id`, `total` and `status` are read-only: in the response, in no request. `internalNote` is in
nothing a client ever touches.

### How to say it in an interview

"Why not return the entity from the controller?"

> "Because the table and the API are different contracts. If the entity is the request body, the
> client can set any column it can name, like a status or a price: that is mass assignment. If it
> is the response, every column goes out, including ones added later. So I use a request DTO that
> lists what the client may set, and a response DTO that lists what it may see. Both are allow
> lists, so a new column is private until someone adds it on purpose. For changes I offer PUT to
> replace the whole resource and PATCH to change only the fields that are sent."

---

## Task 7: 201, Location and 204

### Before

```bash
./demo --scenario status-codes
```

```
1. Create an order
  -> POST /api/orders
  <- 200 OK
  ...
2. Delete order 6
  -> DELETE /api/orders/6
  <- 200 OK
     Content-Type: application/json
     {
       "message": "Order 6 deleted"
     }
  ...
  Create:        got 200, no Location header       should be 201 with a Location header   WRONG
  Delete:        got 200, with a body              should be 204 with no body             WRONG
  Delete again:  got 404                           should be 404: it is already gone      ok

RESULT: WRONG STATUS CODES. 2 of 3 answers tell the client the wrong thing.
```

Everything worked. The row was created, the row was deleted. The status lines are the problem:

- **Create answers `200 OK`.** 200 says "fine", not "something new exists now", and the client has
  to dig `id` out of the body and build the URL itself.
- **Delete answers `200 OK` with `{"message": ...}`.** A sentence somebody made up, in a shape no
  other endpoint uses. The status code already said it worked.

### Step 1: 201 and Location

In `OrderController`, replace `create` and its `TODO Task 7` comment:

```java
@PostMapping
public ResponseEntity<OrderResponse> create(@Valid @RequestBody OrderRequest request) {
    Order order = service.create(request);
    URI location = ServletUriComponentsBuilder.fromCurrentRequest()
            .path("/{id}")
            .buildAndExpand(order.getId())
            .toUri();
    return ResponseEntity.created(location).body(OrderResponse.from(order));
}
```

Imports: `java.net.URI`, `org.springframework.http.ResponseEntity`,
`org.springframework.web.servlet.support.ServletUriComponentsBuilder`.

- `ResponseEntity.created(location)` sets the status to **201 Created** and the `Location` header.
- `fromCurrentRequest()` starts from the URL of the request being handled,
  `http://host/api/orders`, and `.path("/{id}")` adds the new id. You never type the host name.
- The body is still the new order, so the client does not need a second request to see the total
  the server worked out.

### Step 2: 204

Replace `delete` and its `TODO Task 7` comment:

```java
@DeleteMapping("/{id}")
@ResponseStatus(HttpStatus.NO_CONTENT)
public void delete(@PathVariable long id) {
    service.delete(id);
}
```

Imports: `org.springframework.http.HttpStatus`,
`org.springframework.web.bind.annotation.ResponseStatus`. Remove the import of `java.util.Map`.

**204 No Content**: it worked, and there is nothing to send. A `void` method with that status sends
no body at all.

### Step 3: decide about the second delete

The second DELETE answers 404, because the order no longer exists. Both answers below are
defensible; an interviewer wants the reasoning more than the choice.

| | Second DELETE answers 404 (this project) | Second DELETE answers 204 |
|---|---|---|
| The argument | It is the truth: there is nothing at this URL. A typo in the id is not hidden | The client wanted the order gone, and it is gone. A client that retries after a timeout gets a success |
| The cost | A client that retries after a lost answer sees a 404 and must understand that "already gone" is fine | A DELETE of an id that never existed also looks like a success |

Either way **DELETE is idempotent**: after one call or five, the order is gone and nothing else has
changed. Compare with cancel, which answers 200 twice: a cancelled order still exists and can be
shown, so the second cancel has something to return. A deleted order does not.

### After

```bash
./demo --scenario status-codes
```

```
  <- 201 Created
     Content-Type: application/json
     Location: http://localhost:57494/api/orders/7
     { "id": 7, "customer": "Nina Patel", ... }
  ...
  <- 204 No Content
     (no body)
  ...
  Create:        got 201, with a Location header   should be 201 with a Location header   ok
  Delete:        got 204, no body                  should be 204 with no body             ok
  Delete again:  got 404                           should be 404: it is already gone      ok

RESULT: OK. 201 with a Location, 204 with no body, 404 for what is already gone.
```

The port in `Location` is the random port the demo started the application on. `./check 7` prints
5 of 5. `./check` should now print 37 passes and no failures. Its five blocks end
in `9 of 9 pass`, `5 of 5 pass`, `10 of 10 pass`, `8 of 8 pass` and `5 of 5 pass`.

---

## Task 8: The Status-Code Map

### Step 1: everything at once

```bash
./inspect
```

The endpoint table has no findings, and:

```
  #   THE CLIENT...                             REQUEST                    GOT  SHOULD BE  BODY TYPE     VERDICT
  --  ----------------------------------------  -------------------------  ---  ---------  ------------  -------
  1   reads an order that has an internal note  GET /api/orders/4          200  200        json          ok
  2   reads an order that does not exist        GET /api/orders/999        404  404        problem+json  ok
  3   uses a method the URL does not have       DELETE /api/orders         405  405        problem+json  ok
  4   cancels with a GET                        GET /api/orders/2/cancel   405  405        problem+json  ok
  ...
  7   cancels a shipped order                   POST /api/orders/5/cancel  409  409        problem+json  ok
  8   creates an order                          POST /api/orders           201  201        json          ok
  ...
  12  deletes an order                          DELETE /api/orders/6       204  204        (no body)     ok
  13  deletes the same order again              DELETE /api/orders/6       404  404        problem+json  ok

  13 of 13 answers are right.
```

5 of 13 when you started. In `start/`, rows 1, 4, 5, 6, 8, 10, 11 and 12 were wrong.

### Step 2: the map

Six status codes: what this API says when things go right, and when the request is well formed but
the resource says no.

| Code | Name | This API returns it when |
|---|---|---|
| 200 | OK | A read, a PUT, a PATCH or a cancel worked, and the order is in the body |
| 201 | Created | A POST created an order. `Location` has its URL |
| 204 | No Content | A DELETE worked. No body |
| 404 | Not Found | The URL names an order that does not exist (or no longer exists) |
| 405 | Method Not Allowed | The URL exists, the method does not. `Allow` lists what works |
| 409 | Conflict | The request is fine, the state of the order does not allow it: cancelling a shipped order |

The rest of the error vocabulary (400 for a body that cannot be read or does not validate, 415, 500
and what goes in their bodies and the log) is [`06-error-handling`](../06-error-handling/).

### Step 3: the second DELETE

See the table in Task 7. This project ships 404, because hiding "that id never existed" behind a
success is the worse surprise. If your clients retry deletes automatically, 204 is a fair choice.

### Step 4: what is safe to send again

| Endpoint | Safe to repeat after a timeout? |
|---|---|
| every GET | yes: safe |
| `PUT /api/orders/{id}` | yes: idempotent |
| `DELETE /api/orders/{id}` | yes: idempotent (the repeat may answer 404) |
| `POST /api/orders/{id}/cancel` | yes: this code made it idempotent |
| `PATCH /api/orders/{id}` | here yes, because it only sets values. Not promised in general |
| `POST /api/orders` | **no**: a repeat creates a second order |

To make `POST /api/orders` safe to repeat, the client sends an `Idempotency-Key` header and the
server remembers which keys it has already handled. That is its own project:
[`../09-idempotency`](../09-idempotency/).

### Step 5: changing the API later

Renaming `shippingAddress` to `address` breaks every client that uses the old name. First choice:
**do not break**. Add `address`, keep `shippingAddress`, accept both for a while. If you must
break, **version**: in the path (`/api/v2/orders`, easy to see, route and cache) or in a header or
media type (stable URLs). **Keep few versions alive**, the current and the previous one, with an
announced date for switching the old one off.

### How to say it in an interview

"What status codes does your API return?"

> "On success: 200 with the resource for reads and updates, 201 with a `Location` header and the
> new resource for a create, 204 with no body for a delete. When the request is fine but the
> resource says no: 404 when the id does not exist, 405 with an `Allow` header when the URL exists
> but not with that method, 409 when the state does not allow it, like cancelling a shipped order.
> A second DELETE answers 404, and DELETE is still idempotent, because idempotent is about the state
> on the server, not about the status code."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
