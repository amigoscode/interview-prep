package com.amigoscode.interview;

import com.amigoscode.interview.todo.Priority;
import com.amigoscode.interview.todo.Todo;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class Task11PriorityEnumTest extends ApiTestSupport {

    @Test
    void aKnownPriorityIsAccepted() {
        for (String priority : new String[] {"LOW", "MEDIUM", "HIGH"}) {
            Response response = postJson("/api/todos", todoJson("Task " + priority, priority));

            assertThat(response.status()).isEqualTo(201);
            assertThat((String) response.read("$.priority")).isEqualTo(priority);
        }
    }

    @Test
    void anUnknownPriorityIs400WithAHelpfulMessage() {
        Response response = postJson("/api/todos", todoJson("Peel it", "BANANA"));

        assertThat(response.status()).isEqualTo(400);
        assertThat((String) response.read("$.message"))
                .isEqualTo("Invalid value 'BANANA' for priority. Allowed values: LOW, MEDIUM, HIGH");
        assertThat((Map<String, String>) response.read("$.errors")).containsKey("priority");
        assertThat(jdbc.queryForObject("select count(*) from todos", Integer.class)).isEqualTo(12);
    }

    @Test
    void lowerCaseIsNotAPriority() {
        assertThat(postJson("/api/todos", todoJson("lower", "high")).status()).isEqualTo(400);
    }

    @Test
    void anUnknownPriorityOnUpdateIs400() {
        assertThat(putJson("/api/todos/1", todoJson("x", "URGENT")).status()).isEqualTo(400);
    }

    @Test
    void theSeedDataStillLoads() {
        Response response = getJson("/api/todos");

        assertThat(response.ids()).hasSize(12);
        assertThat(response.items()).extracting(todo -> todo.get("priority"))
                .containsExactly("HIGH", "HIGH", "LOW", "MEDIUM", "LOW", "MEDIUM",
                        "HIGH", "MEDIUM", "HIGH", "LOW", "MEDIUM", "HIGH");
    }

    @Test
    void priorityIsStoredByNameNotOrdinal() {
        // EnumType.ORDINAL would break the seed data and any reordering of the enum
        assertThat(jdbc.queryForObject("select priority from todos where id = 1", String.class)).isEqualTo("HIGH");
    }

    @Test
    void theFieldIsTheEnum() throws NoSuchFieldException {
        assertThat(Todo.class.getDeclaredField("priority").getType()).isEqualTo(Priority.class);
    }

}
