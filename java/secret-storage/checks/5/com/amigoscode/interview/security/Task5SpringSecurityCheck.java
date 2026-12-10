package com.amigoscode.interview.security;

import static com.amigoscode.interview.security.CheckHttp.basic;
import static com.amigoscode.interview.security.CheckHttp.get;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Task 5: Replace the Hand-Rolled Check With Spring Security. Run with: ./mvnw test -Dcheck=5
 *
 * Every path is private by default, and no session is created, not even for a rejected request.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "test-password", cost 4 to keep the checks fast
        properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
class Task5SpringSecurityCheck {

    @LocalServerPort
    private int port;

    @Test
    void anyOtherPathIsPrivateByDefault() throws Exception {
        assertThat(get(port, "/anything", null).statusCode()).isEqualTo(401);
    }

    @Test
    void noSessionCookieIsIssued() throws Exception {
        HttpResponse<String> response = get(port, "/", basic("admin:test-password"));

        assertThat(response.headers().firstValue("Set-Cookie")).isEmpty();
    }

    // Without STATELESS, Spring Security saves every rejected request in a new HTTP session, so
    // anyone can make the server hold one session per request without knowing a password.
    @Test
    void noSessionIsCreatedForARejectedRequest() throws Exception {
        assertThat(get(port, "/", null).headers().firstValue("Set-Cookie")).isEmpty();
        assertThat(get(port, "/", basic("admin:wrong")).headers().firstValue("Set-Cookie")).isEmpty();
    }

}
