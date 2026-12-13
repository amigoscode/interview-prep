package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.authz.security.SecurityConfig;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;

/** Unit test: no Spring context. What authorities does a checked token turn into? */
@Tag("task5")
class RolesConverterTest {

    @Test
    @DisplayName("Roles: a token with \"roles\": [\"USER\",\"ADMIN\"] becomes the authorities ROLE_USER and ROLE_ADMIN")
    void rolesClaimBecomesRoleAuthorities() {
        Jwt jwt = Jwt.withTokenValue("token")
                .header("alg", "HS256")
                .subject("admin")
                .claim("merchant_id", "platform")
                .claim("roles", List.of("USER", "ADMIN"))
                .build();

        List<String> authorities = new SecurityConfig().jwtAuthenticationConverter().convert(jwt).getAuthorities()
                .stream().map(GrantedAuthority::getAuthority).toList();

        assertThat(authorities).as("authorities").contains("ROLE_USER", "ROLE_ADMIN");
    }
}
