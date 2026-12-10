package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task1GetTodoByIdCheck extends CheckApi {

    @Test
    void returnsTheTodoWith200() {
        Response response = getJson("/api/todos/1");

        assertThat(response.status()).as("GET /api/todos/1").isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((String) response.read("$.title")).isEqualTo("Buy groceries");
        assertThat((String) response.read("$.user.username")).isEqualTo("johndoe");
    }

    @Test
    void anotherTodoToo() {
        Response response = getJson("/api/todos/12");

        assertThat(response.status()).isEqualTo(200);
        assertThat((String) response.read("$.title")).isEqualTo("Set up CI pipeline");
    }

    @Test
    void unknownIdIsAnError() {
        // A 500 is accepted here; Task 9 turns it into a clean 404.
        assertThat(getJson("/api/todos/999").isError()).as("GET /api/todos/999 returns an error status").isTrue();
    }

}
