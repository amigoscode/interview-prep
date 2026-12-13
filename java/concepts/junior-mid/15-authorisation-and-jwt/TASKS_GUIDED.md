# Guided Tasks — Authorisation and JWT

The same eight tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the output you should see, why it happens, and the change to make.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

All output below was copied from real runs. Tokens, times and port numbers differ on every run. The
statuses, the rows and the `RESULT` lines should match.

**Before you start**

```bash
cd start
docker compose up -d
```

**Two things to know about the tools**

- `./demo` and `./inspect` start the real application on a free port and send it real HTTP requests
  with a real `Authorization: Bearer` header. The good tokens come from `POST /login`. The broken
  ones are made in Java (`demo/Forge.java`) the way an attacker would make them.
- `./demo` puts the six starting invoices back before it runs. `./inspect` changes nothing: run it
  after `./demo` to see what the demo did to the data.

---

## Task 1: See It Break

No code in this task. You are collecting evidence.

### Run it

```bash
./demo
```

```
Invoices 1-3 belong to merchant-a, invoices 4-6 to merchant-b (fresh data on every run).
alice works for merchant-a, bob for merchant-b, admin for the platform and has the ADMIN role.

AUTHENTICATION: who are you?
  who    request                                             status  what came back                        verdict
  -----  --------------------------------------------------  ------  ------------------------------------  -------
  -      GET /invoices  (no token)                           401     nothing                               ok
  alice  POST /login  (wrong password)                       401     no token                              ok
  alice  POST /login                                         200     a token, 251 characters               ok
  bob    POST /login                                         200     a token, 248 characters               ok
  admin  POST /login                                         200     a token, 259 characters               ok
  alice  GET /invoices                                       200     3 invoices of merchant-a              ok
  bob    GET /invoices                                       200     3 invoices of merchant-b              ok

BROKEN TOKENS: alice's claims, but every token here must get a 401
  alice  GET /invoices  (merchant_id edited to merchant-b)   401     nothing                               ok
  alice  GET /invoices  (alg none, no signature)             401     nothing                               ok
  alice  GET /invoices  (signed with another key)            401     nothing                               ok
  alice  GET /invoices  (expired an hour ago)                200     3 invoices of merchant-a              <- LET IN, want 401
  alice  GET /invoices  (no merchant_id claim)               200     no invoices                           <- LET IN, want 401

OBJECT-LEVEL AUTHORISATION: is this invoice yours?
  alice  GET /invoices/1                                     200     invoice 1 of merchant-a               ok
  alice  GET /invoices/4                                     200     invoice 4 of merchant-b               <- LEAK, want 404
  alice  GET /invoices/5                                     200     invoice 5 of merchant-b               <- LEAK, want 404
  alice  GET /invoices/6                                     200     invoice 6 of merchant-b               <- LEAK, want 404
  alice  GET /invoices/999  (does not exist)                 404     nothing                               ok
  alice  PUT /invoices/5  {amountCents: 1}                   200     CHANGED invoice 5 of merchant-b       <- LEAK, want 404
  alice  DELETE /invoices/6                                  204     DELETED invoice 6 of merchant-b       <- LEAK, want 404

TENANT FROM THE REQUEST: who decides which merchant you are?
  alice  GET /invoices?merchantId=merchant-b                 200     2 invoices of merchant-b              <- LEAK, want only merchant-a
  alice  POST /invoices {merchantId:merchant-b,status:PAID}  201     new invoice 7, merchant-b, PAID       <- LEAK, want merchant-a
  alice  POST /invoices  {id: 4}                             201     invoice 4 moved to merchant-a         <- LEAK, want a new invoice

ROLES: may you call this endpoint at all?
  bob    GET /admin/invoices  (bob is a USER)                200     6 invoices of merchant-a, merchant-b  <- LEAK, want 403
  admin  GET /admin/invoices  (admin is an ADMIN)            200     6 invoices of merchant-a, merchant-b  ok

RESULT: DATA LEAK. alice (merchant-a) read 3 invoices of merchant-b: [4, 5, 6].
RESULT: DATA CHANGED. alice (merchant-a) changed 1, deleted 1 and took over 1 of merchant-b's invoices, and created 1 in merchant-b's name.
RESULT: MASS ASSIGNMENT. A new invoice took its status from the request body: PAID.
RESULT: NO ROLE CHECK. bob (USER) read the admin list: 6 invoices of every merchant.
RESULT: BAD TOKENS ACCEPTED. 2 of 5 tokens that must be refused got in: expired an hour ago, no merchant_id claim.
```

(Each section prints its own table header. They are left out here after the first.)

### What just happened

Read the first two sections. **Authentication works.** No token: 401. A wrong password: no token.
A token whose payload alice edited to say `merchant-b`: 401, because the signature no longer
matches. A token with no signature at all, or signed with somebody else's key: 401. Spring Security
checked every token before any controller ran. (Two broken tokens got in anyway. That is Task 6.)

Then read the third section. alice has a perfectly valid token for merchant-a. She changes the
number in the URL and gets merchant-b's invoices 4, 5 and 6. She changes invoice 5 to 0.01, and she
deletes invoice 6. Nobody stopped her, because nobody asked the question.

| | The question | Who answers it here |
|---|---|---|
| **Authentication** | Who are you? | Spring Security, from the token, on every request |
| **Authorisation** | Are you allowed to do *this*, to *this* record? | Nobody |

The token proves that the request comes from alice of merchant-a. It says nothing about invoice 4.
This bug has a name: **IDOR**, Insecure Direct Object Reference. OWASP calls it **Broken Object
Level Authorization** and puts it first in its API Security Top 10.

### See the SQL

`./demo --sql`:

```
           SQL: select ... from invoice i1_0 where i1_0.id=?
  alice  GET /invoices/4                                     200     invoice 4 of merchant-b               <- LEAK, want 404
```

`where id = ?`, and nothing else. The database was asked for invoice 4, so it returned invoice 4.

### Find it in the code

`InvoiceController.get` never even looks at the token, and `InvoiceService.get` loads by id alone:

```java
public InvoiceResponse get(@PathVariable long id) {                                 // InvoiceController
return invoices.findById(id).orElseThrow(() -> new InvoiceNotFoundException(id));   // InvoiceService
```

`update` and `delete` call `get`, so they have the same hole.

### Look at the damage

```bash
./inspect
```

The end of the output lists every invoice that exists and what alice's token gets for each:

```
  id  merchant_id  number  customer           amount  status  updated_by  GET /invoices/{id}
  1   merchant-a   A-1001  Hill Road Florist  120.00  ISSUED  alice       200                 visible
  2   merchant-a   A-1002  Garden Cafe        75.50   PAID    alice       200                 visible
  3   merchant-a   A-1003  Bike Repair Shop   310.00  DRAFT   alice       200                 visible
  4   merchant-a   X-2     Created by alice   5.00    DRAFT   alice       200                 visible
  5   merchant-b   B-2002  Changed by alice   0.01    PAID    alice       200                 visible  <- NOT this token's merchant
  7   merchant-b   X-1     Created by alice   5.00    PAID    alice       200                 visible  <- NOT this token's merchant

  This token can read 6 of the 6 invoices that exist: 4 of merchant-a, 2 of merchant-b.
```

Invoice 6 is gone. Invoice 5 says `updated_by alice` on a merchant-b invoice. Invoice 7 is a
merchant-b invoice that alice created, already `PAID`. And invoice 4, once bob's gym invoice, is now
alice's. The support call from the story, reproduced.

### Check

```bash
./check 1
```

6 of 6 pass: no token, garbage, another key, `alg: none`, an edited payload, a wrong password.
They pass on purpose. They prove the point of this task: every one of them is green, and the API
leaks anyway.

---

## Task 2: Fix the IDOR

**The idea:** the merchant id is in the token, and the signature guarantees nobody changed it. Put
it into every query. Then another merchant's invoice is not "forbidden". It is simply not found.

### Before

`./check 2`: 2 of 6 pass (the two that touch alice's own invoices).

### Step 1: a scoped query

In `InvoiceRepository`:

```java
Optional<Invoice> findByIdAndMerchantId(long id, String merchantId);
```

(Import `java.util.Optional`.) Spring Data reads the name and writes
`where id = ? and merchant_id = ?`.

### Step 2: use it for every single-invoice operation

In `InvoiceService`, replace `get`, `update` and `delete`:

```java
@Transactional(readOnly = true)
public Invoice get(long id, Caller caller) {
    return find(id, caller);
}

public Invoice update(long id, UpdateInvoiceRequest change, Caller caller) {
    Invoice invoice = find(id, caller);
    invoice.change(change.customer(), change.amountCents(), caller.username());
    return invoice;
}

public void delete(long id, Caller caller) {
    invoices.delete(find(id, caller));
}

/** Another merchant's invoice is "not found", exactly like an id that does not exist. */
private Invoice find(long id, Caller caller) {
    return invoices.findByIdAndMerchantId(id, caller.merchantId())
            .orElseThrow(() -> new InvoiceNotFoundException(id));
}
```

### Step 3: pass the caller in

In `InvoiceController`, `get` and `delete` now need the token:

```java
@GetMapping("/{id}")
public InvoiceResponse get(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
    return InvoiceResponse.from(invoices.get(id, Caller.of(jwt)));
}

@DeleteMapping("/{id}")
@ResponseStatus(HttpStatus.NO_CONTENT)
public void delete(@PathVariable long id, @AuthenticationPrincipal Jwt jwt) {
    invoices.delete(id, Caller.of(jwt));
}
```

`@AuthenticationPrincipal Jwt` is the token Spring Security already checked. `Caller.of(jwt)` reads
`sub` and `merchant_id` from it.

### After

`./check 2`: 6 of 6 pass. `./demo`:

```
OBJECT-LEVEL AUTHORISATION: is this invoice yours?
  alice  GET /invoices/1                                     200     invoice 1 of merchant-a               ok
  alice  GET /invoices/4                                     404     nothing                               ok
  alice  GET /invoices/5                                     404     nothing                               ok
  alice  GET /invoices/6                                     404     nothing                               ok
  alice  GET /invoices/999  (does not exist)                 404     nothing                               ok
  alice  PUT /invoices/5  {amountCents: 1}                   404     nothing changed                       ok
  alice  DELETE /invoices/6                                  404     nothing deleted                       ok
```

### Step 4: make the wrong query impossible

The fix works today. Next month somebody adds `GET /invoices/{id}/pdf` and types
`invoices.findById(id)`, because `JpaRepository` offers it. Take it away. Change the repository to
extend `Repository`, which has no methods at all, and declare only what the service needs:

```java
import org.springframework.data.repository.Repository;   // instead of ...jpa.repository.JpaRepository

public interface InvoiceRepository extends Repository<Invoice, Long> {

    // the three query methods stay as they are, then add:
    Invoice save(Invoice invoice);

    void delete(Invoice invoice);
}
```

Spring Data implements `save` and `delete` exactly as before. `findById`, `findAll` and
`deleteById` no longer exist, so the compiler stops the next developer, not a code review. Run
`./check 2` again: still 6 of 6.

> **Why not `findById` and then an `if`?** `if (!invoice.getMerchantId().equals(caller.merchantId()))
> throw ...` works for one endpoint. It has to be repeated in every method, it does not work for
> lists or counts, and the one place it is forgotten is the IDOR. A `WHERE` clause cannot be
> forgotten once the unscoped query is gone.

---

## Task 3: Inspect the Object-Level Fix

### Step 1: the SQL

`./demo --sql`:

```
           SQL: select ... from invoice i1_0 where i1_0.id=? and i1_0.merchant_id=?
  alice  GET /invoices/4                                     404     nothing                               ok
```

`and merchant_id = ?`. Spring Data wrote it from the method name, and the value is alice's
`merchant_id` claim. The database never sends merchant-b's row to the application at all.

### Step 2: 404, not 403

`./demo --bodies`:

```
  alice  GET /invoices/4                                     404     nothing                               ok
         body: {"detail":"Invoice 4 not found","instance":"/invoices/4","status":404,"title":"Invoice not found"}
  alice  GET /invoices/999  (does not exist)                 404     nothing                               ok
         body: {"detail":"Invoice 999 not found","instance":"/invoices/999","status":404,"title":"Invoice not found"}
```

Apart from the number, the same answer. Suppose invoice 4 got a 403 instead:

- alice could try ids 1 to 100,000 and learn which exist: 403 means "real, someone else's", 404
  means "no such invoice". With sequential ids she learns how many invoices the other merchants
  write, and how fast.
- "It exists but you may not see it" is already information. For a tenant's data the right amount
  of information is none.
- It falls out of the design: the scoped query does not find the row, so the code throws the same
  `InvoiceNotFoundException` it always throws. There is no second path to get wrong.

403 is the right answer when the caller is allowed to know the resource exists: bob opens a
document that alice shared with him read-only and tries to edit it. Task 5 has the other 403:
"this endpoint is not for you".

### Step 3: what each token can see

```bash
./inspect --user bob
```

```
  id  merchant_id  number  customer            amount   status  updated_by  GET /invoices/{id}
  1   merchant-a   A-1001  Hill Road Florist   120.00   ISSUED  alice       404
  ...
  4   merchant-a   X-2     Created by alice    5.00     DRAFT   alice       404
  5   merchant-b   B-2002  Book Corner         45.00    PAID    bob         200                 visible
  6   merchant-b   B-2003  Town Dental Clinic  1200.00  ISSUED  bob         200                 visible
  7   merchant-b   X-1     Created by alice    5.00     PAID    alice       200                 visible

  This token can read 3 of the 7 invoices that exist: 3 of merchant-b.
```

bob sees only merchant-b's rows, and alice (try `./inspect`) only merchant-a's. But look at invoice
4: it is merchant-a's now, and bob has lost it. Invoice 7 is in bob's list and alice created it.
Those came through `POST /invoices`, which Task 2 did not touch.

### Step 4: the leak that is left

```
RESULT: DATA LEAK. alice (merchant-a) read 3 invoices of merchant-b: [4, 5, 6].
RESULT: DATA CHANGED. alice (merchant-a) took over 1 of merchant-b's invoices, and created 1 in merchant-b's name.
```

Every `GET /invoices/{id}` row is `ok`, and alice still read three merchant-b invoices. Find the row
in the TENANT section: `GET /invoices?merchantId=merchant-b`. The list endpoint asks the client
which merchant it is. That is Task 4.

### What to take away

- The authorisation is a `WHERE` clause, with the tenant from the token.
- Another tenant's record is a 404, the same as a missing one: nothing to enumerate.
- A repository that cannot express the unscoped query protects the code you have not written yet.

---

## Task 4: Fix the Merchant That Comes From the Request

**The idea:** the token is the only place the server learns who the caller is. Anything in the URL,
the query string or the body was typed by the client, and the client is alice.

### Before

`./check 4`: 1 of 6. Two holes in `InvoiceController`:

```java
public List<InvoiceResponse> list(@RequestParam(required = false) String merchantId, @AuthenticationPrincipal Jwt jwt) {
    String merchant = merchantId != null ? merchantId : Caller.of(jwt).merchantId();
```

```java
public InvoiceResponse create(@RequestBody Invoice invoice, @AuthenticationPrincipal Jwt jwt) {
```

The first trusts a query parameter. The second reads the JSON body straight into the JPA entity, so
every field the client sends lands in the database: `merchantId`, `status`, even `id`. That is
**mass assignment**. Look at what `{"id": 4, ...}` did in Task 1, with `./demo --sql`:

```
           SQL: select ... from invoice i1_0 where i1_0.id=?
           SQL: update invoice set amount_cents=?,customer=?,merchant_id=?,number=?,status=?,updated_by=? where id=?
  alice  POST /invoices  {id: 4}                             201     invoice 4 moved to merchant-a         <- LEAK, want a new invoice
```

A `POST` that was meant to insert ran an `update`. Spring Data's `save` asks "is this entity new?".
With an id already set, the answer is no, so it calls `merge`: Hibernate loads row 4 and overwrites
it with alice's data, including her merchant. One request, and someone else's invoice is hers.

### Step 1: the list asks the token

```java
// InvoiceController
@GetMapping
public List<InvoiceResponse> list(@AuthenticationPrincipal Jwt jwt) {
    return invoices.list(Caller.of(jwt)).stream().map(InvoiceResponse::from).toList();
}

// InvoiceService
@Transactional(readOnly = true)
public List<Invoice> list(Caller caller) {
    return invoices.findByMerchantIdOrderById(caller.merchantId());
}
```

Remove the `RequestParam` import. A client that still sends `?merchantId=merchant-b` gets its own
invoices: Spring ignores query parameters nobody declared. The support team gets their own endpoint
in Task 5, behind a role.

### Step 2: a request type with only what the client may choose

New file `invoice/CreateInvoiceRequest.java`:

```java
package com.amigoscode.authz.invoice;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;

/** POST /invoices: only what the client may choose. No id, no merchantId, no status. */
public record CreateInvoiceRequest(@NotBlank String number, @NotBlank String customer, @Positive long amountCents) {
}
```

In `InvoiceController`:

```java
@PostMapping
@ResponseStatus(HttpStatus.CREATED)
public InvoiceResponse create(@Valid @RequestBody CreateInvoiceRequest request, @AuthenticationPrincipal Jwt jwt) {
    return InvoiceResponse.from(invoices.create(request, Caller.of(jwt)));
}
```

### Step 3: the server sets the rest

In `InvoiceService`, replace `create`:

```java
public Invoice create(CreateInvoiceRequest request, Caller caller) {
    return invoices.save(new Invoice(caller.merchantId(), request.number(), request.customer(),
            request.amountCents(), InvoiceStatus.DRAFT, caller.username()));
}
```

The merchant comes from the token, the status is always `DRAFT`, and the id is `null`, so `save`
inserts.

### Step 4: remove the setters

`Invoice.setMerchantId`, `setStatus` and `setUpdatedBy` are now unused. Delete them. An invoice that
cannot change its merchant cannot be moved to another one by any future code either.

### After

`./check 4`: 6 of 6 pass. The 400 for a missing customer comes from `@Valid`: before, the request
reached the database and the `not null` constraint turned it into a 500.

### Inspect

```bash
./demo --bodies
```

```
  alice  POST /invoices {merchantId:merchant-b,status:PAID}  201     new invoice 7, merchant-a, DRAFT      ok
         body: {"id":7,"merchantId":"merchant-a","number":"X-1","customer":"Created by alice","amountCents":500,"status":"DRAFT","updatedBy":"alice"}
  alice  POST /invoices  {id: 4}                             201     new invoice 8, merchant-a, DRAFT      ok
         body: {"id":8,"merchantId":"merchant-a","number":"X-2","customer":"Created by alice","amountCents":500,"status":"DRAFT","updatedBy":"alice"}
```

`merchantId`, `status` and `id` from the request are gone without an error. `CreateInvoiceRequest`
has no component for them, and Spring Boot configures Jackson not to fail on unknown properties, so
they are dropped. (If you would rather tell the client, set
`spring.jackson.deserialization.fail-on-unknown-properties=true` and those requests become 400s.)

`./demo --sql` for the `{id: 4}` row is now a plain `insert into invoice ...`. The `RESULT` lines
about data are gone. Two are left: the admin endpoint and the tokens.

---

## Task 5: Fix the Admin Endpoint

**The idea:** some endpoints are not about one record but about who you are: only staff may list
every merchant's invoices. That is **function-level** authorisation, and the usual tool is a role.

### Step 1: the annotation

In `AdminController`, put `@PreAuthorize("hasRole('ADMIN')")` on `allInvoices()`, under
`@GetMapping` (import `org.springframework.security.access.prepost.PreAuthorize`). Now run
`./demo` before anything else:

```
ROLES: may you call this endpoint at all?
  bob    GET /admin/invoices  (bob is a USER)                200     8 invoices of merchant-a, merchant-b  <- LEAK, want 403
  admin  GET /admin/invoices  (admin is an ADMIN)            200     8 invoices of merchant-a, merchant-b  ok
```

**Surprise one: nothing changed.** `@PreAuthorize` is only an annotation. Something has to read
it, and that something is method security, which is off until you switch it on. No warning, no
error: the annotation is simply ignored.

### Step 2: switch method security on

Put `@EnableMethodSecurity` on `SecurityConfig`, next to `@Configuration` (import
`org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity`).
`./demo`:

```
  bob    GET /admin/invoices  (bob is a USER)                403     nothing                               ok
  admin  GET /admin/invoices  (admin is an ADMIN)            403     nothing                               <- LOCKED OUT, want 200

RESULT: ADMIN LOCKED OUT. admin has the ADMIN role and got 403 from /admin/invoices.
```

**Surprise two: now the admin is locked out too.** Ask Spring Security what it thinks admin is:

```bash
./inspect --user admin
```

```
  {"iss":"https://login.example.com","sub":"admin","merchant_id":"platform","exp":...,"iat":...,"roles":["USER","ADMIN"]}
  ...
  JwtDecoder:   ACCEPTED. Requests with this token are authenticated.
  Authorities:  [FACTOR_BEARER]   <- what hasRole(...) and hasAuthority(...) look at
```

The token says `"roles": ["USER","ADMIN"]`. Spring Security turned that into no role at all.

- `hasRole('ADMIN')` checks for one exact authority: the string `ROLE_ADMIN`.
- Authorities come from a `JwtAuthenticationConverter`. By default it reads the claim `scope` (or
  `scp`), splits it on spaces and prefixes every value with `SCOPE_`. A token with
  `"scope": "invoices:read invoices:write"` becomes `SCOPE_invoices:read` and
  `SCOPE_invoices:write`. A claim called `roles` is not read at all.
- `FACTOR_BEARER` is new in Spring Security 7. It records *how* the caller authenticated (with a
  bearer token), for rules that require more than one factor. It is not a role.

So the rule was right and the data it looks at was empty. The two classic mistakes here are
`hasRole('ADMIN')` against `SCOPE_` authorities, and a token that already says `ROLE_ADMIN` getting
another prefix: `ROLE_ROLE_ADMIN`.

### Step 3: read the roles claim

In `SecurityConfig`, replace the converter bean:

```java
@Bean
public JwtAuthenticationConverter jwtAuthenticationConverter() {
    JwtGrantedAuthoritiesConverter roles = new JwtGrantedAuthoritiesConverter();
    roles.setAuthoritiesClaimName("roles");   // read "roles", not the default "scope" / "scp"
    roles.setAuthorityPrefix("ROLE_");        // ADMIN -> ROLE_ADMIN, which is what hasRole('ADMIN') checks
    JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
    converter.setJwtGrantedAuthoritiesConverter(roles);
    return converter;
}
```

(Import `org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter`.)
The filter chain already passes this bean to `.jwt(jwt -> jwt.jwtAuthenticationConverter(...))`.

### After

```
  bob    GET /admin/invoices  (bob is a USER)                403     nothing                               ok
  admin  GET /admin/invoices  (admin is an ADMIN)            200     8 invoices of merchant-a, merchant-b  ok
```

`./inspect --user admin` now says
`Authorities:  [ROLE_USER, ROLE_ADMIN, FACTOR_BEARER]` (the order can differ).

`./check 5`: 5 of 5 pass.

### Inspect: the 403 on the wire

`./demo --bodies`:

```
  bob    GET /admin/invoices  (bob is a USER)                403     nothing                               ok
         body: {"detail":"Your token is valid, but it does not allow this request.","instance":"/admin/invoices","status":403,"title":"Not allowed"}
         WWW-Authenticate: Bearer error="insufficient_scope", error_description="The request requires higher privileges than provided by the access token.", error_uri="https://tools.ietf.org/html/rfc6750#section-3.1"
```

A 401 says `error="invalid_token"`, a 403 says `error="insufficient_scope"`: RFC 6750, written by
Spring's `BearerTokenAccessDeniedHandler`. `security/SecurityProblems.java` lets Spring write the
status and the header, and only adds the JSON body.

> **A trap worth knowing.** The 403 from `@PreAuthorize` is an `AccessDeniedException` thrown inside
> the controller call. It has to travel back up to Spring Security's filter to become a 403. Add a
> catch-all `@ExceptionHandler(Exception.class)` to `ApiExceptionHandler` and try it: bob gets
> `500 Internal Server Error` instead. That is why `ApiExceptionHandler` has no catch-all.

**`@PreAuthorize` or the filter chain?** `.requestMatchers("/admin/**").hasRole("ADMIN")` before
`anyRequest()` in `SecurityConfig` passes Task 5 too, without method security (we tried), and
covers a whole URL space. `@PreAuthorize` sits on the method and can look at its arguments. Neither
can answer "is invoice 4 alice's?": that needs the row, which is why Task 2 put it in the query.

### Two ways to test security

Most tests here send **real tokens over real HTTP** (`support/Api.java`, `support/Tokens.java`):
login tokens, expired ones, unsigned ones. That is the only way to test the `JwtDecoder`.
`AdminRoleIT.mockMvcJwtWithOnlyRoleUserIsForbidden` uses spring-security-test's `jwt()` instead:

```java
mvc.perform(get("/admin/invoices").with(jwt()
                .jwt(token -> token.subject("bob").claim("merchant_id", "merchant-b").claim("roles", List.of("USER")))
                .authorities(new SimpleGrantedAuthority("ROLE_USER"))))
        .andExpect(status().isForbidden());
```

No token is made and no signature is checked: `jwt()` puts a finished authentication in place, and
you choose its authorities yourself. It is fast and good for "who may call what". It cannot catch a
decoder that accepts expired tokens, and it does not use your `JwtAuthenticationConverter` either,
which is why `RolesConverterTest` tests the converter on its own.

---

## Task 6: Fix Token Validation

**The idea:** a correct signature only proves who made the token. It does not prove the token is
still valid, or that it carries what the code relies on.

### Before

`./inspect --expired`:

```
  exp          2026-11-27T13:44:32Z (1795787072)  expires at: EXPIRED 1 h 0 min ago
  ...
  MATCHES. This server made this token, and nobody changed it since.
  ...
  JwtDecoder:   ACCEPTED. Requests with this token are authenticated.
  ...
  This token can read 5 of the 8 invoices that exist: 5 of merchant-a.
```

Expired an hour ago, accepted. `./check 6`: 1 of 5 (only the issuer check passes).

### Find it in the code

```java
// Only accept tokens that we issued ourselves.
decoder.setJwtValidator(new JwtIssuerValidator(properties.issuer()));
```

It looks like it *adds* an issuer check. It **replaces** the validators. Out of the box a
`NimbusJwtDecoder` validates `exp` and `nbf`. `setJwtValidator` throws that away and keeps only
what you pass in: the issuer. Nothing checks the time any more. And nothing ever checked that
`merchant_id` is present: before the fix such a token got `200` and an empty list, a quiet bug that
looks like "this merchant has no invoices".

### The fix

Replace the `setJwtValidator` line:

```java
// setJwtValidator REPLACES the defaults, so put them back: exp, nbf and iss.
decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
        JwtValidators.createDefaultWithIssuer(properties.issuer()),
        required(JwtClaimNames.SUB),
        required("merchant_id")));
```

and add the helper to `SecurityConfig`:

```java
private static OAuth2TokenValidator<Jwt> required(String claim) {
    return new JwtClaimValidator<Object>(claim, value -> value instanceof String text && !text.isBlank());
}
```

Imports: `org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator`,
`org.springframework.security.oauth2.core.OAuth2TokenValidator`, and from
`org.springframework.security.oauth2.jwt`: `Jwt`, `JwtClaimNames`, `JwtClaimValidator`,
`JwtValidators`. The `JwtIssuerValidator` import is no longer needed.

### After

`./inspect --expired`:

```
  JwtDecoder:   REFUSED. Every request with this token gets a 401.
  Reason:       An error occurred while attempting to decode the Jwt: Jwt expired at 2026-11-27T13:45:03Z
```

`./demo --bodies`, the broken-token section:

```
  alice  GET /invoices  (expired an hour ago)                401     nothing                               ok
         body: {"detail":"An error occurred while attempting to decode the Jwt: Jwt expired at 2026-11-27T13:45:12Z","instance":"/invoices","status":401,"title":"Not authenticated"}
  alice  GET /invoices  (no merchant_id claim)               401     nothing                               ok
         body: {"detail":"An error occurred while attempting to decode the Jwt: The merchant_id claim is not valid","instance":"/invoices","status":401,"title":"Not authenticated"}
```

`./check 6` is 5 of 5, `./check` prints 31 passes, and `./demo` ends with:

```
RESULT: OK. Bad tokens got 401, bob got 403 on /admin, other merchants' invoices got 404. Nobody saw or changed data that was not theirs.
```

### Inspect: three details

- **Clock skew.** The timestamp validator allows 60 seconds by default, because the clocks of the
  server that issued a token and the server that checks it are never exactly equal. A token that
  expired 30 seconds ago is still accepted; one that expired 90 seconds ago is refused (we checked
  both). Pass a `JwtTimestampValidator` with your own `Duration` to change it.
- **The algorithm is the server's choice.** `.macAlgorithm(MacAlgorithm.HS256)` pins it. A token
  that says `"alg":"HS512"` is refused with `Another algorithm expected`, and `"alg":"none"` with
  `Unsupported algorithm of none`. Never let the header pick the algorithm.
- **The tests do not wait.** `TokenValidationIT` writes `exp` an hour in the past and `nbf` an hour
  in the future. A test that sleeps until a token expires is slow and flaky.

---

## Task 7: Inspect a JWT

### Step 1: take one apart

```bash
./inspect
```

```
TOKEN (POST /login as alice)
  eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJpc3MiOiJodHRwczovL2xvZ2luLmV4YW1wbGUuY29tIiwic3ViIjoiYWxpY2UiLCJtZXJjaGFudF9pZCI6Im1lcmNoYW50LWEiLCJleHAiOjE3OTU3OTEwMDIsImlhdCI6MTc5NTc5MDEwMiwicm9sZXMiOlsiVVNFUiJdfQ.j_VHlHymaoq-qwY8HBaERKOrLMN3J-apPdHU4gk2aaA

HEADER (part 1, base64url-decoded: no key needed, anyone can do this)
  {"typ":"JWT","alg":"HS256"}

PAYLOAD (part 2, base64url-decoded: no key needed, anyone can do this)
  {"iss":"https://login.example.com","sub":"alice","merchant_id":"merchant-a","exp":1795791002,"iat":1795790102,"roles":["USER"]}

  claim        value                              meaning
  -----------  ---------------------------------  ----------------------------------
  iss          https://login.example.com          issuer: who made the token
  ...
  exp          2026-11-27T14:50:02Z (1795791002)  expires at: in 14 min 59 s

SIGNATURE (part 3)
  HMAC-SHA256 of part 1 + "." + part 2, with the server's key (authz.jwt.secret, not shown):
  MATCHES. This server made this token, and nobody changed it since.
```

Three parts, separated by dots. Parts 1 and 2 are JSON, base64url-encoded: **encoded, not
encrypted**. Part 3 is an HMAC of the first two, made with the server's key.

### Step 2: decode it yourself

Paste the middle part of your token into `jshell`, which comes with the JDK:

```
jshell> System.out.println(new String(java.util.Base64.getUrlDecoder().decode("eyJpc3MiOiJodHRwczovL2xvZ2luLmV4YW1wbGUuY29tIiwic3ViIjoiYWxpY2UiLCJtZXJjaGFudF9pZCI6Im1lcmNoYW50LWEiLCJleHAiOjE3OTU3OTEwMDIsImlhdCI6MTc5NTc5MDEwMiwicm9sZXMiOlsiVVNFUiJdfQ")))
{"iss":"https://login.example.com","sub":"alice","merchant_id":"merchant-a","exp":1795791002,"iat":1795790102,"roles":["USER"]}
```

No key, no library. Everyone who holds a token can read it: the user, their browser extensions,
every proxy and log file it passes through. So a JWT must never hold a password, a secret, an API
key, or personal data you would not print in a log (an email address, a date of birth, an IBAN).
Put an id in it and look the rest up. `TokenServiceTest` pins exactly which claims a login token
carries. (If the content really must be hidden, that is JWE, an encrypted JWT, a different thing.)

### Step 3: edit it

```bash
./inspect --edit merchant_id=merchant-b
```

```
  {"iss":"https://login.example.com","sub":"alice","merchant_id":"merchant-b","exp":1795791020,"iat":1795790120,"roles":["USER"]}
  ...
  DOES NOT MATCH. Made with another key, or changed after it was signed.
  ...
  JwtDecoder:   REFUSED. Every request with this token gets a 401.
  Reason:       An error occurred while attempting to decode the Jwt: Signed JWT rejected: Invalid signature
```

Reading is free, changing is not. To make a new valid signature alice needs the key. This is why
Task 2 could trust `merchant_id` from the token and Task 4 could not trust `?merchantId=`.

### Step 4: no signature at all

```bash
./inspect --alg-none
```

```
SIGNATURE (part 3)
  EMPTY. The header says alg "none": nothing proves who made this token.

  JwtDecoder:   REFUSED. Every request with this token gets a 401.
  Reason:       Unsupported algorithm of none
```

`alg: none` is part of the JWT standard, for tokens whose integrity is guaranteed some other way.
Libraries that let the header choose the algorithm have accepted such tokens in the past, and that
is a whole class of real vulnerabilities. Spring's decoder only accepts the algorithm you
configured.

### Step 5: where the key lives

```properties
authz.jwt.secret=${JWT_SECRET:dev-only-not-a-secret-do-not-use-outside-your-laptop}
```

- The default is in a public repository on purpose: a placeholder, named so nobody mistakes it for a
  real key, and never printed by the tools. `JWT_SECRET` overrides it. A real key comes from a secret
  store (Vault, AWS Secrets Manager, a Kubernetes secret) through the environment, never from git.
  `JwtProperties` refuses anything shorter than 32 bytes: HS256 needs a 256-bit key.
- **HS256 is symmetric**: the same key signs and checks. Every service that can check a token can
  also make one. Fine for one application that issues its own tokens, as here.
- In production the tokens come from an **identity provider** (Keycloak, Auth0, Okta, Cognito, Entra
  ID). It signs with **RS256** (or ES256) and a **private key** that never leaves it. Your API only
  has the **public key**, which it downloads from the provider's **JWKS** endpoint. In Spring Boot
  that is one property, `spring.security.oauth2.resourceserver.jwt.issuer-uri`, and no key in your
  configuration at all. A stolen API server cannot mint tokens, and the provider can rotate keys:
  the `kid` header says which one signed the token.

### Step 6: what a 401 tells the client

`./demo --bodies` prints the `WWW-Authenticate` header of every 401: `Bearer error="invalid_token"`
plus the reason, which tells a client to get a new token rather than retry the same one. Spring
Security 7 also adds `resource_metadata="http://localhost:.../.well-known/oauth-protected-resource"`
(RFC 9728), which points clients at a description of this resource server.

---

## Task 8: Compare, and What JWTs Cannot Do

### Step 1: before and after

| Request | Before | After | What fixed it |
|---|---|---|---|
| No token, edited token, `alg: none`, wrong key | 401 | 401 | Spring Security, from the start |
| Expired token, no `merchant_id` | 200 | 401 | Task 6: validators |
| alice `GET /invoices/4` (merchant-b) | 200 | 404 | Task 2: scoped query |
| alice `PUT /invoices/5`, `DELETE /invoices/6` | 200, 204 | 404, 404 | Task 2 |
| alice `GET /invoices?merchantId=merchant-b` | merchant-b's invoices | her own | Task 4: tenant from the token |
| alice `POST /invoices` with `merchantId`, `status`, `id` | obeyed | ignored | Task 4: request DTO |
| bob `GET /admin/invoices` | 200 | 403 | Task 5: `@PreAuthorize` + method security |
| admin `GET /admin/invoices` | 200 | 200 | Task 5: roles mapped to `ROLE_` |

One row was right from the start, and it is the one people mean when they say "we use JWTs".

### Step 2: logout, and other things a JWT cannot do

alice leaves the company at 10:00. Her token was issued at 09:58 with a 15-minute lifetime. Until
10:13 it works, on every server, and nothing in this project can stop it: the API checks the
signature and the time, and never asks anyone. That is what "stateless" means, and it cuts both ways.

- **Short access tokens and refresh tokens.** Access tokens live 5 to 15 minutes. A refresh token
  gets new ones and is stored and checked by the identity provider, so revoking it ends the session
  within one access-token lifetime. This is the standard answer.
- **A deny-list.** Give every token a `jti` (token id), and on logout put the `jti` in a shared
  store until its `exp`. Instant revocation, at the price of a lookup on every request: the database
  call a stateless token was meant to avoid.
- **Changed roles.** Demote the admin and the old token still says `"roles": ["USER","ADMIN"]` until
  it expires. Same answers: short lifetimes, or look the roles up instead of trusting the token for
  them.

### Step 3: where each check belongs

| Check | Where | Why there |
|---|---|---|
| Is the token valid? | The `JwtDecoder`, in the filter chain | Before any of your code runs, the same for every endpoint |
| May this caller use this endpoint? | `@PreAuthorize` or `requestMatchers` | It depends on who you are, not on a row |
| May this caller touch this record? | The query: `WHERE merchant_id = ?` | It depends on the row, so it has to be where the row is read |

Method security cannot do the third job well: it would have to load the row first, then compare,
and every new query is a new chance to forget. The tenant check belongs in the **data access
layer**, and the safest version is one where the unscoped query does not exist. Teams that want a
net below that use Hibernate's `@TenantId` or filters, which add the tenant to every query, or
Postgres **row-level security**, which makes the database itself refuse the rows.

### How to say it in an interview

> "Authentication is who you are; authorisation is what you may do. With JWTs, Spring Security's
> resource server does the first: it checks the signature with an algorithm I configured, the
> expiry, the issuer and the claims I rely on, and I make sure `setJwtValidator` adds to the default
> validators instead of replacing them. A failure there is a 401. Authorisation has two levels. For
> endpoints I use roles, with `@PreAuthorize` and `@EnableMethodSecurity`, and a converter that maps
> the token's roles claim to `ROLE_` authorities. That failure is a 403. For records, the most common
> API vulnerability is an IDOR: a valid token and someone else's id in the URL. I prevent it by
> taking the tenant from the token and putting it in every query, `findByIdAndMerchantId`, never
> trusting a tenant id from the URL or the body, and using request DTOs so a client cannot set the
> tenant, the status or the id. Another tenant's record is a 404, the same as a missing one, so ids
> cannot be probed. And I keep tokens short-lived, because a JWT cannot be revoked before it
> expires."

Then be ready for the follow-ups in "Questions to Ask Afterwards" at the end of
[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md).

---

## Clean up

```bash
docker compose down
```
