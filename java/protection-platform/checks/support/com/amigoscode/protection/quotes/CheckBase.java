package com.amigoscode.protection.quotes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Starts the whole quote-service on a random port, pointed at {@link StubRulesEngine}, and talks
 * to it over HTTP only. The checks do not care how the code inside is organised.
 *
 * <p>The panel is the one in application.yml: northwind, harbour, beacon, summit.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
abstract class CheckBase {

    static final StubRulesEngine ENGINE = StubRulesEngine.instance();
    static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    TestRestTemplate http;

    @DynamicPropertySource
    static void pointAtTheStubEngine(DynamicPropertyRegistry registry) {
        registry.add("rules-engine.base-url", ENGINE::baseUrl);
    }

    @BeforeEach
    void resetTheEngine() {
        ENGINE.reset();
    }

    static String application(LocalDate dateOfBirth, String... disclosures) {
        StringBuilder list = new StringBuilder();
        for (String disclosure : disclosures) {
            list.append(list.isEmpty() ? "" : ",").append('"').append(disclosure).append('"');
        }
        return """
                {
                  "applicant": {"name": "Sam Taylor", "dateOfBirth": "%s", "smoker": false,
                                "heightCm": 178, "weightKg": 76},
                  "cover": {"type": "LIFE", "sumAssured": 250000, "termYears": 25},
                  "disclosures": [%s]
                }
                """.formatted(dateOfBirth, list);
    }

    static String anApplication() {
        return application(LocalDate.of(1990, 3, 15));
    }

    ResponseEntity<String> post(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }

    static JsonNode json(ResponseEntity<String> response) {
        try {
            return JSON.readTree(response.getBody());
        } catch (Exception e) {
            throw new AssertionError("not JSON: " + response.getBody(), e);
        }
    }
}
