package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task3ValidationCheck extends CheckApi {

    @Test
    void aValidTodoIsCreated() {
        Response response = postJson("/api/todos", todoJson("Learn Docker", "MEDIUM"));

        assertThat(response.status()).isEqualTo(201);
        assertThat((String) response.read("$.title")).isEqualTo("Learn Docker");
        assertThat((Boolean) response.read("$.completed")).isFalse();
    }

    @Test
    void missingTitleIs400() {
        assertThat(postJson("/api/todos", todoJson(null, "HIGH")).status()).isEqualTo(400);
    }

    @Test
    void blankTitleIs400() {
        assertThat(postJson("/api/todos", todoJson("   ", "HIGH")).status()).as("title of spaces").isEqualTo(400);
        assertThat(postJson("/api/todos", todoJson("", "HIGH")).status()).as("empty title").isEqualTo(400);
    }

    @Test
    void missingPriorityIs400() {
        assertThat(postJson("/api/todos", todoJson("Learn Docker", null)).status()).isEqualTo(400);
    }

    @Test
    void anEmptyObjectIs400() {
        assertThat(postJson("/api/todos", "{}").status()).isEqualTo(400);
    }

    @Test
    void nothingIsSavedWhenValidationFails() {
        postJson("/api/todos", "{}");
        postJson("/api/todos", todoJson(null, "HIGH"));
        postJson("/api/todos", todoJson("Learn Docker", null));

        assertThat(allTodos()).hasSize(12);
    }

}
