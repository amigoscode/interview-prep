package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.authz.support.Api.Response;
import com.amigoscode.authz.support.IntegrationTest;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Every token here has a perfectly valid signature. What is wrong with it is inside. Nothing in
 * these tests waits for a token to expire: the times are simply written in the past or the future.
 */
@Tag("task6")
class TokenValidationIT extends IntegrationTest {

    @Test
    @DisplayName("Validation: a token that expired an hour ago is a 401 invalid_token, 'Jwt expired at ...'")
    void expiredTokenIsUnauthorized() {
        Instant anHourAgo = Instant.now().minus(Duration.ofHours(1));
        String token = tokens.sign(tokens.claims("alice", "merchant-a", "USER")
                .issueTime(Date.from(anHourAgo.minus(Duration.ofMinutes(15))))
                .expirationTime(Date.from(anHourAgo)));

        Response response = api.get("/invoices", token);

        assertThat(response.status()).as("status").isEqualTo(401);
        assertThat(response.wwwAuthenticate()).as("WWW-Authenticate").contains("Jwt expired at");
    }

    @Test
    @DisplayName("Validation: a token that is not valid yet (nbf one hour from now) is a 401")
    void notYetValidTokenIsUnauthorized() {
        String token = tokens.sign(tokens.claims("alice", "merchant-a", "USER")
                .notBeforeTime(Date.from(Instant.now().plus(Duration.ofHours(1))))
                .expirationTime(Date.from(Instant.now().plus(Duration.ofHours(2)))));

        assertThat(api.get("/invoices", token).status()).as("status").isEqualTo(401);
    }

    @Test
    @DisplayName("Validation: a token without merchant_id is a 401, not a 200 with an empty list")
    void tokenWithoutMerchantIsUnauthorized() {
        String token = tokens.sign(tokens.claims("alice", null, "USER"));

        assertThat(api.get("/invoices", token).status()).as("status").isEqualTo(401);
    }

    @Test
    @DisplayName("Validation: a token without sub (nobody) is a 401")
    void tokenWithoutSubjectIsUnauthorized() {
        String token = tokens.sign(tokens.claims(null, "merchant-a", "USER"));

        assertThat(api.get("/invoices", token).status()).as("status").isEqualTo(401);
    }

    @Test
    @DisplayName("Validation: a token from another issuer is a 401, even though it is signed with our key")
    void otherIssuerIsUnauthorized() {
        String token = tokens.sign(tokens.claims("alice", "merchant-a", "USER").issuer("https://someone-else.example.com"));

        Response response = api.get("/invoices", token);

        assertThat(response.status()).as("status").isEqualTo(401);
        assertThat(response.wwwAuthenticate()).as("WWW-Authenticate").contains("iss");
    }
}
