package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 14, option A: /api/v1/books returns entities (as before), /api/v2/books returns DTOs. */
class Task14VersioningTest extends ApiTestBase {

    @Test
    void v1IsTheOriginalApi() {
        Response unversioned = get("/api/books?size=100");
        Response v1 = get("/api/v1/books?size=100");

        assertThat(v1.status()).isEqualTo(200);
        assertThat(v1.body()).isEqualTo(unversioned.body());
        assertThat(get("/api/v1/books/1").body()).isEqualTo(get("/api/books/1").body());
    }

    @Test
    void v1StillAcceptsWrites() {
        Response created = post("/api/v1/books", bookJson("Via v1", "978-1", "Horror", "1.00", 1L));

        assertThat(created.status()).isEqualTo(201);
    }

    @Test
    void v2ListReturnsFlatDtos() {
        Response response = get("/api/v2/books");

        assertThat(response.status()).isEqualTo(200);
        List<Map<String, Object>> books = items(response);
        assertThat(books).hasSize(10);
        assertThat(books.getFirst()).containsOnlyKeys(
                "id", "title", "isbn", "genre", "price", "publishedDate", "author", "categories",
                "reviewCount", "averageRating");
        assertThat(pageNumber(response, "totalElements")).isEqualTo(10);
    }

    @Test
    void v2BookSummarisesReviewsAndCategories() {
        Response response = get("/api/v2/books/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(response.<String>read("$.title")).isEqualTo("1984");
        assertThat(response.<Map<String, Object>>read("$.author")).containsOnly(
                Map.entry("id", 1), Map.entry("name", "George Orwell"));
        assertThat(response.<List<String>>read("$.categories")).containsExactly("Classics", "Political");
        assertThat(response.<Integer>read("$.reviewCount")).isEqualTo(2);
        assertThat(response.<Double>read("$.averageRating")).isEqualTo(4.5);
        assertThat(response.body()).doesNotContain("\"reviews\"").doesNotContain("\"books\"");
    }

    @Test
    void v2BookWithoutReviewsHasNoAverage() {
        long id = createBook("Unreviewed", "Horror", 1L);

        Response response = get("/api/v2/books/" + id);

        assertThat(response.<Integer>read("$.reviewCount")).isZero();
        assertThat(response.<Object>read("$.averageRating")).isNull();
    }

    @Test
    void v2MissingBookIs404() {
        Response response = get("/api/v2/books/999");

        assertThat(response.status()).isEqualTo(404);
        assertThat(response.<String>read("$.path")).isEqualTo("/api/v2/books/999");
    }

}
