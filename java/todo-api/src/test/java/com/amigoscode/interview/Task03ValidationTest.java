package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Task03ValidationTest extends ApiTestSupport {

    @Test
    void aValidTodoIsCreated() {
        Response response = postJson("/api/todos", todoJson("Learn Docker", "MEDIUM"));

        assertThat(response.status()).isEqualTo(201);
        assertThat((Integer) response.read("$.id")).isEqualTo(13);
        assertThat((Boolean) response.read("$.completed")).isFalse();
        assertThat((String) response.read("$.createdAt")).isNotBlank();
        assertThat((String) response.read("$.user.username")).isEqualTo("johndoe");
    }

    @Test
    void missingTitleIs400WithAFieldMessage() {
        Response response = postJson("/api/todos", todoJson(null, "HIGH"));

        assertThat(response.status()).isEqualTo(400);
        assertThat((Map<String, String>) response.read("$.errors"))
                .containsEntry("title", "title is required")
                .doesNotContainKey("priority");
    }

    @Test
    void blankTitleIs400() {
        assertThat(postJson("/api/todos", todoJson("   ", "HIGH")).status()).isEqualTo(400);
        assertThat(postJson("/api/todos", todoJson("", "HIGH")).status()).isEqualTo(400);
    }

    @Test
    void missingPriorityIs400WithAFieldMessage() {
        Response response = postJson("/api/todos", todoJson("Learn Docker", null));

        assertThat(response.status()).isEqualTo(400);
        assertThat((Map<String, String>) response.read("$.errors"))
                .containsEntry("priority", "priority is required");
    }

    @Test
    void anEmptyObjectReportsBothFields() {
        Response response = postJson("/api/todos", "{}");

        assertThat(response.status()).isEqualTo(400);
        assertThat((Map<String, String>) response.read("$.errors")).containsOnlyKeys("title", "priority");
    }

    @Test
    void anEmptyBodyIs400() {
        assertThat(postJson("/api/todos", "").status()).isEqualTo(400);
    }

    @Test
    void nothingIsSavedWhenValidationFails() {
        postJson("/api/todos", "{}");

        assertThat(jdbc.queryForObject("select count(*) from todos", Integer.class)).isEqualTo(12);
    }

    @Test
    void aClientSentIdDoesNotOverwriteAnExistingTodo() {
        Response response = postJson("/api/todos", """
                {"id": 1, "title": "Sneaky", "priority": "LOW"}
                """);

        assertThat(response.status()).isEqualTo(201);
        assertThat((Integer) response.read("$.id")).isEqualTo(13);
        assertThat((String) getJson("/api/todos/1").read("$.title")).isEqualTo("Buy groceries");
    }

    @Test
    void anUnknownUserIs400NotA500() {
        Response response = postJson("/api/todos", """
                {"title": "Orphan", "priority": "LOW", "user": {"id": 999}}
                """);

        assertThat(response.status()).isEqualTo(400);
        assertThat((String) response.read("$.message")).isEqualTo("User not found with id: 999");
    }

}
