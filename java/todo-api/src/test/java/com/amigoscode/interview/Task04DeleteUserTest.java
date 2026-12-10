package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class Task04DeleteUserTest extends ApiTestSupport {

    @Test
    void deletingAUserWithTodosSucceeds() {
        assertThat(deleteJson("/api/users/1").status()).isEqualTo(204);
        assertThat(getJson("/api/users/1").status()).isEqualTo(404);
    }

    @Test
    void theUsersTodosAndTheirCommentsAreDeletedToo() {
        deleteJson("/api/users/1");

        assertThat(getJson("/api/todos").ids()).containsExactly(4, 5, 6, 7, 8, 9, 10, 11, 12);
        assertThat(jdbc.queryForObject("select count(*) from comments where todo_id in (1, 2, 3)", Integer.class))
                .isZero();
        assertThat(jdbc.queryForObject("select count(*) from comments", Integer.class)).isEqualTo(5);
    }

    @Test
    void otherUsersAreUntouched() {
        deleteJson("/api/users/1");

        assertThat(getJson("/api/users").items()).extracting(u -> u.get("id")).containsExactly(2, 3, 4);
        assertThat(getJson("/api/todos?userId=2").ids()).containsExactly(4, 5, 6);
    }

    @Test
    void deletingAUserWithoutTodosSucceeds() {
        int id = postJson("/api/users", """
                {"username": "newuser", "email": "newuser@example.com"}
                """).read("$.id");

        assertThat(deleteJson("/api/users/" + id).status()).isEqualTo(204);
    }

    @Test
    void deletingAnUnknownUserIs404() {
        assertThat(deleteJson("/api/users/999").status()).isEqualTo(404);
    }

    @Test
    void deletingATodoWithCommentsSucceeds() {
        assertThat(deleteJson("/api/todos/1").status()).isEqualTo(204);
        assertThat(getJson("/api/todos/1").status()).isEqualTo(404);
        assertThat(getJson("/api/comments/todo/1").items()).isEmpty();
    }

}
