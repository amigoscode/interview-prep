package com.amigoscode.authz.support;

import com.amigoscode.authz.security.JwtProperties;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import com.nimbusds.jwt.SignedJWT;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Makes the tokens a real login never hands out: expired ones, unsigned ones, ones signed with the
 * wrong key, ones that were edited after signing. Good tokens come from the application's own
 * TokenService (see IntegrationTest.tokenFor).
 */
public final class Tokens {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JwtProperties properties;

    public Tokens(JwtProperties properties) {
        this.properties = properties;
    }

    /** The claims a login gives alice: valid from now for 15 minutes. Change what a test needs. */
    public JWTClaimsSet.Builder claims(String username, String merchantId, String... roles) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(properties.issuer())
                .subject(username)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofMinutes(15))))
                .claim("merchant_id", merchantId)
                .claim("roles", List.of(roles));
    }

    /** HS256 with the server's own key: the signature is valid. */
    public String sign(JWTClaimsSet.Builder claims) {
        return signWith(claims, properties.secret().getBytes(StandardCharsets.UTF_8));
    }

    /** HS256 with a key the server does not know. */
    public String signWithAnotherKey(JWTClaimsSet.Builder claims) {
        return signWith(claims, "another-key-that-the-server-has-never-seen".getBytes(StandardCharsets.UTF_8));
    }

    /** {"alg":"none"}: no signature at all. "header.payload." with nothing after the last dot. */
    public String unsigned(JWTClaimsSet.Builder claims) {
        return new PlainJWT(claims.build()).serialize();
    }

    /** Changes one claim in the payload and keeps the old signature, like an attacker would. */
    public static String withClaimChanged(String token, String claim, String value) {
        String[] parts = token.split("\\.");
        ObjectNode payload = (ObjectNode) JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        payload.put(claim, value);
        String edited = Base64.getUrlEncoder().withoutPadding()
                .encodeToString(JSON.writeValueAsBytes(payload));
        return parts[0] + "." + edited + "." + parts[2];
    }

    private static String signWith(JWTClaimsSet.Builder claims, byte[] key) {
        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(),
                    claims.build());
            jwt.sign(new MACSigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
