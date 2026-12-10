package com.amigoscode.interview.security;

import static com.amigoscode.interview.security.CheckHttp.basic;
import static com.amigoscode.interview.security.CheckHttp.get;
import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * Task 3: Fix the Header Parsing Bugs. Run with: ./mvnw test -Dcheck=3
 *
 * RFC 7617: the credentials are UTF-8. A password with non-ASCII characters only works if the
 * server decodes the header as UTF-8, whatever the platform's default charset is.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "pässwörd", cost 4
        properties = "app.admin.password-hash=$2y$04$/CNaxD.pb40yE8OHg0a.pOkEoTUOVbQcIfgsOWpR.78ntgwie3/iu")
class Task3NonAsciiPasswordCheck {

    @LocalServerPort
    private int port;

    @Test
    void nonAsciiPasswordSentAsUtf8IsAccepted() throws Exception {
        assertThat(get(port, "/", basic("admin:pässwörd", StandardCharsets.UTF_8)).statusCode()).isEqualTo(200);
    }

    @Test
    void theSamePasswordSentAsLatin1IsRejected() throws Exception {
        assertThat(get(port, "/", basic("admin:pässwörd", StandardCharsets.ISO_8859_1)).statusCode()).isEqualTo(401);
    }

}
