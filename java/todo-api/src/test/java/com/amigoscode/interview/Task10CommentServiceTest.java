package com.amigoscode.interview;

import com.amigoscode.interview.comment.CommentController;
import com.amigoscode.interview.comment.CommentService;
import org.junit.jupiter.api.Test;
import org.springframework.data.repository.Repository;

import java.lang.reflect.Field;
import java.time.LocalDateTime;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

class Task10CommentServiceTest extends ApiTestSupport {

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

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.items()).isEmpty();
    }

    @Test
    void postCreatesACommentWithATimestamp() {
        LocalDateTime before = LocalDateTime.now().minusSeconds(1);

        Response response = postJson("/api/comments/todo/6",
                "{\"content\": \"Looks great!\", \"authorName\": \"bobsmith\"}");

        assertThat(response.status()).isEqualTo(201);
        assertThat((Integer) response.read("$.id")).isEqualTo(9);
        assertThat((String) response.read("$.content")).isEqualTo("Looks great!");
        assertThat((String) response.read("$.authorName")).isEqualTo("bobsmith");
        assertThat((Integer) response.read("$.todo.id")).isEqualTo(6);
        assertThat(LocalDateTime.parse(response.read("$.createdAt"))).isAfter(before);
        assertThat(getJson("/api/comments/todo/6").items()).extracting(c -> c.get("id")).containsExactly(9);
    }

    @Test
    void postIgnoresAClientSentIdAndTimestamp() {
        Response response = postJson("/api/comments/todo/6",
                "{\"id\": 1, \"content\": \"x\", \"authorName\": \"y\", \"createdAt\": \"2000-01-01T00:00:00\"}");

        assertThat((Integer) response.read("$.id")).isEqualTo(9);
        assertThat((String) response.read("$.createdAt")).doesNotStartWith("2000");
        assertThat(getJson("/api/comments/todo/1").items()).singleElement()
                .satisfies(c -> assertThat(c.get("content")).isEqualTo("Don't forget the organic eggs!"));
    }

    @Test
    void postToAnUnknownTodoIs404() {
        assertThat(postJson("/api/comments/todo/999", "{\"content\": \"hi\", \"authorName\": \"x\"}").status())
                .isEqualTo(404);
    }

    @Test
    void theControllerDependsOnlyOnTheService() {
        Field[] fields = CommentController.class.getDeclaredFields();

        assertThat(fields).extracting(Field::getType).contains(CommentService.class);
        assertThat(Arrays.stream(fields).map(Field::getType))
                .noneMatch(Repository.class::isAssignableFrom);
    }

}
