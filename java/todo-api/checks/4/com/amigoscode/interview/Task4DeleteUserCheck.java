package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Task4DeleteUserCheck extends CheckApi {

    @Test
    void deletingAUserWithTodosSucceeds() {
        Response response = deleteJson("/api/users/1");

        assertThat(response.status()).as("DELETE /api/users/1").isBetween(200, 299);
        assertThat(getJson("/api/users/1").isError()).as("user 1 is gone").isTrue();
    }

    @Test
    void noTodoStillBelongsToTheDeletedUser() {
        deleteJson("/api/users/1");

        // deleted or reassigned: either way, none points at user 1 any more
        assertThat(allTodos()).noneSatisfy(todo -> {
            Map<?, ?> user = (Map<?, ?>) todo.get("user");
            assertThat(user).isNotNull();
            assertThat(((Number) user.get("id")).intValue()).isEqualTo(1);
        });
    }

    @Test
    void otherUsersAndTheirTodosAreUntouched() {
        deleteJson("/api/users/1");

        assertThat(getJson("/api/users").items()).extracting(user -> user.get("id")).containsExactlyInAnyOrder(2, 3, 4);
        assertThat(allTodos()).extracting(todo -> todo.get("id")).contains(4, 5, 6, 7, 8, 9, 10, 11, 12);
    }

}
