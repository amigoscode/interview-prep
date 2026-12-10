# Guided Tasks — Secret Storage

The same twelve tasks as [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), step by step: the command to
run, the code to write, the test that proves it, the output you should see, and why it happens.

Every piece of code here is the code on the `solutions/secret-storage` branch, in the order you build
it. When you finish Task 7, your code and tests are exactly the reference solution: 18 tests. Type the
code rather than paste it if you can: in the presentation you have to explain every line.

Budget **about two and a half hours**: two hours to build Tasks 1 to 8, then half an hour to read
Tasks 9 to 12 and the model answers to the presentation questions. Tasks 9 to 12 have no code.
They are what the interviewers ask about once the code works.

Commands are for macOS and Linux. On Windows type `.\mvnw test` instead of `./mvnw test`.

Times, ports, session ids and bcrypt hashes in the output will differ on your machine. The test
counts and the messages should match.

**What you need:** JDK 25, Docker (for Tasks 1 and 7), and `htpasswd` to make a bcrypt hash. It
ships with macOS. On Debian or Ubuntu: `sudo apt install apache2-utils`.

**Before you start**

```bash
cd java/secret-storage
./mvnw test
```

```
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

One test, `contextLoads()`. It only proves the app starts.

**Reading the test output.** `./mvnw test` prints a lot. Look for the `Tests run:` lines near the end:
one per test class, then a total.

**Where things go.** Production code is in `src/main/java/com/amigoscode/interview/`. You will add a
`security` package next to `hello`. Tests go in `src/test/java/com/amigoscode/interview/security/`.

---

## Task 1: Find the Problem and Say Who It Exposes (15 min)

No code in this task. You are collecting evidence. The problem takes seconds to find. What earns
marks is saying **who** can read it.

### Step 1: the source tree

```bash
grep -rn 'password' src
```

```
src/main/resources/application.yml:10:  admin-password: SuperSecretPassword123!
src/main/java/com/amigoscode/interview/hello/HelloController.java:15:    @Value("${app.admin-password}")
```

The admin password is committed in plain text, under a comment that says
`# TODO: This is fine for now, we'll move it later...`. Anyone with the repository can read it.

### Step 2: the jar

```bash
./mvnw -q package -DskipTests
unzip -p target/*.jar BOOT-INF/classes/application.yml
```

```
spring:
  application:
    name: secret-storage

server:
  port: 8080

app:
  # TODO: This is fine for now, we'll move it later...
  admin-password: SuperSecretPassword123!
```

Everything in `src/main/resources` is packaged into the jar. Anyone with the build output has the
password, with no access to the source code.

### Step 3: git history

```bash
git log --oneline -S 'SuperSecretPassword123!' -- src/main/resources/application.yml
```

```
afd0583 feat(secret-storage): add interview exercise
```

`-S` finds the commits that added or removed that text. When you remove the line in Task 2, a second
commit joins this list, and the first one stays. Every clone has the old value, forever.

### Step 4: the Docker image (optional, 5 min)

```bash
docker build -t secret-storage .
docker cp $(docker create secret-storage):/app/app.jar .
unzip -p app.jar BOOT-INF/classes/application.yml | tail -3
rm app.jar
```

```
app:
  # TODO: This is fine for now, we'll move it later...
  admin-password: SuperSecretPassword123!
```

The runtime image has no `unzip`, so you copy the jar out and read it on your machine. Anyone who can
pull the image has the password. (The build is slow: this Dockerfile downloads and installs Maven
with `apt-get` every time. Task 7 fixes that.)

### What to take away

Say it as a list. This is the first slide of your presentation:

| Where | Who can read it |
|-------|-----------------|
| The source tree | Everyone with repository access |
| Git history | Everyone who ever cloned it. Deleting the line does not remove it |
| The jar | Anyone with the build output |
| The Docker image | Anyone who can pull it. No source access needed |

So the password is already **compromised**. Moving it out of the file is the code change. The real
fix is to **rotate** it: change the password wherever it is used, so the leaked value stops working.
Say this without being asked.

---

## Task 2: Move the Secret Out of the Repository (30 min)

**The idea:** the app reads the secret from the environment it runs in. The repository holds only
the *name* of the variable. If the variable is missing, the app refuses to start and says why.

The reference solution stores a **bcrypt hash** in that variable, not the password, and checks it
with Spring Security. Those are Tasks 5 and 6. You build them now because they are the simplest way
to stop the controller holding a password at all. Tasks 5 and 6 then add the last pieces and explain
each choice.

### Step 1: keep `.env` out of git

At the end of the project's `.gitignore` add:

```
### Secrets ###
.env
```

```bash
touch .env
git check-ignore -v .env
```

```
java/secret-storage/.gitignore:38:.env	.env
```

Before your change, the same command printed `.gitignore:17:.env	.env`: the repository's root
`.gitignore` already ignored it. The project must not depend on that. Someone will copy this folder
into its own repository one day.

### Step 2: a committed example

Create `.env.example` in the project folder:

```
# Copy to .env (gitignored) and fill in. Never commit .env.
#
# A bcrypt hash of the admin password, never the password itself. Create one with:
#   htpasswd -bnBC 12 "" 'your-password' | tr -d ':\n'
#
# Paste it unquoted: `docker run --env-file` keeps quotes as part of the value.
# docker compose interpolates `$`, so there every `$` in the hash must be written `$$`.
ADMIN_PASSWORD_HASH=
```

A new developer copies it to `.env` and fills in the value. The file says which variable exists and
how to make its value. It holds no secret, so it is safe to commit.

### Step 3: two dependencies

In `pom.xml`, below `spring-boot-starter-web`:

```xml
        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-security</artifactId>
        </dependency>

        <dependency>
            <groupId>org.springframework.boot</groupId>
            <artifactId>spring-boot-starter-validation</artifactId>
        </dependency>
```

Security checks the password. Validation makes a missing value stop the app at startup.

### Step 4: the configuration

Replace the whole of `src/main/resources/application.yml` with:

```yaml
spring:
  application:
    name: secret-storage

server:
  port: 8080

app:
  admin:
    # Not a secret: configuration, and safe to commit.
    username: admin
    # A bcrypt hash of the password, never the password itself. Supplied by the environment
    # the app runs in and never committed. Empty here so startup fails with a clear message.
    password-hash: ${ADMIN_PASSWORD_HASH:}
```

- `${ADMIN_PASSWORD_HASH:}` means "the variable `ADMIN_PASSWORD_HASH`, or an empty string if it is
  not set". The empty string is on purpose: the next step turns it into a clear startup error.
  Do not drop the `:`. With `${ADMIN_PASSWORD_HASH}` and no variable, this app **starts anyway**:
  the unresolved placeholder is not blank, so the check in the next step does not see it. (A test in
  Step 8 catches that mistake.)
- The username stays here. It is configuration, not a secret. Making it a second required variable
  adds work for every developer and protects nothing.

### Step 5: the properties class

Create `src/main/java/com/amigoscode/interview/security/AdminProperties.java`:

```java
package com.amigoscode.interview.security;

import jakarta.validation.constraints.NotBlank;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

/**
 * The admin account. The password is never configured, only its bcrypt hash, which comes from the
 * environment (ADMIN_PASSWORD_HASH). Validation runs at startup, so a missing or plaintext value
 * stops the app with a message naming the property instead of failing on the first request.
 */
@Validated
@ConfigurationProperties("app.admin")
public record AdminProperties(

        @NotBlank
        String username,

        @NotBlank(message = "is not set: export ADMIN_PASSWORD_HASH, see .env.example")
        String passwordHash
) {
}
```

Spring binds `app.admin.username` and `app.admin.password-hash` to this record when the app starts.
`@Validated` checks the annotations at that moment. An empty value stops startup with the message
you wrote. (The comment says "or plaintext": that check comes in Task 6.)

Spring only creates the record if it is told to look for it. In `SecretStorageApplication.java` add
the import and the annotation:

```java
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class SecretStorageApplication {
```

### Step 6: let Spring Security check the password

Create `src/main/java/com/amigoscode/interview/security/SecurityConfig.java`:

```java
package com.amigoscode.interview.security;

import static org.springframework.security.config.Customizer.withDefaults;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.provisioning.InMemoryUserDetailsManager;
import org.springframework.security.web.SecurityFilterChain;

@Configuration
public class SecurityConfig {

    // Every path requires authentication unless it is explicitly permitted here, so a new
    // endpoint is private by default. Basic auth needs no session.
    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        return http
                .authorizeHttpRequests(auth -> auth.anyRequest().authenticated())
                .httpBasic(withDefaults())
                .build();
    }

    @Bean
    UserDetailsService userDetailsService(AdminProperties admin) {
        return new InMemoryUserDetailsManager(
                User.withUsername(admin.username())
                        .password(admin.passwordHash())
                        .roles("ADMIN")
                        .build());
    }

    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

}
```

- `anyRequest().authenticated()`: every path needs credentials. A new endpoint is private by default.
- `httpBasic(...)`: Spring reads and checks the `Authorization: Basic ...` header for you.
- One user, `admin`, whose password is the bcrypt hash from `AdminProperties`.
- `BCryptPasswordEncoder` hashes the password the client sends and compares it with the stored hash.

The comment promises "Basic auth needs no session". The code does not keep that promise yet. You will
see what that costs in Task 5.

### Step 7: the controller loses its password

Replace the whole of `HelloController.java` with:

```java
package com.amigoscode.interview.hello;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class HelloController {

    @GetMapping("/")
    public String hello() {
        return "Hello, welcome to the secret storage case!";
    }

}
```

No `@Value`, no header parsing, no password. Spring Security runs before the controller. If the
request reaches `hello()`, it is already authenticated.

### Step 8: the tests

The existing test now fails: nothing sets `ADMIN_PASSWORD_HASH`. Give it its own throwaway hash.
In `SecretStorageApplicationTests.java` change the annotation to:

```java
@SpringBootTest(properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
```

That is a bcrypt hash of `test-password`, with cost 4 so the tests stay fast. It is worthless outside
the tests, so it is fine to commit.

Create `src/test/java/com/amigoscode/interview/security/StartupValidationTest.java`:

```java
package com.amigoscode.interview.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.StandardEnvironment;

import com.amigoscode.interview.SecretStorageApplication;

/**
 * The app must refuse to start without a usable secret, rather than start and fail later.
 */
class StartupValidationTest {

    // bcrypt hash of "test-password", cost 4
    private static final String HASH = "$2y$04$M9yAIlLg2mUCwlzLYs38Te/G7zrQO7OBRLdO2uSmYgOwD07htHS.e";

    @Test
    void refusesToStartWithoutAHash() {
        assertThatThrownBy(() -> start("--app.admin.password-hash="))
                .rootCause()
                .hasMessageContaining("passwordHash")
                .hasMessageContaining("ADMIN_PASSWORD_HASH");
    }

    // The tests above set app.admin.password-hash directly, so they pass whatever application.yml
    // says. These two go through ADMIN_PASSWORD_HASH, the variable the README tells people to set.

    @Test
    void readsTheHashFromAdminPasswordHash() {
        try (ConfigurableApplicationContext app = new SpringApplicationBuilder(SecretStorageApplication.class)
                .run("--ADMIN_PASSWORD_HASH=" + HASH, "--server.port=0")) {
            assertThat(app.getBean(AdminProperties.class).passwordHash()).isEqualTo(HASH);
        }
    }

    // Fails if application.yml ever holds a value or a default again. The machine's own
    // environment is left out, in case ADMIN_PASSWORD_HASH is set on it.
    @Test
    void refusesToStartWhenAdminPasswordHashIsNotSet() {
        StandardEnvironment noVariables = new StandardEnvironment();
        noVariables.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);

        assertThatThrownBy(() -> new SpringApplicationBuilder(SecretStorageApplication.class)
                .environment(noVariables)
                .run("--server.port=0")
                .close())
                .rootCause()
                .hasMessageContaining("ADMIN_PASSWORD_HASH");
    }

    // Passed as a command-line argument, which outranks application.yml and any
    // ADMIN_PASSWORD_HASH on the machine. Default properties would be overridden by both.
    private static void start(String argument) {
        new SpringApplicationBuilder(SecretStorageApplication.class)
                .run(argument, "--server.port=0")
                .close();
    }

}
```

Each test starts the real application and checks what happens:

- `refusesToStartWithoutAHash`: an empty value stops startup, and the message names the variable.
- `readsTheHashFromAdminPasswordHash`: a value given as `ADMIN_PASSWORD_HASH` really reaches
  `AdminProperties`. A typo in `application.yml` (say `${ADMIN_PASSWORD:}`) fails this test.
- `refusesToStartWhenAdminPasswordHashIsNotSet`: with no environment at all, startup fails. If anyone
  ever puts a value or a default back into `application.yml`, this test fails. That is the original
  bug, so it deserves a test.
- `--server.port=0` picks a free port, so the tests never fight over 8080.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 8.164 s -- in com.amigoscode.interview.security.StartupValidationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.562 s -- in com.amigoscode.interview.SecretStorageApplicationTests
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Break it on purpose

Put a "temporary" default hash back into `application.yml`, the way the original `TODO` did:

```yaml
    password-hash: ${ADMIN_PASSWORD_HASH:$2y$12$dFuRw9LmoAWOJaXN4zvMIuBhne4JMmYDiC8750UYV318f7vYdfiIq}
```

```
[ERROR] Failures: 
[ERROR]   StartupValidationTest.refusesToStartWhenAdminPasswordHashIsNotSet:47 
Expecting code to raise a throwable.
[INFO] 
[ERROR] Tests run: 4, Failures: 1, Errors: 0, Skipped: 0
```

The app started when it should not have. Every other test passed, because they all bring their own
hash. Put the line back to `${ADMIN_PASSWORD_HASH:}`.

### Run the app for real

Without the variable:

```bash
./mvnw spring-boot:run
```

```
APPLICATION FAILED TO START
***************************

Description:

Binding to target com.amigoscode.interview.security.AdminProperties failed:

    Property: app.admin.passwordHash
    Value: ""
    Origin: class path resource [application.yml] - 14:20
    Reason: is not set: export ADMIN_PASSWORD_HASH, see .env.example


Action:

Update your application's configuration
```

That is the criterion: the app stops at startup, with a message that names the variable, instead
of starting with an empty password.

Now make a hash and run it properly:

```bash
htpasswd -bnBC 12 "" 'choose-a-password' | tr -d ':\n'
```

```
$2y$12$WTpCBGtihdcV3xhHSbMhDutkEF7PPwhsomAJr6klvKiTSF/Q9KRPK
```

(Your hash will be different every time: bcrypt adds a random salt.) Paste it into `.env` after
`ADMIN_PASSWORD_HASH=`, with no quotes. Then, in the terminal, use **single quotes**:

```bash
export ADMIN_PASSWORD_HASH='<paste your hash>'
./mvnw spring-boot:run
```

In a second terminal:

```bash
curl -i http://localhost:8080
curl -u admin:choose-a-password http://localhost:8080
```

```
HTTP/1.1 401 
Set-Cookie: JSESSIONID=AE7BBFD540A2A5C9BA6F519CEA68FC80; Path=/; HttpOnly
WWW-Authenticate: Basic realm="Realm"
...

Hello, welcome to the secret storage case!
```

It works. Keep an eye on that `Set-Cookie` line. It comes back in Task 5.

### Step 9: the README

The last criterion: the README's run instructions must work when followed literally. The old README
says `docker run -p 8080:8080 secret-storage`, which now stops at startup. Replace the README's
"Getting Started" commands with these, from the reference solution:

````markdown
### Configure the Admin Password

The app never sees the password, only a bcrypt hash of it, supplied by the environment. Nothing
secret is committed and nothing secret is built into the jar or the image.

```bash
cp .env.example .env
htpasswd -bnBC 12 "" 'choose-a-password' | tr -d ':\n'   # paste the output into .env
```

Paste the hash into `.env` **unquoted**: `docker run --env-file` keeps quotes as part of the value.
Without `ADMIN_PASSWORD_HASH` the app refuses to start and says so.

### Run the Application

```bash
export ADMIN_PASSWORD_HASH='<paste the hash>'
./mvnw spring-boot:run
```

### Run with Docker

```bash
docker build -t secret-storage .
docker run --env-file .env -p 8080:8080 secret-storage
```

### Try the Endpoint

```bash
curl -u admin:choose-a-password http://localhost:8080
```
````

Also add `htpasswd` to the prerequisites, and delete the line "Password: *(check the source code)*".
You will check the Docker command in Task 7.

### Check it

The official checks for this task are the worked solution's own tests, kept in `checks/2`. They
only run when you ask for them:

```bash
./mvnw test -Dcheck=2
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 4.094 s -- in com.amigoscode.interview.security.Task2StartupCheck
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.151 s -- in com.amigoscode.interview.security.Task2ContextLoadsCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

Above the results you will see `APPLICATION FAILED TO START` more than once. That is the checks
starting the app without a hash on purpose. They need no `.env` and ignore any `ADMIN_PASSWORD_HASH`
set in your shell. Task 1 has no checks: it is command-line work.

### What to take away

- The repository now says *which* secret the app needs, never *what* it is.
- Fail fast, and say why. A clear startup error costs a new developer one minute. An app that starts
  and rejects every login costs an afternoon.
- Removing the value from the file does not make the old password safe. It is still in git history,
  in old jars and in old images. **Rotate it.**

---

## Task 3: Fix the Header Parsing Bugs (15 min)

**The idea:** the original controller decoded the `Authorization` header by hand. Your Task 2 change
deleted that code. First see what it got wrong, then prove Spring Security gets it right.

### Step 1: see the bugs in the original

Put your work aside for a moment, so the original code is back:

```bash
git stash --include-untracked
./mvnw spring-boot:run
```

(No variable needed: the original reads the password from `application.yml`.) In a second terminal,
send the three headers from the task:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -H 'Authorization: Basic %%%%' http://localhost:8080
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: basic $(printf 'admin:SuperSecretPassword123!' | base64)" http://localhost:8080
curl -s -o /dev/null -w '%{http_code}\n' -H 'Authorization: Basic YWRtaW4=' http://localhost:8080
```

```
500
401
401
```

And the server log for the first one:

```
java.lang.IllegalArgumentException: Illegal base64 character 25
```

Stop the app (Ctrl+C) and bring your work back:

```bash
git stash pop
```

What each line of the original did wrong:

```java
        if (authHeader == null || !authHeader.startsWith("Basic ")) {
```

`startsWith("Basic ")` is case-sensitive. RFC 7235 says the scheme is not, so `basic` with the right
password must be `200`. The original gave `401`.

```java
        String decoded = new String(Base64.getDecoder().decode(authHeader.substring(6)));
```

Two problems on one line. `decode()` throws `IllegalArgumentException` on bad input, nothing catches
it, and the client gets a `500`. And `new String(bytes)` uses the platform's default charset. RFC 7617
says the credentials are UTF-8. Since Java 18 the default is UTF-8 on every machine, so on Java 25
this works by luck. On Java 17 or older, or with `-Dfile.encoding=COMPAT`, it follows the machine's
locale, and a non-ASCII password breaks in a container. Always name the charset.

```java
        if (parts.length == 2 && "admin".equals(parts[0]) && adminPassword.equals(parts[1])) {
```

This one is correct: the length is checked **before** `parts[1]` is read, so `YWRtaW4=` (`admin`, no
colon) is a clean `401`. The trap is in rewrites. A real candidate moved the check and read `parts[1]`
on the line above it: `ArrayIndexOutOfBoundsException`, `500`.

### Step 2: the same headers against your version

Start your version again (with `ADMIN_PASSWORD_HASH` exported, as in Task 2), and send the same three
headers, this time with your password in the second one:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -H 'Authorization: Basic %%%%' http://localhost:8080
curl -s -o /dev/null -w '%{http_code}\n' -H "Authorization: basic $(printf 'admin:choose-a-password' | base64)" http://localhost:8080
curl -s -o /dev/null -w '%{http_code}\n' -H 'Authorization: Basic YWRtaW4=' http://localhost:8080
```

```
401
200
401
```

All three fixed, and you wrote no parsing code. That is the answer to the interviewer's question
"which of these would Spring Security have handled for free?": all of them.

### Step 3: tests that keep them fixed

`curl` proves it today. A test proves it on every build. These tests start the real server on a random
port and send real HTTP requests, exactly like `curl`.

Create `src/test/java/com/amigoscode/interview/security/AuthenticationTest.java`:

```java
package com.amigoscode.interview.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Drives the real server over HTTP, exactly as curl would, so the whole filter chain is exercised.
 * The test credential is supplied here and is worthless: the build needs no real secret.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "test-password", cost 4 to keep the tests fast
        properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
class AuthenticationTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void malformedBase64IsRejectedNotAServerError() throws Exception {
        assertThat(get("/", "Basic %%%%").statusCode()).isEqualTo(401);
    }

    @Test
    void credentialsWithoutAColonAreRejectedNotAServerError() throws Exception {
        assertThat(get("/", basic("admin")).statusCode()).isEqualTo(401);
    }

    @Test
    void schemeIsCaseInsensitive() throws Exception {
        String lowercase = "basic " + encode("admin:test-password");

        assertThat(get("/", lowercase).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> get(String path, String authorization) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        return client.send(request.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static String basic(String credentials) {
        return "Basic " + encode(credentials);
    }

    private static String encode(String credentials) {
        return Base64.getEncoder().encodeToString(credentials.getBytes(StandardCharsets.UTF_8));
    }

}
```

`java.net.http.HttpClient` is in the JDK, so you add no test dependency. `get(path, null)` sends no
`Authorization` header at all.

The charset needs a test of its own. A *wrong* non-ASCII password gets `401` whatever the charset,
so it proves nothing. You need a *correct* non-ASCII password: it gets `200` only if the server decodes
UTF-8. That needs a different hash, so it is a second class.

Create `src/test/java/com/amigoscode/interview/security/NonAsciiPasswordTest.java`:

```java
package com.amigoscode.interview.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * RFC 7617: the credentials are UTF-8. A password with non-ASCII characters only works if the
 * server decodes the header as UTF-8, whatever the platform's default charset is.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "pässwörd", cost 4
        properties = "app.admin.password-hash=$2y$04$/CNaxD.pb40yE8OHg0a.pOkEoTUOVbQcIfgsOWpR.78ntgwie3/iu")
class NonAsciiPasswordTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void nonAsciiPasswordSentAsUtf8IsAccepted() throws Exception {
        assertThat(get(basic("admin:pässwörd", StandardCharsets.UTF_8))).isEqualTo(200);
    }

    @Test
    void theSamePasswordSentAsLatin1IsRejected() throws Exception {
        assertThat(get(basic("admin:pässwörd", StandardCharsets.ISO_8859_1))).isEqualTo(401);
    }

    private int get(String authorization) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/"))
                .header("Authorization", authorization)
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private static String basic(String credentials, Charset charset) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(charset));
    }

}
```

The same password, sent as UTF-8 bytes, gets in. Sent as Latin-1 bytes, it does not. Together the
two tests prove the server decodes UTF-8 and nothing else.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 11.27 s -- in com.amigoscode.interview.security.NonAsciiPasswordTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.146 s -- in com.amigoscode.interview.security.StartupValidationTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.964 s -- in com.amigoscode.interview.security.AuthenticationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.185 s -- in com.amigoscode.interview.SecretStorageApplicationTests
[INFO] Tests run: 9, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### Check it

```bash
./mvnw test -Dcheck=3
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.896 s -- in com.amigoscode.interview.security.Task3HeaderParsingCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.248 s -- in com.amigoscode.interview.security.Task3NonAsciiPasswordCheck
[INFO] Tests run: 5, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Bad input from a client is a `4xx`, never a `500`. A `500` says "the server is broken", and it
  fills your error logs with stack traces anyone can trigger.
- Every hand-written parser of a standard header has bugs like these. Use the framework's.
- A test named after a property must be able to fail when the property is broken. "Wrong non-ASCII
  password gets 401" passes with any charset. "Right non-ASCII password gets 200" does not.

---

## Task 4: Prove It With Tests (10 min)

**The idea:** the happy path and the obvious failures. With Task 3's tests, they cover every
criterion of this task.

### Step 1: four tests

In `AuthenticationTest`, add these right after `private int port;`, above
`malformedBase64IsRejectedNotAServerError`:

```java
    @Test
    void noCredentialsIsChallenged() throws Exception {
        HttpResponse<String> response = get("/", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                value -> assertThat(value).startsWith("Basic"));
    }

    @Test
    void correctCredentialsAreAccepted() throws Exception {
        HttpResponse<String> response = get("/", basic("admin:test-password"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("Hello, welcome to the secret storage case!");
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        assertThat(get("/", basic("admin:wrong")).statusCode()).isEqualTo(401);
    }

    @Test
    void wrongUsernameIsRejected() throws Exception {
        assertThat(get("/", basic("root:test-password")).statusCode()).isEqualTo(401);
    }
```

The `WWW-Authenticate` header is what makes a browser show its login box. A `401` without it is a
broken challenge.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 9.781 s -- in com.amigoscode.interview.security.NonAsciiPasswordTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.990 s -- in com.amigoscode.interview.security.StartupValidationTest
[INFO] Tests run: 7, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.801 s -- in com.amigoscode.interview.security.AuthenticationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.372 s -- in com.amigoscode.interview.SecretStorageApplicationTests
[INFO] Tests run: 13, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

These ran without `.env` and without `ADMIN_PASSWORD_HASH`: every test class brings its own throwaway
hash. That is the last criterion. A build that needs the real secret would put the real secret on
every CI runner.

### Break it on purpose

In `SecurityConfig`, change `auth.anyRequest().authenticated()` to `auth.anyRequest().permitAll()`.
That is the sort of line someone adds "just to test something" and forgets.

```
[ERROR] Failures: 
[ERROR]   AuthenticationTest.noCredentialsIsChallenged:35 
expected: 401
 but was: 200
[INFO] 
[ERROR] Tests run: 13, Failures: 1, Errors: 0, Skipped: 0
```

Only **one** test caught it. With `permitAll()`, a request that *sends* a wrong password still gets
`401`, because the Basic filter checks any credentials it is given. A request that sends **nothing**
walks straight in. Without `noCredentialsIsChallenged`, the whole app would be public and the build
green. Change it back.

### Check it

```bash
./mvnw test -Dcheck=4
```

```
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 7.092 s -- in com.amigoscode.interview.security.Task4AuthenticationCheck
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Test the request with **no** credentials. It is the one attackers send.
- Interview question: "which test would have caught the `parts[1]` bug from Task 3?" Answer:
  `credentialsWithoutAColonAreRejectedNotAServerError`. Base64 of `admin` has no colon.

---

## Task 5: Replace the Hand-Rolled Check With Spring Security (15 min)

**The idea:** you already did most of this in Task 2. What is left: prove that every path is private,
and keep the promise in the comment, "Basic auth needs no session".

### Step 1: the tests first

In `AuthenticationTest`, add these after `schemeIsCaseInsensitive`, above the `get` helper:

```java
    @Test
    void anyOtherPathIsPrivateByDefault() throws Exception {
        assertThat(get("/anything", null).statusCode()).isEqualTo(401);
    }

    @Test
    void noSessionCookieIsIssued() throws Exception {
        HttpResponse<String> response = get("/", basic("admin:test-password"));

        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    // Without STATELESS, Spring Security saves every rejected request in a new HTTP session, so
    // anyone can make the server hold one session per request without knowing a password.
    @Test
    void noSessionIsCreatedForARejectedRequest() throws Exception {
        assertThat(get("/", null).headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(get("/", basic("admin:wrong")).headers().firstValue("Set-Cookie")).isEmpty();
    }
```

The original app answered `GET /anything` with a `404` and never asked for credentials: the check
lived in one controller method. Now the rule lives in the filter chain and covers every path.

### Run it: one should fail

```bash
./mvnw test
```

```
[ERROR] Failures: 
[ERROR]   AuthenticationTest.noSessionIsCreatedForARejectedRequest:91 
Expecting an empty Optional but was containing value: "JSESSIONID=704FF3FE6DCBC0F038448DD2B80FF106; Path=/; HttpOnly"
[INFO] 
[ERROR] Tests run: 16, Failures: 1, Errors: 0, Skipped: 0
```

You saw this cookie with `curl -i` in Task 2. When a request is rejected, Spring Security saves it in
an HTTP session, so that it can send the user back to the page after a login form. This app has no
login form. Every request without a password creates a session on the server, and anyone can send a
million of them.

`noSessionCookieIsIssued` passes either way: a *successful* Basic login does not create a session.
Only testing the `401` shows the problem.

### Step 2: the fix

In `SecurityConfig.java`, below the `HttpSecurity` import, add:

```java
import org.springframework.security.config.http.SessionCreationPolicy;
```

and one line in the filter chain, after `.httpBasic(withDefaults())`:

```java
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
```

`STATELESS` tells Spring Security never to create a session, and never to use one. Each request
carries its credentials, which is what Basic auth does anyway.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 10.88 s -- in com.amigoscode.interview.security.NonAsciiPasswordTest
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.969 s -- in com.amigoscode.interview.security.StartupValidationTest
[INFO] Tests run: 10, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.428 s -- in com.amigoscode.interview.security.AuthenticationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.312 s -- in com.amigoscode.interview.SecretStorageApplicationTests
[INFO] Tests run: 16, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### The questions in this task, answered

**"How would you allow an unauthenticated `/actuator/health`?"** In the security configuration, one
line before `anyRequest()`:
`auth.requestMatchers("/actuator/health").permitAll().anyRequest().authenticated()`. It belongs there,
and not on the endpoint, so that the whole access policy is in one file. Anything not listed stays
private.

**"What does `DaoAuthenticationProvider` do for an unknown username?"** It still runs a bcrypt
comparison, against a dummy hash. A wrong username and a wrong password then take about the same
time, so an attacker cannot use the response time to learn which usernames exist. The original
`"admin".equals(parts[0]) && ...` stopped early for a wrong username, and `String.equals` is not
constant-time either.

### Check it

```bash
./mvnw test -Dcheck=5
```

```
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 5.255 s -- in com.amigoscode.interview.security.Task5SpringSecurityCheck
[INFO] Tests run: 3, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

### What to take away

- Deny by default: a new endpoint is private until someone permits it on purpose.
- The controller contains no authentication code at all.
- Test the rejected path. That is where the session was hiding.

---

## Task 6: Store a Hash, Not the Password (15 min)

**The idea:** you already store a hash. This task explains why, and makes a wrong value fail loudly.

### Why a hash

The environment is not as private as it feels. A variable shows up in `docker inspect`, in
`/proc/<pid>/environ`, in crash dumps, in a CI log that prints `env`, and in Actuator's `/env` if
that is ever exposed. If the variable holds the password, any of those leaks gives a working login.
If it holds a bcrypt hash, the attacker gets a slow, salted hash to crack offline.

Bcrypt is **hashing**, not encryption. There is no key and no way back. Do not say "encrypted" in the
presentation: interviewers notice.

The name says what the variable holds: `ADMIN_PASSWORD_HASH`. Nobody will paste a password into a
variable with `_HASH` in its name. Well, almost nobody. See below.

### Step 1: see what goes wrong today

Start the app with the password in the hash variable, a very likely mistake:

```bash
export ADMIN_PASSWORD_HASH='SuperSecretPassword123!'
./mvnw spring-boot:run
```

It starts. Then:

```bash
curl -s -o /dev/null -w '%{http_code}\n' -u 'admin:SuperSecretPassword123!' http://localhost:8080
```

```
401
```

And in the server log:

```
2026-12-10T19:40:33.202Z  WARN 27284 --- [secret-storage] [o-auto-1-exec-1] o.s.s.c.bcrypt.BCryptPasswordEncoder     : Encoded password does not look like BCrypt
```

The app started and rejects every login, with one warning in the log. That is the slow, quiet kind of
failure.

The shell can cause the same thing. A bcrypt hash is full of `$`. Put a real hash in `.env` and load
it with `source`:

```bash
cat .env
source .env
echo "$ADMIN_PASSWORD_HASH"
```

```
ADMIN_PASSWORD_HASH=$2y$12$WTpCBGtihdcV3xhHSbMhDutkEF7PPwhsomAJr6klvKiTSF/Q9KRPK
y2/Q9KRPK
```

That is bash. `$2`, `$1` and `$WTpCBGtihd...` are read as variables, and none of them is set. In zsh,
the macOS default, you get `y/Q9KRPK`. This is why the README says to `export` the value in
**single quotes** and never `source .env`. `docker run --env-file` does no expansion, so it gets the
hash as written. `docker compose` does expand `$`, so there you write every `$` as `$$`.

### Step 2: reject anything that is not a bcrypt hash

In `AdminProperties.java`, below the `NotBlank` import, add:

```java
import jakarta.validation.constraints.Pattern;
```

and the annotation, between `@NotBlank(...)` and `String passwordHash`:

```java
        @Pattern(regexp = "^$|^\\$2[aby]?\\$\\d{2}\\$[./A-Za-z0-9]{53}$",
                message = "must be a bcrypt hash, not a password: see .env.example")
```

A bcrypt hash is `$2`, an optional `a`, `b` or `y`, `$`, a two-digit cost, `$`, then 53 characters
of salt and hash. `^$|` lets an empty value through to `@NotBlank`, so a missing value still gets the
"is not set" message rather than this one.

### Step 3: tests

In `StartupValidationTest`, add after `refusesToStartWithoutAHash`:

```java
    @Test
    void refusesToStartWithAPlaintextPassword() {
        assertThatThrownBy(() -> start("--app.admin.password-hash=SuperSecretPassword123!"))
                .rootCause()
                .hasMessageContaining("must be a bcrypt hash");
    }
```

In `AuthenticationTest`, add after `wrongUsernameIsRejected`:

```java
    @Test
    void theHashItselfIsNotAPassword() throws Exception {
        assertThat(get("/", basic("admin:$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")).statusCode()).isEqualTo(401);
    }
```

The second test passes already. It is a guard: if someone ever swaps `BCryptPasswordEncoder` for
`NoOpPasswordEncoder`, the stored hash becomes the password, anyone who leaks the environment can
log in, and this test fails.

### Run it

```bash
./mvnw test
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 10.63 s -- in com.amigoscode.interview.security.NonAsciiPasswordTest
[INFO] Tests run: 4, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 2.693 s -- in com.amigoscode.interview.security.StartupValidationTest
[INFO] Tests run: 11, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 1.700 s -- in com.amigoscode.interview.security.AuthenticationTest
[INFO] Tests run: 1, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 0.157 s -- in com.amigoscode.interview.SecretStorageApplicationTests
[INFO] Tests run: 18, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

18 tests, the same as `git checkout solutions/secret-storage`. The Java code is now the reference
solution, line for line.

### Step 4: the loud failure

Try the shell-mangled value from Step 1:

```bash
export ADMIN_PASSWORD_HASH='y2/Q9KRPK'
./mvnw spring-boot:run
```

```
APPLICATION FAILED TO START
***************************

Description:

Binding to target com.amigoscode.interview.security.AdminProperties failed:

    Property: app.admin.passwordHash
    Value: "y2/Q9KRPK"
    Origin: class path resource [application.yml] - 14:20
    Reason: must be a bcrypt hash, not a password: see .env.example
```

Now try the password itself, `export ADMIN_PASSWORD_HASH='SuperSecretPassword123!'`:

```
    Property: app.admin.passwordHash
    Value: "SuperSecretPassword123!"
    Origin: class path resource [application.yml] - 14:20
    Reason: must be a bcrypt hash, not a password: see .env.example
```

Read the `Value:` line. The check that refuses a plaintext password **prints it to the log**. In
production, that log goes to a log service that many people can read. Nothing in the reference
solution hides it. It is a good thing to raise yourself in the presentation: "If someone pastes the
real password into this variable, the startup error writes it to the log. That password must then be
treated as leaked and rotated."

### Check it

```bash
./mvnw test -Dcheck=6
```

```
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0, Time elapsed: 6.747 s -- in com.amigoscode.interview.security.Task6PasswordHashCheck
[INFO] Tests run: 2, Failures: 0, Errors: 0, Skipped: 0
[INFO] BUILD SUCCESS
```

That is the last folder of checks. Tasks 7 to 12 are Docker, tooling and discussion, so they have
none. `./mvnw test -Dcheck=all` runs all 18 checks at once.

### What to take away

- Hashing, not encryption. Say it right.
- Make a wrong value fail at startup, with a message that says what is wrong.
- `$` in a hash breaks shells and compose files. Know where it is expanded and where it is not.
- Be honest about the gain: for one shared admin password, a hash in the environment helps a little.
  It does not replace a secret manager (Task 10).

---

## Task 7: Fix the Dockerfile (20 min)

**The idea:** the image should build fast, run the tests, run as a normal user, and never contain a
secret.

### Step 1: the Dockerfile

Replace the whole `Dockerfile` with:

```dockerfile
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /app
# Dependencies get their own layer, so a source change does not download them again.
COPY pom.xml .
RUN mvn -q dependency:go-offline
COPY src ./src
# Tests run here: a failing test fails the image build.
RUN mvn -q package

FROM eclipse-temurin:25-jre
RUN useradd --system --uid 10001 app
WORKDIR /app
COPY --from=build /app/target/secret-storage-interview-0.0.1-SNAPSHOT.jar app.jar
USER app
EXPOSE 8080
# No secret is baked into the image: ADMIN_PASSWORD_HASH is supplied when the container starts.
ENTRYPOINT ["java", "-jar", "app.jar"]
```

What changed, line by line:

- `maven:3.9-eclipse-temurin-25` already has Maven. No `apt-get install maven` on every build, and
  the Maven version is fixed.
- `COPY pom.xml` then `RUN mvn dependency:go-offline`, **before** `COPY src`. Docker caches each layer.
  The dependency layer is rebuilt only when `pom.xml` changes.
- `mvn package` without `-DskipTests`. The tests need no secret (Task 4), so they can run here.
- `useradd` and `USER app`: the app does not run as root. If someone breaks into the app, they are
  not root in the container.
- The jar is named exactly, instead of `*.jar`.

### Step 2: `.dockerignore`

Create `.dockerignore` in the project folder:

```
.env
.git
target/
.idea/
.vscode/
*.iml
```

The build context is everything Docker sends to the builder. `.env` holds your hash. `.git` holds the
**old password** in its history. Neither belongs in a build.

### Step 3: build it and check each criterion

```bash
docker build -t secret-storage .
```

The first build downloads the base images and the dependencies: about two minutes. Then:

```bash
docker run --rm --entrypoint id secret-storage
```

```
uid=10001(app) gid=999(app) groups=999(app)
```

Before your change the same command printed `uid=0(root) gid=0(root) groups=0(root)`.

```bash
docker history --no-trunc secret-storage | grep -iE 'ADMIN_PASSWORD|SuperSecret'
```

No output: no secret in any layer's history.

Now the README's command, followed literally:

```bash
docker run --env-file .env -p 8080:8080 secret-storage
```

```bash
curl -s -o /dev/null -w '%{http_code}\n' http://localhost:8080
curl -u admin:choose-a-password http://localhost:8080
```

```
401
Hello, welcome to the secret storage case!
```

Without `--env-file`, the old README command, the container stops at once:

```bash
docker run --rm secret-storage
```

```
    Property: app.admin.passwordHash
    Value: ""
    Origin: class path resource [application.yml] from app.jar - 14:20
    Reason: is not set: export ADMIN_PASSWORD_HASH, see .env.example
```

And if you put quotes around the hash in `.env`, `--env-file` keeps them as part of the value:

```
    Value: "'$2y$12$WTpCBGtihdcV3xhHSbMhDutkEF7PPwhsomAJr6klvKiTSF/Q9KRPK'"
    Origin: class path resource [application.yml] from app.jar - 14:20
    Reason: must be a bcrypt hash, not a password: see .env.example
```

That is why `.env.example` says "paste it unquoted". The pattern from Task 6 turns a confusing wrong
password into a clear startup error.

### Break it on purpose

Change the text in `HelloController` from `"Hello, welcome to the secret storage case!"` to
`"Hello!"` and build again:

```bash
docker build --progress=plain -t secret-storage .
```

```
#10 [build 4/6] RUN mvn -q dependency:go-offline
#10 CACHED
#11 [build 5/6] COPY src ./src
#12 [build 6/6] RUN mvn -q package
...
#12 14.70 [ERROR] com.amigoscode.interview.security.AuthenticationTest.correctCredentialsAreAccepted -- Time elapsed: 0.102 s <<< FAILURE!
#12 14.70 expected: "Hello, welcome to the secret storage case!"
#12 14.70  but was: "Hello!"
...
#12 15.08 [ERROR] Tests run: 18, Failures: 1, Errors: 0, Skipped: 0
...
ERROR: failed to build: failed to solve: process "/bin/sh -c mvn -q package" did not complete successfully: exit code: 1
```

Two criteria in one run. The dependency layer is `CACHED`: a source change did not download anything.
And a failing test failed the image build, so no broken image was produced. Change the text back.

### The questions in this task, answered

**"Why does `.git` in the build context matter for this repository?"** It holds the old password in
its history. With `COPY . .` and no `.dockerignore`, the history would be inside the build stage.

**"What does pinning the base image by digest buy, and what does it cost?"**
`FROM eclipse-temurin:25-jre@sha256:...` gives the exact same image on every build, and a
tampered tag cannot change it. The cost: you no longer get security patches automatically. You need a
tool like Dependabot or Renovate to update the digest.

---

## Task 8: Stop It Happening Again (10 min)

**The idea:** a scanner that blocks a secret before it is committed, and again in CI.

The reference solution describes this task and does not build it, so nothing here goes into the
project. Run the commands to see what a scanner catches and what it misses. With Docker, you need
nothing installed. Run these from the root of the repository.

### Step 1: scan the history with the default rules

```bash
docker run --rm -v "$PWD":/repo zricethezav/gitleaks:latest \
  git /repo --no-color -v --log-opts="HEAD -- java/secret-storage"
```

```
7:44PM INF 1 commits scanned.
7:44PM INF scanned ~51205 bytes (51.21 KB) in 553ms
7:44PM INF no leaks found
```

(This is the scan of `main` as you cloned it. If you have committed your own work, more commits are
scanned. A committed README with `curl -u admin:choose-a-password` is then flagged by the
`curl-auth-user` rule. It is a placeholder, not a secret, but a scanner cannot know that.)

gitleaks 8.30 finds **nothing**. `SuperSecretPassword123!` looks like a word, not like a key, and the
default rules look for things like AWS keys and private keys. This is exactly the interview hint: "a
password with no recognisable pattern may need a custom rule".

### Step 2: add a rule for this kind of secret

Save this as `/tmp/gitleaks.toml`, outside the project:

```toml
[extend]
useDefault = true

[[rules]]
id = "password-in-config"
description = "A password assigned in a config file"
regex = '''(?i)password\s*[:=]\s*([^\s$'"{][^\s'"]{7,})'''
path = '''\.(ya?ml|properties)$'''
```

It flags `password: <value>` in YAML and properties files, but not `${VARIABLE}` placeholders. Scan
again:

```bash
docker run --rm -v "$PWD":/repo -v /tmp/gitleaks.toml:/gitleaks.toml zricethezav/gitleaks:latest \
  git /repo --no-color -v --config /gitleaks.toml --log-opts="HEAD -- java/secret-storage"
```

```
Finding:     password: SuperSecretPassword123!
Secret:      SuperSecretPassword123!
RuleID:      password-in-config
Entropy:     3.936180
File:        java/secret-storage/src/main/resources/application.yml
Line:        10
Commit:      afd05838d740d1e6c3a0d6bcef20bdb92e5854bd
...
7:44PM WRN leaks found: 1
```

It exits with code `1`, which is what fails a CI job.

### Step 3: where it runs

- **Before a commit:** `gitleaks git --pre-commit --staged` scans only what you are about to commit.
  Run it from a git pre-commit hook, or with the `pre-commit` framework. With the rule above, staging
  a line like `db-password: Hunter2Hunter2!` gives `leaks found: 1`. With the default rules alone, it
  gives `no leaks found`.
- **In CI:** the same scan as Step 2, over the whole history, on every pull request. A local hook can
  be skipped with `git commit --no-verify`. CI cannot.
- **On the server:** GitHub secret scanning with **push protection** blocks a push that contains a
  known secret format, even if the hook was skipped.

### What to take away

A scanner is a backstop, not the fix. It missed this exact password until you wrote a rule for it.
The real protection is the Task 2 change: the code has no place to put a secret any more. And when the
CI job fails, someone has to rotate the secret, which is Task 9.

---

## Task 9: The Secret Is Already Out — Incident Response (5 min, reading)

No code. This is the model answer, in the order you would say it.

1. **Rotate first.** Change the admin password where the service runs, so the leaked value stops
   working. Until then, everything else is cosmetic.
2. **Check whether it was used.** Look at the access logs for successful logins, especially from
   unusual addresses or at unusual times. Ask how long the value was exposed (since the first commit),
   who had access to the repository, and who pulled the image.
3. **Fix the cause.** Deploy the Task 2 change, so the new password is never committed.
4. **Tell people,** in this order: the service owner and security first, then the team. Say what
   happened, what was rotated, and what they need to do (usually: nothing but pull).
5. **Decide about the history, last.** Rewriting it (`git filter-repo` or BFG) needs a force push,
   breaks every clone and every open branch, and does nothing about copies that already exist: forks,
   CI caches, old images, laptops. After rotation the old value is worthless anyway. A rewrite is
   optional cleanup, if the team agrees.

The trap is starting with step 5. It feels decisive and protects nothing.

Remediation (rotate, revoke) protects the service. Cleanup (rewrite history) only tidies up. Say both
words. Next time, rotation should be a routine operation, not an incident: that is Task 10.

---

## Task 10: Design It for Local, CI and Production (5 min, reading)

No code. A whiteboard answer.

| | Where the value lives | How the app gets it |
|---|---|---|
| **Laptop** | A gitignored `.env` from `.env.example`, with a dev-only password that is worthless if it leaks | `export` or `docker run --env-file` |
| **CI** | The CI provider's secret store (GitHub Actions secrets, GitLab CI variables) | Injected at run time and masked in logs. Never `ENV` or `--build-arg` in a Dockerfile: both end up in the image history |
| **Production** | A secret manager: Vault, AWS Secrets Manager or SSM Parameter Store, or Kubernetes Secrets fed by External Secrets | Read at startup (`spring.config.import=vault://...` or `aws-secretsmanager:...`), or mounted as a file |

**Secret zero.** The app needs to log in to the secret manager. If that needs another password in the
configuration, you have moved the problem, not solved it. Use **workload identity**: an IAM role for
the EC2 instance or ECS task, a Kubernetes service account, or OIDC from CI to the cloud. The platform
proves who the app is. No credential is stored.

**Rotation without downtime.** Accept the old and the new value for an overlap window. Move the
clients to the new value. Then remove the old one. For a password hash, the app would accept either
of two hashes for that window.

**Environment variable or mounted file?** A variable is visible in `docker inspect` and
`/proc/<pid>/environ`, and child processes inherit it. A file can have tight permissions and can be
re-read when it is rotated, without a restart. Both are fine when the platform injects them. Files are
a little safer.

**The audit trail.** The secret manager should log who read the production value and when. Very few
people should be allowed to read it at all. Developers never need the production value.

---

## Task 11: Review a Brute-Force Lockout (5 min, reading)

The code is in [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md#task-11-review-a-brute-force-lockout-5-min-no-code). The
problems, ranked by what someone would actually hit:

1. **Behind a load balancer, `getRemoteAddr()` is the load balancer.** Five wrong guesses by anyone
   lock out **everyone**. Behind an office NAT, colleagues lock each other out.
2. **The map grows forever.** Entries are removed only on success. An attacker who rotates IPs, or
   uses IPv6 addresses (there are billions), fills the memory until the app dies.
3. **Check-then-act.** Many parallel guesses all pass `isLockedOut` before any failure is recorded.
   bcrypt takes about 100 ms, so far more than five guesses get through.
4. **`count++` is not atomic.** `ConcurrentHashMap` protects the map, not the object inside it. Two
   threads can both read 3 and both write 4.
5. **The count is never reset when the lock expires.** After 15 minutes, a single mistake locks the
   user out again for another 15.
6. **State per instance.** Three replicas give an attacker three times the attempts.
7. **Trusting `X-Forwarded-For` blindly** (the usual "fix" for point 1) lets the attacker choose their
   own key, and lock out anyone they like.
8. **It is a lockout, not a rate limiter.** The name is wrong.

**What to ship instead:** rate limiting at the gateway or WAF, where the real client address is
known. Or a proven library (Bucket4j, Resilience4j) with shared state (Redis), and a bounded cache
with expiry (Caffeine) for anything kept in memory. The strongest answer asks whether it belongs in
this change at all. The brief said not to over-engineer, and brute-force protection is not a
secret-handling problem.

For points 3 and 4 in code, see the [thread-safety concept](../concepts/junior-mid/06-thread-safety/).
To build a rate limiter properly, try the [rate limiter exercise](../rate-limiter/).

---

## Task 12: Retire the Shared Admin Account (5 min, reading)

**What a shared credential costs, wherever it is stored:**

- **No attribution.** The logs say `admin` did it. Which person?
- **No individual revocation.** When one person leaves, you rotate the password for everyone.
- **Rotation hurts.** Every rotation interrupts every user, so it does not happen.

**The replacement:** per-user identity through the company's identity provider (OIDC or SSO: Okta,
Entra ID, Google Workspace). In Spring Security that is `oauth2Login()` for a web app, or a resource
server that validates tokens issued through an internal gateway. For an internal tool, an
identity-aware proxy in front of the app can remove authentication from the app entirely. The app then
has to trust the proxy, so it must check the proxy's signed header or token, and must not be reachable
around the proxy.

**Migration without locking anyone out:**

1. Add SSO next to Basic auth. Both work.
2. Move the users to SSO, and watch the logs until nobody uses `admin`.
3. Remove Basic auth, and rotate the old password one last time.

**Basic auth over plain HTTP** sends the password, base64-encoded (not encrypted), on every request.
It needs TLS whatever else changes.

**When is a shared credential right?** Machine to machine, with one owner: a service account used by
one job, stored in the secret manager and rotated automatically.

For 401 vs 403, roles and tokens in practice, see the
[authorisation and JWT concept](../concepts/junior-mid/14-authorisation-and-jwt/).

---

## The Presentation Questions, Answered

The question bank at the end of [`INTERVIEW_TASKS.md`](INTERVIEW_TASKS.md), with a short answer for
each. Say them out loud until they come without notes.

**1. Who could read that password before your change?** Everyone with the repository, everyone who
ever cloned it (git history), anyone with the jar, and anyone who can pull the image. Task 1 showed
each one.

**2. You removed it. Is it safe now?** No. It is still in the history and in every copy. It is
compromised, and it must be rotated.

**3. We followed your README and it didn't start. Why?** It should not happen: the README tells you
to create `.env` from `.env.example` and use `--env-file`. If the variable is missing, the app says
exactly that at startup. (If it did happen to you, own it: "my README was wrong, here is the fix".)

**4. We sent `Basic YWRtaW4=` and got a 500. Why?** With this solution you get a `401`: Spring
Security parses the header. In a hand-written parser, the cause is reading `parts[1]` before checking
`parts.length`. `YWRtaW4=` is `admin` with no colon, so there is no `parts[1]`.

**5. Why bcrypt? What is in that variable now?** A salted, deliberately slow hash, not the password.
If the environment leaks, the attacker gets something to crack, not a login. The variable is called
`ADMIN_PASSWORD_HASH` so nobody pastes a password into it. Its `$` signs need care in shells and
compose files. And it is hashing, not encryption.

**6. Why your own filter rather than Spring Security?** (Here: why Spring Security?) It *removed*
code. The hand-written check returned `500` on bad base64, rejected a lowercase scheme, relied on the
default charset, compared strings in non-constant time, and protected one method only. Spring
Security fixed all of that and made every new endpoint private by default.

**7. With a wrong username, does the password check still run?** In this solution, yes: Spring's
`DaoAuthenticationProvider` compares against a dummy hash for an unknown user, so the timing does
not reveal which usernames exist. The original `"admin".equals(parts[0]) && ...` stopped early.

**8. Where does this value come from in production?** A secret manager, read at startup or mounted
as a file, and reached with workload identity, so there is no secret zero.

**9. Why not `--build-arg` or `ENV` in the Dockerfile?** Both are stored in the image. `docker
history --no-trunc` shows them to anyone who can pull it.

**10. How would you rotate it without downtime?** Accept the old and the new value for an overlap
window, move the clients, then retire the old one.

**11. How do we stop the next secret being committed?** gitleaks in a pre-commit hook and in CI over
the whole history, plus GitHub push protection. With a custom rule, because the default rules missed
this password (Task 8).

**12. The brief said don't over-engineer. What would you remove?** Be honest. Spring Security stays,
because it removed code. The Dockerfile changes are extra: say they are separate from the secret fix
and could be their own pull request. Anything like a lockout should go.

**13. How did you verify it works?** 18 tests that start the real server and send real HTTP
requests, plus the startup checks, and they run in the Docker build. Plus `curl` by hand.

**14. Anything else in the repo you would change?** The Dockerfile ran as root and skipped the tests
(fixed in Task 7). Basic auth over plain HTTP needs TLS. The shared admin account should become
per-user SSO (Task 12). And the startup error prints the value of the variable (Task 6, Step 4).

---

## Write It Up

The brief asks for your reasoning in writing: in the README, a `SOLUTION.md` or the pull request
description. Use four headings: the problem, the fix, what you left out and why, and local / CI /
production. Keep it short. Write *why* for every change, not only *what*.

When yours is done, compare it with `SOLUTION.md` on the `solutions/secret-storage` branch. It ends
with a 15-minute presentation plan you can borrow.

---

## Going Further

- [Authorisation and JWT](../concepts/junior-mid/14-authorisation-and-jwt/): Spring Security beyond
  Basic auth, 401 vs 403, and what is inside a token
- [REST and error handling](../concepts/junior-mid/05-rest-and-error-handling/): why bad client input
  must be a `4xx`, never a `500`
- [Thread safety](../concepts/junior-mid/06-thread-safety/): the `count++` bug from Task 11
- [Rate limiter](../rate-limiter/): build the thing Task 11 reviews, properly
