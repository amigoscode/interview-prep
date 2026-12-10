package com.foodtakeway;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 4: Improve HTTP Responses. 201 with a JSON order; /order/hello is gone.
 *
 * Run with: ./mvnw test -Dcheck=4
 */
class Task4HttpResponsesCheck extends CheckApplication {

    @Test
    void placingAnOrderReturns201WithTheOrderAsJson() {
        HttpResponse<String> response = placeOrder("task4@example.com", "42.5");

        assertThat(response.statusCode()).isEqualTo(201);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
                type -> assertThat(type).contains("json"));
        JsonNode body = json(response);
        assertThat(body.isObject()).as("body is a JSON object: %s", response.body()).isTrue();
        assertThat(body.path("orderId").asText()).isNotBlank();
        assertThat(body.path("status").asText()).isNotBlank();
        assertThat(body.path("amount").isNumber()).as("amount is a number: %s", response.body()).isTrue();
        // 42.5 is under the discount threshold, so it is the same before and after processing.
        assertThat(body.path("amount").decimalValue()).isEqualByComparingTo("42.5");
    }

    @Test
    void helloEndpointIsGone() {
        HttpResponse<String> response = get("/order/hello");
        assertThat(response.statusCode()).isBetween(400, 499);
        assertThat(response.body()).doesNotContain("Hello World");
    }
}
