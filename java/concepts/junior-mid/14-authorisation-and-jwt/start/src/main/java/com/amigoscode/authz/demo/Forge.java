package com.amigoscode.authz.demo;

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
 * Makes the tokens a real login never hands out, the way an attacker (or a buggy client) would:
 * edited after signing, unsigned, signed with another key, expired, missing a claim. Plain Java
 * and the Nimbus library that Spring Security already uses: no other tool needed.
 */
final class Forge {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final JwtProperties properties;

    Forge(JwtProperties properties) {
        this.properties = properties;
    }

    /** The claims a login gives this user, valid from now for 15 minutes. */
    JWTClaimsSet.Builder claims(String username, String merchantId, List<String> roles) {
        Instant now = Instant.now();
        return new JWTClaimsSet.Builder()
                .issuer(properties.issuer())
                .subject(username)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plus(Duration.ofMinutes(15))))
                .claim("merchant_id", merchantId)
                .claim("roles", roles);
    }

    /** The same claims, but it expired an hour ago. Signed with the real key. */
    String expired(String username, String merchantId, List<String> roles) {
        Instant anHourAgo = Instant.now().minus(Duration.ofHours(1));
        return sign(claims(username, merchantId, roles)
                .issueTime(Date.from(anHourAgo.minus(Duration.ofMinutes(15))))
                .expirationTime(Date.from(anHourAgo)));
    }

    /** HS256 with the server's real key. */
    String sign(JWTClaimsSet.Builder claims) {
        return signWith(claims, properties.secret().getBytes(StandardCharsets.UTF_8));
    }

    /** HS256 with a key the server has never seen. */
    String signWithAnotherKey(JWTClaimsSet.Builder claims) {
        return signWith(claims, "an-attackers-own-key-the-server-never-saw".getBytes(StandardCharsets.UTF_8));
    }

    /** {"alg":"none"}: header.payload. with an empty signature. */
    String unsigned(JWTClaimsSet.Builder claims) {
        return new PlainJWT(claims.build()).serialize();
    }

    /** Changes one claim in the payload of a real token and keeps its old signature. */
    static String withClaimChanged(String token, String claim, String value) {
        String[] parts = token.split("\\.", -1);
        ObjectNode payload = (ObjectNode) JSON.readTree(Base64.getUrlDecoder().decode(parts[1]));
        payload.put(claim, value);
        String edited = Base64.getUrlEncoder().withoutPadding().encodeToString(JSON.writeValueAsBytes(payload));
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
