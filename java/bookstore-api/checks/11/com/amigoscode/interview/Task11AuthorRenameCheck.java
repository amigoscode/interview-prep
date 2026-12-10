package com.amigoscode.interview;

import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 11: a cached book shows its author's name, so renaming the author must not leave the old
 * name in the cache. Runs in its own Spring context because it sends an Author as JSON (see
 * CheckBase), which must not affect the other checks.
 */
@TestPropertySource(properties = "check.context=task11-author-rename")
class Task11AuthorRenameCheck extends CheckBase {

    @Test
    void renamingTheAuthorShowsOnTheCachedBook() {
        assertThat(get("/api/books/1").<String>read("$.author.name")).isEqualTo("George Orwell");
        get("/api/books?size=100");

        Response renamed = put("/api/authors/1", "{\"name\": \"Eric Blair\", \"bio\": \"Real name\"}");

        assertThat(renamed.status()).isEqualTo(200);
        assertThat(get("/api/books/1").<String>read("$.author.name")).isEqualTo("Eric Blair");
        Map<String, Object> book = items(get("/api/books?size=100")).stream()
                .filter(item -> Integer.valueOf(1).equals(item.get("id"))).findFirst().orElseThrow();
        assertThat(((Map<?, ?>) book.get("author")).get("name")).isEqualTo("Eric Blair");
    }

}
