package com.amigoscode.interview;

import com.amigoscode.interview.todo.Todo;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task11PriorityEnumCheck extends CheckApi {

    @Test
    void aKnownPriorityIsAccepted() {
        Response response = postJson("/api/todos", todoJson("Ship it", "HIGH"));

        assertThat(response.status()).isEqualTo(201);
        assertThat((String) response.read("$.priority")).isEqualTo("HIGH");
    }

    @Test
    void anUnknownPriorityIs400() {
        assertThat(postJson("/api/todos", todoJson("Peel it", "BANANA")).status()).isEqualTo(400);
        assertThat(allTodos()).as("nothing saved").hasSize(12);
    }

    @Test
    void theSeedDataStillLoads() {
        assertThat(allTodos()).hasSize(12)
                .extracting(todo -> todo.get("priority"))
                .containsExactlyInAnyOrder("HIGH", "HIGH", "LOW", "MEDIUM", "LOW", "MEDIUM",
                        "HIGH", "MEDIUM", "HIGH", "LOW", "MEDIUM", "HIGH");
    }

    @Test
    void thePriorityFieldIsAnEnum() throws NoSuchFieldException {
        assertThat(Todo.class.getDeclaredField("priority").getType().isEnum()).as("Todo.priority is an enum").isTrue();
    }

}
