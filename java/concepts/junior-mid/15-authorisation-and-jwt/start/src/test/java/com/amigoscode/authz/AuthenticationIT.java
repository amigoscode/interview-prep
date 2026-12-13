package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.authz.support.Api.Response;
import com.amigoscode.authz.support.IntegrationTest;
import com.amigoscode.authz.support.Tokens;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Authentication: "who are you?". These pass from the start. That is the point of Task 1: every
 * request without a trustworthy token is already refused, and the API is still leaking data.
 */
@Tag("task1")
class AuthenticationIT extends IntegrationTest {

    @Test
    @DisplayName("Authentication: no token is a 401 with a WWW-Authenticate: Bearer header")
    void noTokenIsUnauthorized() {
        Response response = api.get("/invoices", null);

        assertThat(response.status()).as("status").isEqualTo(401);
        assertThat(response.wwwAuthenticate()).as("WWW-Authenticate").startsWith("Bearer");
    }

    @Test
    @DisplayName("Authentication: the right password returns a token that works, a wrong password is a 401 with no token")
    void loginGivesATokenOnlyForTheRightPassword() {
        Response wrong = api.post("/login", null, "{\"username\":\"alice\",\"password\":\"guess\"}");
        Response right = api.post("/login", null, "{\"username\":\"alice\",\"password\":\"password\"}");

        assertThat(wrong.status()).as("status for a wrong password").isEqualTo(401);
        assertThat(wrong.json().has("token")).as("a token for a wrong password").isFalse();
        assertThat(right.status()).as("status for the right password").isEqualTo(200);
        String token = right.json().path("token").asString();
        assertThat(api.get("/invoices", token).status()).as("GET /invoices with that token").isEqualTo(200);
    }

    @Test
    @DisplayName("Authentication: a token that is not a JWT at all is a 401 invalid_token")
    void garbageIsUnauthorized() {
        Response response = api.get("/invoices", "this-is-not-a-jwt");

        assertThat(response.status()).as("status").isEqualTo(401);
        assertThat(response.wwwAuthenticate()).as("WWW-Authenticate").contains("error=\"invalid_token\"");
    }

    @Test
    @DisplayName("Authentication: a token signed with a different key is a 401")
    void wrongKeyIsUnauthorized() {
        String token = tokens.signWithAnotherKey(tokens.claims("alice", "merchant-a", "USER"));

        assertThat(api.get("/invoices", token).status()).as("status").isEqualTo(401);
    }

    @Test
    @DisplayName("Authentication: a token with alg none (no signature at all) is a 401")
    void algNoneIsUnauthorized() {
        String token = tokens.unsigned(tokens.claims("alice", "merchant-a", "USER", "ADMIN"));

        Response response = api.get("/invoices", token);

        assertThat(token).as("an alg none token ends with an empty signature").endsWith(".");
        assertThat(response.status()).as("status").isEqualTo(401);
    }

    @Test
    @DisplayName("Authentication: alice's real token with merchant_id edited to merchant-b afterwards is a 401, the signature no longer matches")
    void editedTokenIsUnauthorized() {
        String edited = Tokens.withClaimChanged(tokenFor("alice"), "merchant_id", "merchant-b");

        Response response = api.get("/invoices", edited);

        assertThat(response.status()).as("status").isEqualTo(401);
        assertThat(response.body()).as("body").doesNotContain("B-200");
    }
}
