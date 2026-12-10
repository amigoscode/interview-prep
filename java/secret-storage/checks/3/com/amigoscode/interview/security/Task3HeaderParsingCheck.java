package com.amigoscode.interview.security;

import static com.amigoscode.interview.security.CheckHttp.basic;
import static com.amigoscode.interview.security.CheckHttp.encode;
import static com.amigoscode.interview.security.CheckHttp.get;
import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Task 3: Fix the Header Parsing Bugs. Run with: ./mvnw test -Dcheck=3
 *
 * A malformed header is a 401, never a 500, and the scheme is case-insensitive.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "test-password", cost 4 to keep the checks fast
        properties = "app.admin.password-hash=$2y$04$/al83hyGe4DISaEbpHhB2OTwN8xbo9Fv0qi6Ax.TY0USM88VKiwzy")
class Task3HeaderParsingCheck {

    @LocalServerPort
    private int port;

    @Test
    void malformedBase64IsRejectedNotAServerError() throws Exception {
        assertThat(get(port, "/", "Basic %%%%").statusCode()).isEqualTo(401);
    }

    @Test
    void credentialsWithoutAColonAreRejectedNotAServerError() throws Exception {
        assertThat(get(port, "/", basic("admin")).statusCode()).isEqualTo(401);
    }

    @Test
    void schemeIsCaseInsensitive() throws Exception {
        String lowercase = "basic " + encode("admin:test-password");

        assertThat(get(port, "/", lowercase).statusCode()).isEqualTo(200);
    }

}
