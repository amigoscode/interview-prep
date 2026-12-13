package com.amigoscode.authz;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.amigoscode.authz.support.Api.Response;
import com.amigoscode.authz.support.IntegrationTest;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import tools.jackson.databind.JsonNode;

/** Function-level authorisation: "may you call this endpoint at all?". /admin is for ROLE_ADMIN only. */
@Tag("task5")
class AdminRoleIT extends IntegrationTest {

    @Autowired
    private WebApplicationContext context;

    @Test
    @DisplayName("Roles: bob (roles USER) calls GET /admin/invoices: 403 Forbidden, he is known but not allowed")
    void userIsForbidden() {
        Response response = api.get("/admin/invoices", tokenFor("bob"));

        assertThat(response.status()).as("status").isEqualTo(403);
        assertThat(response.body()).as("body").doesNotContain("A-1001");
    }

    @Test
    @DisplayName("Roles: admin (roles USER, ADMIN) calls GET /admin/invoices: 200 with the invoices of every merchant")
    void adminSeesEveryMerchant() {
        Response response = api.get("/admin/invoices", tokenFor("admin"));

        assertThat(response.status()).as("status").isEqualTo(200);
        Set<String> merchants = new HashSet<>();
        for (JsonNode invoice : response.json()) {
            merchants.add(invoice.path("merchantId").asString());
        }
        assertThat(merchants).as("merchants in the admin list").containsExactlyInAnyOrder("merchant-a", "merchant-b");
    }

    @Test
    @DisplayName("Roles: GET /admin/invoices without a token is a 401, not a 403: nobody is signed in yet")
    void noTokenIsUnauthorizedNotForbidden() {
        assertThat(api.get("/admin/invoices", null).status()).as("status").isEqualTo(401);
    }

    @Test
    @DisplayName("Roles: MockMvc with spring-security-test's jwt(), no real token: a caller with only ROLE_USER gets 403")
    void mockMvcJwtWithOnlyRoleUserIsForbidden() throws Exception {
        MockMvc mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();

        // jwt() puts a ready-made authentication in place: the JwtDecoder never runs, so this kind
        // of test cannot catch a decoder that accepts expired tokens (Task 6). It does test the rule.
        mvc.perform(get("/admin/invoices").with(jwt()
                        .jwt(token -> token.subject("bob").claim("merchant_id", "merchant-b").claim("roles", List.of("USER")))
                        .authorities(new SimpleGrantedAuthority("ROLE_USER"))))
                .andExpect(status().isForbidden());
    }
}
