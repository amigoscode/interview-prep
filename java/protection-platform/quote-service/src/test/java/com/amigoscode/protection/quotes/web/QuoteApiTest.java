package com.amigoscode.protection.quotes.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Only the HTTP shape. The rules themselves are tested in the domain tests. */
class QuoteApiTest extends ApiTestBase {

    @Test
    void returnsTheComparisonAsJson() {
        ResponseEntity<String> response = post("/quotes", APPLICATION);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<String> insurers = JsonPath.read(response.getBody(), "$.quotes[*].insurerName");
        assertThat(insurers).containsExactlyInAnyOrder("Northwind Life", "Harbour Mutual", "Beacon Assurance", "Summit Protect");
        Double premium = JsonPath.read(response.getBody(), "$.quotes[0].monthlyPremium");
        assertThat(premium).isEqualTo(10.00);
        Boolean needsEvidence = JsonPath.read(response.getBody(), "$.quotes[0].needsMedicalEvidence");
        assertThat(needsEvidence).isFalse();
        List<?> noQuote = JsonPath.read(response.getBody(), "$.noQuote");
        assertThat(noQuote).isEmpty();
    }
}
