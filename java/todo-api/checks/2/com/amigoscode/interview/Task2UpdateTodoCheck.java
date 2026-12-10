package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Task2UpdateTodoCheck extends CheckApi {

    private static final String UPDATE = """
            {"title": "Buy groceries and wine", "description": "Add a bottle of red",
             "priority": "LOW", "dueDate": "2031-03-04"}
            """;

    @Test
    void updatesAndReturnsTheTodo() {
        Response response = putJson("/api/todos/1", UPDATE);

        assertThat(response.status()).as("PUT /api/todos/1").isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((String) response.read("$.title")).isEqualTo("Buy groceries and wine");
        assertThat((String) response.read("$.description")).isEqualTo("Add a bottle of red");
        assertThat((String) response.read("$.priority")).isEqualTo("LOW");
        assertThat((String) response.read("$.dueDate")).isEqualTo("2031-03-04");
    }

    @Test
    void theUpdateIsSaved() {
        putJson("/api/todos/1", UPDATE);

        Map<String, Object> saved = todoFromList(1);
        assertThat(saved.get("title")).isEqualTo("Buy groceries and wine");
        assertThat(saved.get("description")).isEqualTo("Add a bottle of red");
        assertThat(saved.get("priority")).isEqualTo("LOW");
        assertThat(saved.get("dueDate")).isEqualTo("2031-03-04");
    }

    @Test
    void onlyTitleDescriptionPriorityAndDueDateChange() {
        Response response = putJson("/api/todos/1", """
                {"id": 7, "title": "New title", "description": "New", "priority": "LOW",
                 "dueDate": "2031-03-04", "completed": true, "createdAt": "2020-01-01T00:00:00",
                 "user": {"id": 2}}
                """);

        assertThat(response.status()).isEqualTo(200);
        Map<String, Object> todo1 = todoFromList(1);
        assertThat(todo1.get("title")).isEqualTo("New title");
        assertThat(todo1.get("completed")).as("completed is not updatable here (Task 5)").isEqualTo(false);
        assertThat(todo1.get("createdAt")).isEqualTo("2024-06-01T09:00:00");
        assertThat(((Map<?, ?>) todo1.get("user")).get("id")).as("the owner does not change").isEqualTo(1);
        assertThat(todoFromList(7).get("title")).as("todo 7 is untouched").isEqualTo("Fix login bug");
    }

    @Test
    void unknownIdIsAnError() {
        assertThat(putJson("/api/todos/999", UPDATE).isError()).as("PUT /api/todos/999 returns an error status").isTrue();
        assertThat(allTodos()).hasSize(12);
    }

}
