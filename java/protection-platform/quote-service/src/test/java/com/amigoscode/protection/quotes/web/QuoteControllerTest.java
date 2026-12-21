package com.amigoscode.protection.quotes.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class QuoteControllerTest {

    @Autowired
    TestRestTemplate http;

    @Test
    @Disabled("needs the rules engine running on localhost:8090")
    void quotesEveryInsurer() {
        String body = """
                {
                  "applicant": {"name": "Sam Taylor", "dateOfBirth": "1990-03-15", "smoker": false,
                                "heightCm": 178, "weightKg": 76},
                  "cover": {"type": "LIFE", "sumAssured": 250000, "termYears": 25},
                  "disclosures": []
                }
                """;
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> response = http.postForEntity("/quotes", new HttpEntity<>(body, headers), String.class);

        assertThat(response.getStatusCode().is2xxSuccessful()).isTrue();
    }
}
