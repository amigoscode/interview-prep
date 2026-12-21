package com.amigoscode.protection.quotes.web;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class ApplicationApiTest extends ApiTestBase {

    private String save() {
        ResponseEntity<String> response = post("/applications", APPLICATION);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = JsonPath.read(response.getBody(), "$.id");
        assertThat(response.getHeaders().getLocation()).hasPath("/applications/" + id);
        return id;
    }

    @Test
    void aSavedApplicationCanBeReadBackWithoutAskingTheInsurers() {
        String id = save();

        ResponseEntity<String> response = http.getForEntity("/applications/" + id, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        String name = JsonPath.read(response.getBody(), "$.applicant.name");
        assertThat(name).isEqualTo("Sam Taylor");
        assertThat(engine.agesAsked).isEmpty();
    }

    @Test
    void aSavedApplicationCanBeQuotedLater() {
        String id = save();

        ResponseEntity<String> response = post("/applications/" + id + "/quotes", "");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        List<?> quotes = JsonPath.read(response.getBody(), "$.quotes");
        assertThat(quotes).hasSize(4);
    }

    @Test
    void anUnknownApplicationIsNotFound() {
        String unknown = "/applications/00000000-0000-0000-0000-000000000000";

        assertThat(http.getForEntity(unknown, String.class).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post(unknown + "/quotes", "").getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
