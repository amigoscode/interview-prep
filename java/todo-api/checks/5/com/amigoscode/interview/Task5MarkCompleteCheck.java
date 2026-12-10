package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task5MarkCompleteCheck extends CheckApi {

    @Test
    void setsCompletedAndReturnsTheTodo() {
        Response response = patchJson("/api/todos/1/complete");

        assertThat(response.status()).as("PATCH /api/todos/1/complete").isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((Boolean) response.read("$.completed")).isTrue();
        assertThat((String) response.read("$.title")).isEqualTo("Buy groceries");
    }

    @Test
    void theChangeIsSaved() {
        patchJson("/api/todos/1/complete");

        assertThat(todoFromList(1).get("completed")).isEqualTo(true);
    }

    @Test
    void isIdempotent() {
        patchJson("/api/todos/1/complete");
        Response second = patchJson("/api/todos/1/complete");

        assertThat(second.status()).as("the second PATCH").isEqualTo(200);
        assertThat((Boolean) second.read("$.completed")).isTrue();
        assertThat(todoFromList(1).get("completed")).isEqualTo(true);
    }

    @Test
    void aTodoCompletedInTheSeedStaysCompleted() {
        Response response = patchJson("/api/todos/3/complete");

        assertThat(response.status()).isEqualTo(200);
        assertThat((Boolean) response.read("$.completed")).isTrue();
    }

    @Test
    void unknownIdIsAnError() {
        assertThat(patchJson("/api/todos/999/complete").isError())
                .as("PATCH /api/todos/999/complete returns an error status").isTrue();
    }

}
