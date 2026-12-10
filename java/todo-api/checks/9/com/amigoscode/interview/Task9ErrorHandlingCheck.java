package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task9ErrorHandlingCheck extends CheckApi {

    @Test
    void unknownTodoIsAClean404() {
        Response response = getJson("/api/todos/999");

        assertThat(response.status()).as("GET /api/todos/999").isEqualTo(404);
        assertErrorShape(response);
        assertThat(response.body()).as("no stack trace").doesNotContain("Exception").doesNotContain("\tat ");
    }

    @Test
    void validationErrorsAre400WithFieldDetails() {
        Response response = postJson("/api/todos", "{\"description\": \"no title, no priority\"}");

        assertThat(response.status()).isEqualTo(400);
        assertErrorShape(response);
        assertThat(response.body()).as("the body names the invalid fields").contains("title").contains("priority");
    }

    @Test
    void malformedJsonIs400InTheSameShape() {
        Response response = postJson("/api/todos", "{\"title\": ");

        assertThat(response.status()).isEqualTo(400);
        assertErrorShape(response);
    }

    @Test
    void anUnknownUserIsAnErrorInTheSameShape() {
        Response response = getJson("/api/users/999");

        assertThat(response.isError()).isTrue();
        assertErrorShape(response);
    }

    private static void assertErrorShape(Response response) {
        assertThat(response.body()).as("an error body").isNotBlank();
        assertThat(((Number) response.read("$.status")).intValue()).as("\"status\" matches the HTTP status")
                .isEqualTo(response.status());
        assertThat((String) response.read("$.message")).as("\"message\"").isNotBlank();
        assertThat((Object) response.read("$.timestamp")).as("\"timestamp\"").isNotNull();
    }

}
