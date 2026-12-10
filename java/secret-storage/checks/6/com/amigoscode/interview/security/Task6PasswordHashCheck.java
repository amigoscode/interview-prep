package com.amigoscode.interview.security;

import static com.amigoscode.interview.security.CheckHttp.basic;
import static com.amigoscode.interview.security.CheckHttp.get;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

import com.amigoscode.interview.SecretStorageApplication;

/**
 * Task 6: Store a Hash, Not the Password. Run with: ./mvnw test -Dcheck=6
 *
 * A password in the hash variable stops startup, and the stored hash does not work as a password.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "test-password", cost 4 to keep the checks fast
        properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
class Task6PasswordHashCheck {

    @LocalServerPort
    private int port;

    @Test
    void refusesToStartWithAPlaintextPassword() {
        assertThatThrownBy(() -> new SpringApplicationBuilder(SecretStorageApplication.class)
                .run("--app.admin.password-hash=SuperSecretPassword123!", "--server.port=0")
                .close())
                .rootCause()
                .hasMessageContaining("must be a bcrypt hash");
    }

    // Fails if the hash is ever compared as plain text (NoOpPasswordEncoder): then anyone who
    // leaks the environment can log in.
    @Test
    void theHashItselfIsNotAPassword() throws Exception {
        assertThat(get(port, "/", basic("admin:$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")).statusCode()).isEqualTo(401);
    }

}
