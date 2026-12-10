package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task01GetTodoByIdTest extends ApiTestSupport {

    @Test
    void returnsTheTodoWith200() {
        Response response = getJson("/api/todos/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((String) response.read("$.title")).isEqualTo("Buy groceries");
        assertThat((String) response.read("$.priority")).isEqualTo("HIGH");
        assertThat((String) response.read("$.user.username")).isEqualTo("johndoe");
    }

    @Test
    void unknownIdIs404() {
        Response response = getJson("/api/todos/999");

        assertThat(response.status()).isEqualTo(404);
        assertThat((String) response.read("$.message")).isEqualTo("Todo not found with id: 999");
    }

    @Test
    void nonNumericIdIs400() {
        assertThat(getJson("/api/todos/abc").status()).isEqualTo(400);
    }

}
