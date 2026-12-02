package com.amigoscode.authz.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** authz.jwt.* from application.properties. */
@ConfigurationProperties("authz.jwt")
public record JwtProperties(String secret, String issuer, Duration timeToLive) {

    public JwtProperties {
        if (secret == null || secret.getBytes(StandardCharsets.UTF_8).length < 32) {
            throw new IllegalArgumentException("authz.jwt.secret (or JWT_SECRET) must be at least 32 bytes for HS256");
        }
    }

    /** The HMAC-SHA256 key. With HS256 the same key signs and checks, so whoever can check can also sign. */
    public SecretKey key() {
        return new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    /** Never print the secret, not even by accident in a log line. */
    @Override
    public String toString() {
        return "JwtProperties[secret=(hidden), issuer=" + issuer + ", timeToLive=" + timeToLive + "]";
    }
}
