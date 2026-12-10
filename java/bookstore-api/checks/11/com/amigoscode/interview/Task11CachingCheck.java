package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 11: getAllBooks() and getBookById() are cached (a repeated read runs no SQL), and creating,
 * updating (PUT /api/books/{id}) or deleting a book, or adding a review, is visible straight away.
 */
class Task11CachingCheck extends CheckBase {

    private long statementsFor(String path) {
        return statementsDuring(() -> assertThat(get(path).status()).isEqualTo(200));
    }

    private static List<?> reviewsOfBook1In(Response list) {
        Map<String, Object> book = items(list).stream()
                .filter(item -> Integer.valueOf(1).equals(item.get("id"))).findFirst().orElseThrow();
        return (List<?>) book.get("reviews");
    }

    @Test
    void theSecondReadOfABookRunsNoSql() {
        assertThat(statementsFor("/api/books/1")).isPositive();

        assertThat(statementsFor("/api/books/1")).as("SQL statements on the second read").isZero();
    }

    @Test
    void theSecondReadOfTheListRunsNoSql() {
        assertThat(statementsFor("/api/books")).isPositive();

        assertThat(statementsFor("/api/books")).as("SQL statements on the second read").isZero();
    }

    @Test
    void aCachedBookIsServedTheSameTheSecondTime() {
        String first = get("/api/books/1").body();

        assertThat(get("/api/books/1").body()).isEqualTo(first);
    }

    @Test
    void cachedListsMatchFreshOnes() {
        List<String> queries = List.of("?page=0&size=2&sort=id", "?page=1&size=2&sort=id",
                "?page=0&size=3&sort=id", "?page=0&size=2&sort=id,desc");
        List<String> fresh = queries.stream().map(query -> {
            clearCaches();
            return get("/api/books" + query).body();
        }).toList();

        clearCaches();
        List<String> cached = queries.stream().map(query -> get("/api/books" + query).body()).toList();

        assertThat(cached).as("each page, size and sort is cached on its own").isEqualTo(fresh);
    }

    @Test
    void aCreatedBookAppearsInTheCachedList() {
        get("/api/books?size=100");

        long id = createBook("Fresh", "Horror", 1L);

        assertThat(ids(get("/api/books?size=100"))).contains((int) id);
    }

    @Test
    void anUpdatedBookIsNotServedStale() {
        get("/api/books/1");
        get("/api/books?size=100");

        Response updated = put("/api/books/1", bookJson("Nineteen Eighty-Four", "978-0451524935", "Dystopian", "10.99", 1L));

        assertThat(updated.status()).as(updated.body()).isEqualTo(200);
        assertThat(get("/api/books/1").<String>read("$.title")).isEqualTo("Nineteen Eighty-Four");
        assertThat(titles(get("/api/books?size=100"))).contains("Nineteen Eighty-Four").doesNotContain("1984");
    }

    @Test
    void aDeletedBookIsNotServedFromTheCache() {
        long id = createBook("Short-lived", "Horror", 1L);
        get("/api/books/" + id);
        get("/api/books?size=100");

        assertThat(delete("/api/books/" + id).status()).isEqualTo(204);

        assertThat(get("/api/books/" + id).status()).isEqualTo(404);
        assertThat(ids(get("/api/books?size=100"))).doesNotContain((int) id);
    }

    @Test
    void aNewReviewShowsOnTheCachedBook() {
        assertThat(get("/api/books/1").<List<?>>read("$.reviews")).hasSize(2);
        assertThat(reviewsOfBook1In(get("/api/books?size=100"))).hasSize(2);

        createReview(1, 3);

        assertThat(get("/api/books/1").<List<?>>read("$.reviews")).hasSize(3);
        assertThat(reviewsOfBook1In(get("/api/books?size=100"))).hasSize(3);
    }

}
