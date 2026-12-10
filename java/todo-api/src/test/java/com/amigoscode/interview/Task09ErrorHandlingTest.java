package com.amigoscode.interview;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.time.Instant;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

class Task09ErrorHandlingTest extends ApiTestSupport {

    @Test
    void unknownTodoIsAClean404() {
        Response response = getJson("/api/todos/999");

        assertThat(response.status()).isEqualTo(404);
        assertErrorShape(response, 404);
        assertThat((String) response.read("$.message")).isEqualTo("Todo not found with id: 999");
        assertThat(response.body()).doesNotContain("Exception").doesNotContain("trace");
    }

    @Test
    void unknownUserIsA404InTheSameShape() {
        Response response = getJson("/api/users/999");

        assertThat(response.status()).isEqualTo(404);
        assertErrorShape(response, 404);
        assertThat((String) response.read("$.message")).isEqualTo("User not found with id: 999");
    }

    @Test
    void validationErrorsAre400WithFieldDetails() {
        Response response = postJson("/api/todos", "{\"description\": \"no title, no priority\"}");

        assertThat(response.status()).isEqualTo(400);
        assertErrorShape(response, 400);
        assertThat((Map<String, String>) response.read("$.errors"))
                .containsEntry("title", "title is required")
                .containsEntry("priority", "priority is required");
    }

    @Test
    void malformedJsonIs400InTheSameShape() {
        Response response = postJson("/api/todos", "{\"title\": ");

        assertThat(response.status()).isEqualTo(400);
        assertErrorShape(response, 400);
        assertThat((String) response.read("$.message")).isEqualTo("Malformed request body");
    }

    @Test
    void aWrongTypeInThePathIs400() {
        Response response = getJson("/api/todos/abc");

        assertThat(response.status()).isEqualTo(400);
        assertErrorShape(response, 400);
    }

    @Test
    void anUnsupportedMethodKeepsItsStatus() {
        Response response = patchJson("/api/todos/1");

        assertThat(response.status()).isEqualTo(405);
        assertErrorShape(response, 405);
    }

    @Test
    void anUnsupportedMediaTypeKeepsItsStatus() {
        Response response = perform(post("/api/todos").contentType(MediaType.TEXT_PLAIN).content("hi"));

        assertThat(response.status()).isEqualTo(415);
        assertErrorShape(response, 415);
    }

    @Test
    void anUnknownPathIs404InTheSameShape() {
        Response response = getJson("/api/nothing-here");

        assertThat(response.status()).isEqualTo(404);
        assertErrorShape(response, 404);
    }

    @Test
    void aCommentOnAnUnknownTodoIs404() {
        Response response = postJson("/api/comments/todo/999", "{\"content\": \"hi\", \"authorName\": \"x\"}");

        assertThat(response.status()).isEqualTo(404);
        assertErrorShape(response, 404);
    }

    private static void assertErrorShape(Response response, int status) {
        assertThat((Integer) response.read("$.status")).isEqualTo(status);
        assertThat((String) response.read("$.message")).isNotBlank();
        assertThat(Instant.parse(response.read("$.timestamp"))).isBeforeOrEqualTo(Instant.now());
    }

}
