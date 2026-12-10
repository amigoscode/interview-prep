package com.amigoscode.interview;

import com.amigoscode.interview.comment.CommentController;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class Task10CommentServiceCheck extends CheckApi {

    @Test
    void getReturnsTheCommentsOfATodo() {
        Response response = getJson("/api/comments/todo/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.items()).singleElement().satisfies(comment -> {
            assertThat(comment.get("id")).isEqualTo(1);
            assertThat(comment.get("content")).isEqualTo("Don't forget the organic eggs!");
            assertThat(comment.get("authorName")).isEqualTo("janedoe");
        });
    }

    @Test
    void getForATodoWithoutCommentsIsAnEmptyList() {
        Response response = getJson("/api/comments/todo/6");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.items()).isEmpty();
    }

    @Test
    void getForAnUnknownTodoIsStillAnEmptyList() {
        Response response = getJson("/api/comments/todo/999");

        assertThat(response.status()).as("as before: 200 and []").isEqualTo(200);
        assertThat(response.items()).isEmpty();
    }

    @Test
    void postCreatesACommentWithATimestamp() {
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);

        Response response = postJson("/api/comments/todo/6",
                "{\"content\": \"Looks great!\", \"authorName\": \"bobsmith\"}");

        assertThat(response.status()).isEqualTo(201);
        assertThat((String) response.read("$.content")).isEqualTo("Looks great!");
        assertThat((String) response.read("$.authorName")).isEqualTo("bobsmith");
        assertThat((Integer) response.read("$.todo.id")).isEqualTo(6);
        assertThat(LocalDateTime.parse(response.read("$.createdAt"))).isAfter(before);
        assertThat(getJson("/api/comments/todo/6").items()).extracting(c -> c.get("content")).containsExactly("Looks great!");
    }

    @Test
    void postToAnUnknownTodoIsAnError() {
        assertThat(postJson("/api/comments/todo/999", "{\"content\": \"hi\", \"authorName\": \"x\"}").isError()).isTrue();
    }

    @Test
    void theControllerDependsOnACommentServiceAndNoRepository() {
        Field[] fields = CommentController.class.getDeclaredFields();

        assertThat(fields).extracting(field -> field.getType().getSimpleName())
                .as("CommentController has a CommentService field").contains("CommentService");
        assertThat(Arrays.stream(fields).map(Field::getType))
                .as("CommentController has no repository field").noneMatch(Repository.class::isAssignableFrom);
    }

}
