package com.amigoscode.protection.quotes.web;

import com.amigoscode.protection.quotes.FakeUnderwritingEngine;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** The whole app over HTTP, with the fake engine in place of the real one. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ApiTestBase.FakeEngineConfig.class)
abstract class ApiTestBase {

    static final String APPLICATION = """
            {
              "applicant": {"name": "Sam Taylor", "dateOfBirth": "1990-03-15", "smoker": false,
                            "heightCm": 178, "weightKg": 76},
              "cover": {"type": "LIFE", "sumAssured": 250000, "termYears": 25},
              "disclosures": []
            }
            """;

    @TestConfiguration
    static class FakeEngineConfig {
        @Bean
        @Primary
        FakeUnderwritingEngine fakeUnderwritingEngine() {
            return new FakeUnderwritingEngine();
        }
    }

    @Autowired
    TestRestTemplate http;

    @Autowired
    FakeUnderwritingEngine engine;

    @BeforeEach
    void clearTheAgesAsked() {
        engine.agesAsked.clear();
    }

    ResponseEntity<String> post(String path, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        return http.postForEntity(path, new HttpEntity<>(body, headers), String.class);
    }
}
