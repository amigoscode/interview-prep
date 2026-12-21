package com.amigoscode.protection.quotes;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Task 4: the adviser saves an application and comes back to it later. */
class Task4SaveAndContinueCheck extends CheckBase {

    private String save() {
        ResponseEntity<String> response = post("/applications", anApplication());
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = json(response).path("id").asText();
        assertThat(id).as("the saved application's id").isNotBlank();
        URI location = response.getHeaders().getLocation();
        assertThat(location).as("Location header").isNotNull();
        assertThat(location.getPath()).isEqualTo("/applications/" + id);
        return id;
    }

    @Test
    void savingDoesNotAskTheInsurersYet() {
        save();

        assertThat(ENGINE.requests()).isEmpty();
    }

    @Test
    void aSavedApplicationCanBeReadBack() {
        String id = save();

        ResponseEntity<String> response = http.getForEntity("/applications/" + id, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("id").asText()).isEqualTo(id);
        assertThat(body.path("applicant").path("name").asText()).isEqualTo("Sam Taylor");
        assertThat(body.path("cover").path("sumAssured").decimalValue()).isEqualByComparingTo("250000");
    }

    @Test
    void aSavedApplicationCanBeQuotedLater() {
        String id = save();
        ENGINE.decides("northwind", "ACCEPT", 0, "12.50");
        ENGINE.decides("beacon", "DECLINE", 0, null, "No");

        ResponseEntity<String> response = post("/applications/" + id + "/quotes", "");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("quotes")).hasSize(3);
        assertThat(body.path("noQuote")).hasSize(1);
        assertThat(ENGINE.requests()).hasSize(4);
    }

    @Test
    void anUnknownApplicationIsNotFound() {
        String unknown = "00000000-0000-0000-0000-000000000000";

        assertThat(http.getForEntity("/applications/" + unknown, String.class).getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(post("/applications/" + unknown + "/quotes", "").getStatusCode())
                .isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ENGINE.requests()).isEmpty();
    }
}
