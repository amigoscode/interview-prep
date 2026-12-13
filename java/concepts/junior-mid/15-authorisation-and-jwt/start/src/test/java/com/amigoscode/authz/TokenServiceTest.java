package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.amigoscode.authz.security.JwtProperties;
import com.amigoscode.authz.security.TokenService;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Unit tests: no Spring, no database, a fixed clock. They pin down what a token from POST /login
 * looks like. They pass from the start and must keep passing.
 */
@Tag("baseline")
class TokenServiceTest {

    private static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");
    private static final JwtProperties PROPERTIES = new JwtProperties(
            "dev-only-not-a-secret-just-for-this-unit-test", "https://login.example.com", Duration.ofMinutes(15));
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final TokenService tokens = new TokenService(PROPERTIES, Clock.fixed(NOW, ZoneOffset.UTC));

    @Test
    @DisplayName("Tokens: a login token is signed with HS256 and carries iss, sub, merchant_id, roles, iat and exp 15 minutes after iat")
    void loginTokenHasTheExpectedHeaderAndClaims() {
        String token = tokens.issue("alice", "merchant-a", List.of("USER")).value();

        JsonNode header = part(token, 0);
        JsonNode claims = part(token, 1);

        assertThat(header.path("alg").asString()).as("alg").isEqualTo("HS256");
        assertThat(header.path("typ").asString()).as("typ").isEqualTo("JWT");
        assertThat(claims.path("iss").asString()).as("iss").isEqualTo("https://login.example.com");
        assertThat(claims.path("sub").asString()).as("sub").isEqualTo("alice");
        assertThat(claims.path("merchant_id").asString()).as("merchant_id").isEqualTo("merchant-a");
        assertThat(claims.path("roles").get(0).asString()).as("roles").isEqualTo("USER");
        assertThat(claims.path("iat").asLong()).as("iat").isEqualTo(NOW.getEpochSecond());
        assertThat(claims.path("exp").asLong()).as("exp").isEqualTo(NOW.plus(Duration.ofMinutes(15)).getEpochSecond());
    }

    @Test
    @DisplayName("Tokens: anyone can read the claims without the key (signed, not encrypted), so a token holds no password and no personal data")
    void claimsAreReadableByAnyoneSoTheyHoldNothingSecret() {
        String token = tokens.issue("alice", "merchant-a", List.of("USER")).value();

        // Plain Base64, no key: this is all an attacker needs to read a token.
        String payload = new String(Base64.getUrlDecoder().decode(token.split("\\.")[1]));

        assertThat(payload).contains("\"merchant_id\":\"merchant-a\"");
        assertThat(part(token, 1).propertyNames())
                .as("the only claims in a login token")
                .containsExactlyInAnyOrder("iss", "sub", "iat", "exp", "merchant_id", "roles");
    }

    @Test
    @DisplayName("Tokens: the signing key must be at least 32 bytes, because HS256 needs a 256-bit key")
    void shortKeysAreRefused() {
        assertThatThrownBy(() -> new JwtProperties("too-short", "https://login.example.com", Duration.ofMinutes(15)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("at least 32 bytes");
    }

    private static JsonNode part(String token, int index) {
        return JSON.readTree(Base64.getUrlDecoder().decode(token.split("\\.")[index]));
    }
}
