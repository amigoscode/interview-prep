package com.amigoscode.interview.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * RFC 7617: the credentials are UTF-8. A password with non-ASCII characters only works if the
 * server decodes the header as UTF-8, whatever the platform's default charset is.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // bcrypt hash of "pässwörd", cost 4
        properties = "app.admin.password-hash=$2y$04$/CNaxD.pb40yE8OHg0a.pOkEoTUOVbQcIfgsOWpR.78ntgwie3/iu")
class NonAsciiPasswordTest {

    private final HttpClient client = HttpClient.newHttpClient();

    @LocalServerPort
    private int port;

    @Test
    void nonAsciiPasswordSentAsUtf8IsAccepted() throws Exception {
        assertThat(get(basic("admin:pässwörd", StandardCharsets.UTF_8))).isEqualTo(200);
    }

    @Test
    void theSamePasswordSentAsLatin1IsRejected() throws Exception {
        assertThat(get(basic("admin:pässwörd", StandardCharsets.ISO_8859_1))).isEqualTo(401);
    }

    private int get(String authorization) throws Exception {
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/"))
                .header("Authorization", authorization)
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString()).statusCode();
    }

    private static String basic(String credentials, Charset charset) {
        return "Basic " + Base64.getEncoder().encodeToString(credentials.getBytes(charset));
    }

}
