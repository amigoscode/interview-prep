package com.amigoscode.authz.security;

import org.springframework.security.oauth2.jwt.Jwt;

/**
 * Who is calling, taken from the token that Spring Security has already checked. The signature
 * guarantees that nobody changed these values after login, which is why the merchant id must come
 * from here and from nowhere else: not from the URL, not from a query parameter, not from the body.
 */
public record Caller(String username, String merchantId) {

    public static Caller of(Jwt jwt) {
        return new Caller(jwt.getSubject(), jwt.getClaimAsString("merchant_id"));
    }
}
