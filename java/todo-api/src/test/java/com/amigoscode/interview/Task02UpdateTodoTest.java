package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Task02UpdateTodoTest extends ApiTestSupport {

    private static final String UPDATE = """
            {"title": "Buy groceries and wine", "description": "Add a bottle of red",
             "priority": "LOW", "dueDate": "2031-03-04"}
            """;

    @Test
    void updatesAndReturnsTheTodo() {
        Response response = putJson("/api/todos/1", UPDATE);

        assertThat(response.status()).isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((String) response.read("$.title")).isEqualTo("Buy groceries and wine");
        assertThat((String) response.read("$.description")).isEqualTo("Add a bottle of red");
        assertThat((String) response.read("$.priority")).isEqualTo("LOW");
        assertThat((String) response.read("$.dueDate")).isEqualTo("2031-03-04");
    }

    @Test
    void theUpdateIsSaved() {
        putJson("/api/todos/1", UPDATE);

        Response reread = getJson("/api/todos/1");
        assertThat((String) reread.read("$.title")).isEqualTo("Buy groceries and wine");
        assertThat((String) reread.read("$.dueDate")).isEqualTo("2031-03-04");
    }

    @Test
    void onlyTitleDescriptionPriorityAndDueDateChange() {
        Response response = putJson("/api/todos/1", """
                {"id": 7, "title": "New title", "description": "New", "priority": "LOW",
                 "dueDate": "2031-03-04", "completed": true, "createdAt": "2020-01-01T00:00:00",
                 "user": {"id": 2}}
                """);

        assertThat(response.status()).isEqualTo(200);
        assertThat((Integer) response.read("$.id")).isEqualTo(1);
        assertThat((Boolean) response.read("$.completed")).isFalse();
        assertThat((String) response.read("$.createdAt")).isEqualTo("2024-06-01T09:00:00");
        assertThat((Integer) response.read("$.user.id")).isEqualTo(1);
        // todo 7 is untouched
        assertThat((String) getJson("/api/todos/7").read("$.title")).isEqualTo("Fix login bug");
    }

    @Test
    void commentsSurviveAnUpdate() {
        putJson("/api/todos/1", UPDATE);

        Response comments = getJson("/api/comments/todo/1");
        assertThat(comments.items()).extracting(c -> c.get("id")).containsExactly(1);
    }

    @Test
    void unknownIdIs404() {
        assertThat(putJson("/api/todos/999", UPDATE).status()).isEqualTo(404);
    }

    @Test
    void anUpdateIsValidatedLikeACreate() {
        Response response = putJson("/api/todos/1", """
                {"title": " ", "priority": "LOW"}
                """);

        assertThat(response.status()).isEqualTo(400);
        assertThat((Map<String, String>) response.read("$.errors")).containsKey("title");
        assertThat((String) getJson("/api/todos/1").read("$.title")).isEqualTo("Buy groceries");
    }

}
