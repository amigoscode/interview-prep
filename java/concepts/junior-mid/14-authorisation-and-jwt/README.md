# Authorisation and JWT — Authenticated Is Not Authorised

> **In `start/`, `./check` FAILS on purpose: 15 of 31 checks pass.** That is the exercise, not a
> broken checkout. Tasks 2, 4, 5 and 6 turn the other 16 green.

An invoicing API serves many merchants. Every request needs a valid JWT, Spring Security checks the
signature, and an unsigned or edited token gets a 401. It looks secure. Then alice, who works for
merchant A, changes `/invoices/1` to `/invoices/4` in the URL and reads merchant B's invoice. She
changes it, deletes another one, creates one in merchant B's name, and steals a fourth by putting
`"id": 4` in a request body. This project lets you watch that happen with real tokens, fix it, and
see what each fix changes.

It answers the interview questions students most often get wrong:

- "What is the difference between authentication and authorisation? When is it a 401, when a 403?"
- "What is an IDOR? How do you stop one user reading another user's data?"
- "Another tenant's record: 403 or 404?"
- "Your `@PreAuthorize("hasRole('ADMIN')")` lets everyone in, or locks the admin out. Why?"
- "What is inside a JWT? Can the user read it? Can the user change it?"
- "How do you log a user out when you use JWTs?"

## Tech Stack

- **Java 25**, **Spring Boot 4**, **Spring Security 7** (OAuth2 resource server, JWT), Spring Data JPA
- **PostgreSQL 17** in Docker
- JUnit 5, AssertJ, Testcontainers, spring-security-test

## What you need

- JDK 25
- Docker, running

## Getting Started

Work in `start/`. Commands are shown for macOS and Linux; on Windows type `.\demo` where you see
`./demo` (same for `inspect` and `check`).

```bash
cd start
docker compose up -d      # Postgres on port 5453
./demo                    # watch alice read, change and delete merchant B's invoices
./check                   # 15 of 31 pass: that is your starting point
```

The first run downloads Maven and the dependencies, so it takes a minute or two.

When you are finished: `docker compose down`.

## The three tools

### `./demo` — see who can do what

Starts the real application, logs in as alice (merchant A), bob (merchant B) and admin, and sends
real HTTP requests with real tokens: fair ones, broken tokens, and the requests an attacker would
send. Prints one row per request (who, request, status, whose data came back) and ends with one
`RESULT` line per problem found. Every run starts from the same six invoices.

```
./demo              the whole tour
./demo --sql        print the SQL of every request above its row: is the merchant in the WHERE clause?
./demo --bodies     print every response body and WWW-Authenticate header
./demo --help
```

### `./inspect` — take a token apart

Logs in (or makes a broken token), then shows the token's header and claims decoded, when it
expires, whether its signature matches, what Spring Security makes of it (accepted or refused, and
the authorities), and which invoices it can read compared with which exist. Only sends GET requests.

```
./inspect                                  alice's token
./inspect --user admin                     bob or admin instead
./inspect --edit merchant_id=merchant-b    alice's token, edited after signing
./inspect --alg-none                       alice's claims with no signature at all
./inspect --expired                        alice's claims, expired an hour ago
./inspect --token eyJ...                   any token you paste
```

### `./check` — are the acceptance criteria met?

`./check 2` runs the tests for Task 2 and prints one line per criterion. `./check` runs everything.
`./mvnw verify` runs the same tests the usual Maven way.

The tests are the acceptance criteria. **Never edit, delete or disable a test.** Most of them start
the real application against a real Postgres (Testcontainers) and send it real HTTP requests with
real tokens. Nothing waits for a token to expire: the tests write the expiry in the past.

## The code

```
start/src/main/java/com/amigoscode/authz/
├── security/
│   ├── SecurityConfig.java      the filter chain, the JwtDecoder, the authorities converter. Tasks 5 and 6
│   ├── TokenService.java        makes the tokens POST /login hands out. Nothing to change here
│   ├── JwtProperties.java       authz.jwt.*: the dev-only key, the issuer, how long a token lives
│   ├── Caller.java              who is calling (username, merchant), read from the checked token
│   └── SecurityProblems.java    the bodies of the 401 and the 403
├── login/                       POST /login: checks the bcrypt password, returns a token
├── invoice/
│   ├── InvoiceController.java   the /invoices endpoints. Tasks 2 and 4
│   ├── InvoiceService.java      THE MAIN BUG IS HERE. Tasks 2 and 4
│   └── InvoiceRepository.java   the queries. Task 2
├── admin/AdminController.java   GET /admin/invoices: every merchant's invoices. Task 5
└── demo/                        the demo and inspect tools. Nothing to change here
```

| Endpoint | What it does |
|---|---|
| `POST /login` | `{"username":"alice","password":"password"}` returns a token. The only endpoint without a token |
| `GET /invoices` | the caller's invoices |
| `GET` / `PUT` / `DELETE /invoices/{id}` | one invoice |
| `POST /invoices` | a new invoice |
| `GET /admin/invoices` | every merchant's invoices, for the platform's support staff |

| User | Merchant | Roles | Password |
|---|---|---|---|
| alice | merchant-a (invoices 1-3) | USER | `password` |
| bob | merchant-b (invoices 4-6) | USER | `password` |
| admin | platform | USER, ADMIN | `password` |

**About the signing key.** Tokens are signed with HMAC-SHA256. The key is in
`application.properties` as `dev-only-not-a-secret-...`, on purpose, in a public repository: it is
a placeholder for your laptop and nothing else. Set `JWT_SECRET` to override it. A real key never
lives in a file in git (Task 7 says where it does live, and why production uses an identity
provider with RS256 instead).

## Two ways to work

- **[`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md)**: challenge mode. A story, acceptance criteria and
  hints for each task. Use this if you want to work it out yourself.
- **[`TASKS_GUIDED.md`](TASKS_GUIDED.md)**: the same eight tasks, step by step, with the output you
  should see and an explanation of why. Use this to learn the concept, or when you are stuck.

Both files use the same task numbers.

| Task | What you do | Checked by |
|---|---|---|
| 1 | See it break: every token is checked, and alice still reads merchant B's invoices | `./check 1` (passes: authentication already works) |
| 2 | Fix the IDOR: scope every query to the merchant in the token | `./check 2` |
| 3 | Inspect the fix: the WHERE clause, and 404 rather than 403 | you answer questions |
| 4 | Fix the merchant that comes from the request, and the mass assignment | `./check 4` |
| 5 | Fix the admin endpoint: a role check that really checks | `./check 5` |
| 6 | Fix token validation: expired tokens and missing claims | `./check 6` |
| 7 | Inspect a JWT: who can read it, what the signature proves, where the key lives | you answer questions |
| 8 | Compare, and what JWTs cannot do | you answer questions |

## Solution

`solution/` is the same project with every task done: `cd solution && ./check` prints 31 of 31.

To start again from scratch: `git checkout -- start` (this throws away your changes in `start/`).

<details>
<summary>Spoiler: the bugs and the fixes</summary>

**Authentication works (Task 1).** No token, garbage, a wrong key, `alg: none`, a payload edited
after signing: all 401, from the first run. The token tells the API *who* alice is. Nothing asks
whether invoice 4 is *hers*.

**IDOR (Task 2).** `InvoiceService` loads invoices with `findById(id)`. Fix: every query carries
the merchant from the token, `findByIdAndMerchantId(id, caller.merchantId())`, and the repository
extends `Repository` instead of `JpaRepository` so the unscoped `findById` no longer exists. Another
merchant's invoice is a **404**, the same as an id that does not exist: a 403 would confirm that the
id exists.

**Tenant from the request (Task 4).** `GET /invoices?merchantId=merchant-b` trusted the parameter,
and `POST /invoices` bound the JSON straight onto the entity, so the client chose the merchant, the
status and even the id (`"id": 4` turned the insert into a merge that overwrote invoice 4). Fix: the
merchant only ever comes from the token, and a `CreateInvoiceRequest` record holds only what the
client may choose, with `@Valid`.

**Roles (Task 5).** `@PreAuthorize("hasRole('ADMIN')")` does nothing without
`@EnableMethodSecurity`. Once it works, it locks the admin out: the default
`JwtAuthenticationConverter` reads the `scope` claim into `SCOPE_` authorities, and our token says
`"roles": ["ADMIN"]`. Fix: read `roles` with the prefix `ROLE_`.

**Token validation (Task 6).** `decoder.setJwtValidator(new JwtIssuerValidator(...))` *replaces*
the default validators, so expiry was no longer checked. Fix:
`JwtValidators.createDefaultWithIssuer(...)` plus required `sub` and `merchant_id` claims.

**401 or 403.** 401: I do not know who you are (no token, or one I do not trust). 403: I know who
you are, and you may not do this. 404: as far as you are concerned, it does not exist.

</details>
