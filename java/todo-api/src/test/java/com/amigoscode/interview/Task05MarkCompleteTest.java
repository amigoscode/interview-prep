package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task05MarkCompleteTest extends ApiTestSupport {

    @Test
    void setsCompletedAndReturnsTheTodo() {
        Response response = patchJson("/api/todos/1/complete");

        assertThat(response.status()).isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((Boolean) response.read("$.completed")).isTrue();
        assertThat((String) response.read("$.title")).isEqualTo("Buy groceries");
    }

    @Test
    void theChangeIsSaved() {
        patchJson("/api/todos/1/complete");

        assertThat((Boolean) getJson("/api/todos/1").read("$.completed")).isTrue();
    }

    @Test
    void isIdempotent() {
        patchJson("/api/todos/1/complete");
        Response second = patchJson("/api/todos/1/complete");

        assertThat(second.status()).isEqualTo(200);
        assertThat((Boolean) second.read("$.completed")).isTrue();
    }

    @Test
    void aTodoCompletedInTheSeedStaysCompleted() {
        Response response = patchJson("/api/todos/3/complete");

        assertThat(response.status()).isEqualTo(200);
        assertThat((Boolean) response.read("$.completed")).isTrue();
    }

    @Test
    void unknownIdIs404() {
        assertThat(patchJson("/api/todos/999/complete").status()).isEqualTo(404);
    }

}
