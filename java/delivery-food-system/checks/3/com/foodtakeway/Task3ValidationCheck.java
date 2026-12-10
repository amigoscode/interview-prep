package com.foodtakeway;

import org.junit.jupiter.api.Test;

import java.net.http.HttpResponse;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 3: Add Input Validation. POST /order rejects bad input with 400 and names the bad field.
 *
 * Run with: ./mvnw test -Dcheck=3
 */
class Task3ValidationCheck extends CheckApplication {

    @Test
    void missingUserEmailIs400NamingTheField() {
        HttpResponse<String> response = post("/order", "{\"amount\": 20.0}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("userEmail");
    }

    @Test
    void blankUserEmailIs400NamingTheField() {
        HttpResponse<String> response = post("/order", orderJson("   ", "20.0"));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("userEmail");
    }

    @Test
    void nullUserEmailIs400NamingTheField() {
        HttpResponse<String> response = post("/order", "{\"userEmail\": null, \"amount\": 20.0}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("userEmail");
    }

    @Test
    void negativeAmountIs400NamingTheField() {
        HttpResponse<String> response = post("/order", orderJson("task3@example.com", "-5.0"));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("amount");
    }

    @Test
    void zeroAmountIs400NamingTheField() {
        HttpResponse<String> response = post("/order", orderJson("task3@example.com", "0"));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("amount");
    }

    @Test
    void missingAmountIs400NamingTheField() {
        HttpResponse<String> response = post("/order", "{\"userEmail\": \"task3@example.com\"}");
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("amount");
    }

    @Test
    void everyInvalidFieldIsNamed() {
        HttpResponse<String> response = post("/order", orderJson("", "-1"));
        assertThat(response.statusCode()).isEqualTo(400);
        assertThat(response.body()).contains("userEmail").contains("amount");
    }

    @Test
    void emptyBodyIs400() {
        assertThat(post("/order", "{}").statusCode()).isEqualTo(400);
    }

    @Test
    void malformedJsonIs400() {
        assertThat(post("/order", "{\"userEmail\": ").statusCode()).isEqualTo(400);
    }

    @Test
    void nonNumericAmountIs400() {
        assertThat(post("/order", "{\"userEmail\": \"task3@example.com\", \"amount\": \"lots\"}").statusCode())
                .isEqualTo(400);
    }

    @Test
    void aValidOrderIsStillAccepted() {
        assertThat(placeOrder("task3@example.com", "12.5").statusCode()).isBetween(200, 299);
    }
}
