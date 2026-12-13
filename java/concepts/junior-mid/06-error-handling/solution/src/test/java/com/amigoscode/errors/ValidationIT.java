package com.amigoscode.errors;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.errors.support.Api;
import com.amigoscode.errors.support.IntegrationTest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;

@Tag("task4")
class ValidationIT extends IntegrationTest {

    @Test
    @DisplayName("Validation: no customer and a blank reference return 400 that names both, and nothing is saved")
    void topLevelRulesAreChecked() {
        Api.Reply reply = api.post("/api/orders", VALID_ORDER.replace("\"customer\": \"Nina Patel\", ", "")
                .replace("PO-2001", " "));

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.invalidFields()).as("fields listed under errors").containsExactlyInAnyOrder("customer", "reference");
        assertThat(orderRows()).as("order rows").isEqualTo(5);
    }

    @Test
    @DisplayName("Validation: a blank postcode and a line of -5 return 400 that names address.postcode and lines[1].quantity")
    void nestedRulesAreChecked() {
        Api.Reply reply = api.post("/api/orders", VALID_ORDER.replace("BA1 2HN", "").replace("\"quantity\": 1", "\"quantity\": -5"));

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.invalidFields()).as("fields listed under errors")
                .containsExactlyInAnyOrder("address.postcode", "lines[1].quantity");
        assertThat(orderRows()).as("order rows").isEqualTo(5);
    }

    @Test
    @DisplayName("Validation: the 400 is application/problem+json and lists every invalid field, sorted, each with a message")
    void everyInvalidFieldIsListed() {
        Api.Reply reply = api.post("/api/orders", """
                {"reference": "PO-2001",
                 "address": {"street": "8 Queen Square", "city": "", "postcode": "BA1 2HN"},
                 "lines": [{"quantity": 1}, {"product": "MOUSE", "quantity": 0}]}
                """);

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.contentType()).isEqualTo("application/problem+json");
        assertThat(reply.json().path("status").asInt()).as("status in the body").isEqualTo(400);
        assertThat(reply.invalidFields()).as("fields listed under errors, sorted by name")
                .containsExactly("address.city", "customer", "lines[0].product", "lines[1].quantity");
        for (JsonNode error : reply.json().path("errors")) {
            assertThat(error.path("message").asString("")).as("message for " + error.path("field")).isNotBlank();
        }
        assertThat(orderRows()).as("order rows").isEqualTo(5);
    }

    @Test
    @DisplayName("Validation: an order with no address and no lines returns 400 that names address and lines")
    void addressAndLinesAreRequired() {
        Api.Reply reply = api.post("/api/orders", """
                {"customer": "Nina Patel", "reference": "PO-2001", "lines": []}
                """);

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.invalidFields()).as("fields listed under errors").containsExactlyInAnyOrder("address", "lines");
        assertThat(orderRows()).as("order rows").isEqualTo(5);
    }

    @Test
    @DisplayName("Validation: the 400 does not show class names or the rejected Java object")
    void validationErrorDoesNotLeak() {
        Api.Reply reply = api.post("/api/orders", VALID_ORDER.replace("BA1 2HN", "").replace("\"quantity\": 1", "\"quantity\": -5"));

        assertThat(reply.status()).isEqualTo(400);
        assertThat(reply.body().toLowerCase()).doesNotContain(INTERNALS).doesNotContain("orderrequest", "rejected");
    }
}
