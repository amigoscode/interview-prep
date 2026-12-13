package com.amigoscode.authz.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;

/**
 * Issues the tokens that POST /login hands out. In a real system this is the identity provider's
 * job (Keycloak, Auth0, Cognito, Entra ID...), and it signs with a private key that this
 * application never sees. Here it lives in the same application so the project needs nothing else.
 */
@Service
public class TokenService {

    public record IssuedToken(String value, Instant expiresAt) {
    }

    private final JwtEncoder encoder;
    private final JwtProperties properties;
    private final Clock clock;

    public TokenService(JwtProperties properties, Clock clock) {
        // One secret key, no key id. (An identity provider has several keys and puts a "kid" header
        // in every token, so the checker knows which public key to use. That is how keys rotate.)
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(properties.key()));
        this.properties = properties;
        this.clock = clock;
    }

    /** Who you are (sub), which merchant you work for (merchant_id), what you may do (roles). Nothing secret. */
    public IssuedToken issue(String username, String merchantId, List<String> roles) {
        Instant now = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        Instant expiresAt = now.plus(properties.timeToLive());
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(properties.issuer())
                .subject(username)
                .issuedAt(now)
                .expiresAt(expiresAt)
                .claim("merchant_id", merchantId)
                .claim("roles", roles)
                .build();
        JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).type("JWT").build();
        String token = encoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
        return new IssuedToken(token, expiresAt);
    }
}
