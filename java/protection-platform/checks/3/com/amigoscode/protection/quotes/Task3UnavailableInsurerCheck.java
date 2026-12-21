package com.amigoscode.protection.quotes;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/** Task 3: one insurer being down does not take the whole comparison down. */
class Task3UnavailableInsurerCheck extends CheckBase {

    private static JsonNode find(JsonNode items, String insurerId) {
        for (JsonNode item : items) {
            if (item.path("insurerId").asText().equals(insurerId)) {
                return item;
            }
        }
        throw new AssertionError(insurerId + " not found in " + items);
    }

    @Test
    void anInsurerThatIsDownIsMarkedUnavailableAndTheOthersAreStillQuoted() {
        ENGINE.failsWith("summit", 503);
        ENGINE.decides("northwind", "ACCEPT", 0, "12.50");

        ResponseEntity<String> response = post("/quotes", anApplication());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode body = json(response);
        assertThat(body.path("quotes")).hasSize(3);
        JsonNode summit = find(body.path("noQuote"), "summit");
        assertThat(summit.path("outcome").asText()).isEqualTo("UNAVAILABLE");
        assertThat(summit.path("reasons")).as("tell the adviser why there is no price").isNotEmpty();
    }

    @Test
    void anInsurerThatErrorsIsTreatedTheSame() {
        ENGINE.failsWith("beacon", 500);

        JsonNode body = json(post("/quotes", anApplication()));

        assertThat(find(body.path("noQuote"), "beacon").path("outcome").asText()).isEqualTo("UNAVAILABLE");
        assertThat(body.path("quotes")).hasSize(3);
    }

    @Test
    void everyInsurerDownIsStillAnAnswerNotAnError() {
        for (String insurer : new String[] {"northwind", "harbour", "beacon", "summit"}) {
            ENGINE.failsWith(insurer, 503);
        }

        ResponseEntity<String> response = post("/quotes", anApplication());

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(response).path("quotes")).isEmpty();
        assertThat(json(response).path("noQuote")).hasSize(4);
    }
}
