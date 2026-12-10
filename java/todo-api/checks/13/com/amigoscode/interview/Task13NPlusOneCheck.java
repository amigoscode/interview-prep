package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Task13NPlusOneCheck extends CheckApi {

    @Test
    void listingTodosFiresAtMostTwoQueries() {
        long queries = countQueries(() -> assertThat(getJson("/api/todos").status()).isEqualTo(200));

        assertThat(queries).as("SQL statements for GET /api/todos (users and comments included)").isLessThanOrEqualTo(2);
    }

    @Test
    void theQueryCountDoesNotGrowWithTheNumberOfTodos() {
        for (int i = 0; i < 6; i++) {
            assertThat(postJson("/api/todos", todoJson("extra " + i, "LOW")).status()).isEqualTo(201);
        }

        long queries = countQueries(() -> getJson("/api/todos"));

        assertThat(queries).as("SQL statements for GET /api/todos with 18 todos").isLessThanOrEqualTo(2);
    }

    @Test
    void theResponseDataIsUnchanged() {
        Map<String, Object> todo1 = todoFromList(1);
        assertThat((Map<String, Object>) todo1.get("user"))
                .containsEntry("username", "johndoe")
                .containsEntry("email", "john.doe@example.com");
        assertThat((java.util.List<Map<String, Object>>) todo1.get("comments")).singleElement()
                .satisfies(comment -> assertThat(comment.get("content")).isEqualTo("Don't forget the organic eggs!"));
        assertThat((Map<String, Object>) todoFromList(12).get("user")).containsEntry("username", "alicewong");
        assertThat((java.util.List<?>) todoFromList(6).get("comments")).isEmpty();
    }

}
