package com.amigoscode.interview.security;

import static com.amigoscode.interview.security.CheckHttp.basic;
import static com.amigoscode.interview.security.CheckHttp.get;
import static org.assertj.core.api.Assertions.assertThat;

import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Task 4: Prove It With Tests. Run with: ./mvnw test -Dcheck=4
 *
 * The test credential is supplied here and is worthless: the build needs no real secret.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "test-password", cost 4 to keep the checks fast
        properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
class Task4AuthenticationCheck {

    @LocalServerPort
    private int port;

    @Test
    void noCredentialsIsChallenged() throws Exception {
        HttpResponse<String> response = get(port, "/", null);

        assertThat(response.statusCode()).isEqualTo(401);
        assertThat(response.headers().firstValue("WWW-Authenticate")).hasValueSatisfying(
                value -> assertThat(value).startsWith("Basic"));
    }

    @Test
    void correctCredentialsAreAccepted() throws Exception {
        HttpResponse<String> response = get(port, "/", basic("admin:test-password"));

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("Hello, welcome to the secret storage case!");
    }

    @Test
    void wrongPasswordIsRejected() throws Exception {
        assertThat(get(port, "/", basic("admin:wrong")).statusCode()).isEqualTo(401);
    }

    @Test
    void wrongUsernameIsRejected() throws Exception {
        assertThat(get(port, "/", basic("root:test-password")).statusCode()).isEqualTo(401);
    }

}
