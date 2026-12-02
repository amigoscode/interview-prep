# Interview Tasks — Authorisation and JWT

> **In `start/`, `./check` FAILS on purpose: 15 of 31 checks pass.** Tasks 2, 4, 5 and 6 turn the
> other 16 green. Tasks 1, 3, 7 and 8 are inspection tasks: you run things, look, and answer
> questions.

Do the tasks in order. Every fix is followed by an inspection: Tasks 3 and 7 are nothing else, and
Tasks 4 to 6 each end with an **Inspect** part. A green test tells you the fix works, the
inspection tells you **why**, and the why is what an interviewer asks for.

Stuck, or want the explanation? The same task number in [`TASKS_GUIDED.md`](TASKS_GUIDED.md) walks
you through it with the expected output.

Commands are for macOS and Linux. On Windows type `.\demo`, `.\inspect` and `.\check`.

**Rules:** work in `start/`. Never edit, delete or disable a test. Do not change `TokenService`
(the tokens `POST /login` hands out are correct) or anything in `demo/`. The demo users all have
the password `password`.

---

## Task 1: See It Break (10 min)

**Story:** *A merchant phones support: "an invoice I have never seen is in our accounting export,
and one of ours has a different amount". The team says it cannot be another merchant: every request
needs a signed token. Before you change anything, find out what a valid token lets you do.*

**Steps:**
1. `docker compose up -d`, then `./demo`. Read the first two sections. Which broken tokens were
   refused? Which got in?
2. Read the third section. alice works for merchant-a. Which invoices did she read, change and
   delete?
3. `./demo --sql`. Find the SQL for `GET /invoices/4`. What is in its `WHERE` clause, and what is
   missing?
4. Open `InvoiceService.get` and `InvoiceController.get`. Where does the code look at the token?
5. `./inspect`. How many invoices exist, how many can alice's token read, and which ones are
   marked `NOT this token's merchant`? Look at the `updated_by` column.
6. Read the `RESULT` lines. Write down, for each one, whether it is an authentication problem or an
   authorisation problem.

**Acceptance Criteria** (`./check 1`, already passing: authentication works)
- [ ] You can explain the difference between authentication and authorisation, using this demo
- [ ] You can say which request turned a valid token into a data leak, and which line of code let it
- [ ] You can explain why a perfectly signed token does not help here
- [ ] `AuthenticationIT`: no token, garbage, a wrong key, `alg: none` and an edited payload are all
      refused with a 401, and the right password returns a token that works

**Hints:**
- Spring Security answered "who is this?" before the controller ran. What question did nobody ask?
- `findById` has one parameter

---

## Task 2: Fix the IDOR (20 min)

**Story:** *A merchant may only see and touch its own invoices. Whatever id is in the URL, the
answer for another merchant's invoice must be the same as for an invoice that does not exist. Fix
`InvoiceService`, `InvoiceController` and `InvoiceRepository`.*

**Acceptance Criteria** (`./check 2`)
- [ ] alice still reads her own invoice — `ObjectLevelAuthorisationIT.ownInvoiceIsReadable`
      (already passing: keep it that way)
- [ ] alice asks for invoice 4 (merchant-b), and bob for invoice 1 (merchant-a): 404, with none of
      the invoice's data in the body — `ObjectLevelAuthorisationIT.anotherMerchantsInvoiceIsNotFound`
- [ ] alice updates invoice 5: 404, and the database still has the old amount
      — `ObjectLevelAuthorisationIT.anotherMerchantsInvoiceCannotBeChanged`
- [ ] alice deletes invoice 6: 404, and the invoice is still there
      — `ObjectLevelAuthorisationIT.anotherMerchantsInvoiceCannotBeDeleted`
- [ ] Another merchant's invoice and an id that does not exist get exactly the same 404
      — `ObjectLevelAuthorisationIT.anotherMerchantsInvoiceLooksLikeAnIdThatDoesNotExist`
- [ ] alice can still update and delete her own invoices
      — `ObjectLevelAuthorisationIT.ownInvoicesCanStillBeChangedAndDeleted` (already passing)
- [ ] `./demo` prints `ok` on every row of the OBJECT-LEVEL AUTHORISATION section

**Hints:**
- The merchant id is already in the token. `Caller.of(jwt)` reads it
- A Spring Data method name can carry two conditions
- Do not load the invoice and then compare the merchant in Java. Why not? (Think about the next
  developer who adds an endpoint.)
- Bonus: `JpaRepository` hands every caller `findById`, `findAll` and `deleteById`. What could you
  extend instead, so the unscoped query no longer exists?

---

## Task 3: Inspect the Object-Level Fix (15 min)

**Story:** *The tests are green. Now show what changed, and defend the 404 in a design review.*

**Steps:**
1. `./demo --sql`. Compare the SQL for `GET /invoices/4` with Task 1 step 3. Who wrote the new
   condition?
2. `./demo --bodies`. Compare the body of `GET /invoices/4` with the body of `GET /invoices/999`.
   What could alice learn if one said 403 and the other 404?
3. `./inspect`, then `./inspect --user bob`. How many invoices exist, and how many can each token
   read? What happened to invoice 4, and when will that be fixed?
4. Read the `RESULT` lines of `./demo`. alice still "read 3 invoices of merchant-b". Through which
   request?
5. Find every place in `InvoiceService` that reads an invoice. How many queries does a new
   developer have to remember to scope?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can quote the `WHERE` clause that does the authorisation, and say where the merchant id
      in it comes from
- [ ] You can give two reasons to answer 404 rather than 403 for another tenant's record, and one
      situation where 403 is the better answer
- [ ] You can explain why the check belongs in the query and not in an `if` after `findById`

---

## Task 4: Fix the Merchant That Comes From the Request (20 min)

**Story:** *The support tool sends `?merchantId=` to look at a merchant's invoices, and
`POST /invoices` reads the whole JSON body into the entity. Both let alice act as merchant B, and the
second one lets her choose the status and even the id. The merchant must come from the token and
from nowhere else, and a client may only send the fields it is allowed to choose.*

**Acceptance Criteria** (`./check 4`)
- [ ] `GET /invoices` still returns alice's 3 invoices — `TenantFromRequestIT.listReturnsOwnInvoices`
      (already passing)
- [ ] `GET /invoices?merchantId=merchant-b` as alice returns only merchant-a's invoices
      — `TenantFromRequestIT.merchantIdParameterIsIgnored`
- [ ] `POST /invoices` with `"merchantId":"merchant-b"` creates the invoice for merchant-a
      — `TenantFromRequestIT.merchantIdInTheBodyIsIgnored`
- [ ] `POST /invoices` with `"id":4` creates a new invoice and leaves invoice 4 alone
      — `TenantFromRequestIT.idInTheBodyIsIgnored`
- [ ] `POST /invoices` with `"status":"PAID"` still creates a `DRAFT`
      — `TenantFromRequestIT.statusInTheBodyIsIgnored`
- [ ] A missing customer or a negative amount is a 400, not a 500
      — `TenantFromRequestIT.invalidInvoiceIsABadRequest`

**Hints:**
- A record with only the fields the client may set. What happens to the JSON fields it has no
  component for?
- What does Spring Data's `save` do with an entity whose id is already set?
- `@Valid` and two Bean Validation annotations

**Inspect:**
1. `./demo --bodies`. Read the body of each `POST /invoices` response. Which fields of the request
   were ignored, and how?
2. `./demo --sql`. Find the SQL of the `{id: 4}` request. Before the fix it was a `select` and an
   `update ... where id=?` (`TASKS_GUIDED.md` Task 1 shows it). Why did an insert become an update?
3. Is there a legitimate reason for a support person to read another merchant's invoices? Where
   would that endpoint live, and what would protect it? (Task 5.)

---

## Task 5: Fix the Admin Endpoint (20 min)

**Story:** *`GET /admin/invoices` lists every merchant's invoices for the platform's support staff.
Right now bob, an ordinary user, can call it. Only callers with the role ADMIN may. Fix
`AdminController`, then whatever else it takes.*

**Acceptance Criteria** (`./check 5`)
- [ ] bob (roles USER) gets 403 Forbidden — `AdminRoleIT.userIsForbidden`
- [ ] admin (roles USER, ADMIN) gets 200 with every merchant's invoices
      — `AdminRoleIT.adminSeesEveryMerchant` (already passing: keep it that way)
- [ ] No token at all is still a 401, not a 403 — `AdminRoleIT.noTokenIsUnauthorizedNotForbidden`
      (already passing)
- [ ] A MockMvc request with spring-security-test's `jwt()` and only `ROLE_USER` gets 403
      — `AdminRoleIT.mockMvcJwtWithOnlyRoleUserIsForbidden`
- [ ] A token with `"roles": ["USER","ADMIN"]` becomes the authorities `ROLE_USER` and `ROLE_ADMIN`
      — `RolesConverterTest.rolesClaimBecomesRoleAuthorities`

**Hints:**
- Add the annotation first and run `./demo` before you change anything else. Then run it again
  after every change. Expect two surprises
- `./inspect --user admin` shows the authorities Spring Security built from the token
- `hasRole('ADMIN')` looks for one exact string. Which?
- `JwtGrantedAuthoritiesConverter` has a setter for the claim name and one for the prefix

**Inspect:**
1. `./inspect --user admin` before and after the converter change. What is `FACTOR_BEARER`?
2. `./demo --bodies`. Compare the `WWW-Authenticate` header of bob's 403 with the one on a 401.
3. Which annotation would you use instead of `hasRole` if the token carried `"scope": "invoices:admin"`?

---

## Task 6: Fix Token Validation (15 min)

**Story:** *Security review: "an expired token from last week still works, and a token without a
merchant reaches the controllers". Every token must be fresh, from our issuer, and say who and
which merchant it is for. Fix the `JwtDecoder` in `SecurityConfig`.*

**Acceptance Criteria** (`./check 6`)
- [ ] A token that expired an hour ago is a 401 whose `WWW-Authenticate` says `Jwt expired at`
      — `TokenValidationIT.expiredTokenIsUnauthorized`
- [ ] A token that is not valid yet (`nbf` in the future) is a 401
      — `TokenValidationIT.notYetValidTokenIsUnauthorized`
- [ ] A token without `merchant_id` is a 401 — `TokenValidationIT.tokenWithoutMerchantIsUnauthorized`
- [ ] A token without `sub` is a 401 — `TokenValidationIT.tokenWithoutSubjectIsUnauthorized`
- [ ] A token from another issuer is still a 401 — `TokenValidationIT.otherIssuerIsUnauthorized`
      (already passing)
- [ ] `./demo` prints `RESULT: OK`

**Hints:**
- Read the Javadoc of `NimbusJwtDecoder.setJwtValidator`. Does it add a validator?
- `JwtValidators` has a factory method that takes the issuer
- `DelegatingOAuth2TokenValidator` combines validators; `JwtClaimValidator` checks one claim

**Inspect:**
1. `./inspect --expired` before and after the fix. The signature matches both times. Why was that
   never enough?
2. How long after `exp` is a token still accepted? Find the default in the Spring Security docs or
   source, and say why it exists.
3. A token without `merchant_id` gave `200` and an empty list before the fix. Why is that worse
   than a 401?

---

## Task 7: Inspect a JWT (15 min)

**Story:** *A colleague wants to put the user's email and date of birth "in the token, to save a
database call", and asks whether the token is encrypted. Answer with evidence.*

**Steps:**
1. `./inspect`. Read the header and the payload. What did you need to decode them?
2. Copy the middle part of the token and decode it yourself with `jshell` (it ships with the JDK):
   `new String(java.util.Base64.getUrlDecoder().decode("<payload>"))`.
3. `./inspect --edit merchant_id=merchant-b`. What changed in the payload, what in the signature
   line, and what did Spring Security do?
4. `./inspect --alg-none`. What is in part 3? Why must a server never let the token choose its own
   algorithm?
5. Open `application.properties`. Where does the signing key come from, and who else can make
   valid tokens if they get it?
6. `./demo --bodies`: read the `WWW-Authenticate` header of the 401s.

**Acceptance Criteria** (no tests: you answer)
- [ ] You can say what each of the three parts of a JWT is, and which part proves anything
- [ ] You can say what must never go into a JWT, and why
- [ ] You can explain why HS256 with a shared key is fine for this project and not for a system
      with several services, and what RS256 and a JWKS endpoint change

---

## Task 8: Compare, and What JWTs Cannot Do (15 min)

**Story:** *"We use JWTs, so we are secure" is the sentence this project exists to take apart.
Collect the evidence, then answer the follow-ups.*

**Steps:**
1. Run `./demo` in `start/` (your fixed copy) and in `../solution`. Take the `RESULT` lines you
   wrote down in Task 1 (they are also in `TASKS_GUIDED.md`, Task 1) and put each one under
   authentication, object-level authorisation or function-level authorisation.
2. alice leaves the company at 10:00. Her token was issued at 09:58. Until when can she read
   invoices? What would you change to shorten that, and what does each option cost?
3. An admin is demoted to USER. When does `/admin/invoices` start refusing them?
4. A new endpoint `GET /invoices/{id}/pdf` is added next month. Which of today's fixes protect it
   automatically, and which does its author have to remember?

**Acceptance Criteria** (no tests: you answer)
- [ ] You can explain why a JWT cannot be revoked by default, and two ways to live with that
- [ ] You can say where `@PreAuthorize` fits and where query scoping fits, and why you need both
- [ ] You can name a defence below the repository (in Hibernate or in Postgres)

---

## Questions to Ask Afterwards

Answer out loud, in full sentences, before reading the answer in brackets.

- What is the difference between authentication and authorisation? (Authentication is proving who
  you are: here, a token signed by our issuer that names alice. Authorisation is deciding what that
  person may do: which endpoints, and which records. Spring Security did the first on every request
  from the start. Nobody did the second, so a valid token for merchant A read merchant B's data.)
- 401 or 403? (401 Unauthorized, despite its name, means not authenticated: no token, or one the
  server does not trust, expired, wrong signature. It comes with `WWW-Authenticate: Bearer`. 403
  Forbidden means authenticated and not allowed: bob's valid token on an admin endpoint.)
- What is an IDOR? (Insecure Direct Object Reference, called Broken Object Level Authorization in
  the OWASP API Security Top 10, where it is number one. The API takes an id from the client and
  returns or changes that object without checking that it belongs to the caller. Changing
  `/invoices/1` to `/invoices/4` is the whole attack.)
- How do you fix it? (Scope every query to the owner taken from the token:
  `findByIdAndMerchantId(id, caller.merchantId())`. Never trust an owner id from the URL, a query
  parameter or the body. Make the unscoped query hard to reach, for example a repository that
  extends `Repository` and only declares scoped methods.)
- Why 404 and not 403 for another tenant's record? (A 403 confirms the id exists, so an attacker
  can enumerate ids and learn how many invoices other merchants have. A 404 says nothing. It also
  falls out naturally from a scoped query: the row is simply not found. 403 is right when the caller
  may know the resource exists, for example a document shared with them read-only.)
- Are random UUIDs instead of 1, 2, 3 a fix? (No. They make ids harder to guess, but ids leak: in
  URLs, logs, emails, browser history. It is defence in depth, never the authorisation check.)
- What is mass assignment? (Binding a request body straight onto an entity, so the client can set
  fields it should never control: the tenant, the status, the id. Here `"id": 4` turned `save`
  into a merge that overwrote another merchant's invoice. Fix: a request DTO with only the allowed
  fields, and the server sets the rest.)
- Your `@PreAuthorize("hasRole('ADMIN')")` lets everyone in. Why? (Method security is off. In Spring
  Security 6 and 7 you need `@EnableMethodSecurity`; without it the annotation is silently
  ignored.)
- It now locks the admin out. Why? (`hasRole('ADMIN')` checks for the authority `ROLE_ADMIN`. The
  default `JwtAuthenticationConverter` reads the `scope` or `scp` claim and makes `SCOPE_...`
  authorities. A `roles` claim is ignored. Configure `JwtGrantedAuthoritiesConverter` with
  `setAuthoritiesClaimName("roles")` and `setAuthorityPrefix("ROLE_")`, or check
  `hasAuthority('SCOPE_...')` if your tokens carry scopes.)
- What is in a JWT, and who can read it? (Three base64url parts: header, payload, signature. The
  header and payload are encoded, not encrypted: anyone holding the token can read them. The
  signature proves who made it and that nobody changed it. So: no passwords, no secrets, no personal
  data you would not print in a log.)
- What must the server check on every token? (The signature, with an algorithm the server chose,
  never the one the header asks for. Then `exp` and `nbf`, the issuer, and for a real identity
  provider the audience. Then the claims your code relies on. In Spring, careful:
  `setJwtValidator` replaces the defaults instead of adding to them.)
- HS256 or RS256? (HS256 uses one shared secret: whoever can verify can also sign. Fine for one
  application, like this project. With an identity provider and several services you use RS256 or
  ES256: the provider signs with a private key, every API verifies with the public key it downloads
  from the provider's JWKS endpoint, and a stolen API cannot mint tokens.)
- How do you log out with JWTs? (You cannot un-issue a token: it is valid until `exp` wherever it
  goes. So keep access tokens short, 5 to 15 minutes, and use a refresh token that the server can
  revoke. If you need instant revocation, keep a deny-list of token ids (`jti`) or a per-user
  "tokens issued before" timestamp, and check it on every request. That brings back the database
  lookup a stateless token was meant to avoid.)
- How do you test this? (With real tokens against the running application for the token rules, as
  most tests here do. spring-security-test's `jwt()` post-processor for MockMvc is fast and good for
  the rules after authentication, but it skips the `JwtDecoder`, so it cannot catch a decoder that
  accepts expired tokens.)

## Tips for Interviewers

- The most common weak answer is "we validate the JWT, so we are fine". Ask what stops alice from
  changing the id in the URL. Task 1 is that question with evidence.
- Ask the candidate to predict what `GET /invoices/4` with alice's token returns before running
  `./demo`. A strong candidate asks what the query looks like before answering.
- In Task 2, watch for `findById` followed by `if (!invoice.getMerchantId().equals(...)) throw new
  ForbiddenException()`. It works for this endpoint. Ask what happens with the next endpoint, and
  with a list query, and whether a 403 leaks anything.
- In Task 4, ask what Spring Data `save` does with an entity whose id is set. Few candidates know
  it merges, and that is the difference between "the client can create a wrong invoice" and "the
  client can overwrite any invoice".
- In Task 5, ask the candidate to explain the second surprise (the admin locked out) before reading
  any code. Candidates who know the `ROLE_` and `SCOPE_` prefixes find it in a minute.
- For senior candidates, go past the tasks: a support role that may read other tenants (an explicit
  admin endpoint, audited), tenant isolation below the application (Hibernate `@TenantId` or
  filters, Postgres row-level security), token revocation, and key rotation with `kid` and JWKS.
