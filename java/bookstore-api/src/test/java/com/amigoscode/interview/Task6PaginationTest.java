package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 6: page, size and sort on GET /api/books and GET /api/reviews/book/{bookId}. */
class Task6PaginationTest extends ApiTestBase {

    private Response ok(String path) {
        Response response = get(path);
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return response;
    }

    @Test
    void booksAreAPageWithMetadata() {
        Response response = ok("/api/books");

        assertThat(isPage(response)).isTrue();
        assertThat(items(response)).hasSize(10);
        assertThat(pageNumber(response, "totalElements")).isEqualTo(10);
        assertThat(pageNumber(response, "totalPages")).isEqualTo(1);
        assertThat(pageNumber(response, "number")).isZero();
        assertThat(pageNumber(response, "size")).isEqualTo(10);
    }

    @Test
    void theStableJsonShapeIsUsed() {
        Response response = ok("/api/books");

        assertThat(response.<Integer>read("$.page.totalElements")).isEqualTo(10);
        assertThat(response.<Integer>read("$.page.totalPages")).isEqualTo(1);
        assertThat(response.<Integer>read("$.page.number")).isZero();
    }

    @Test
    void defaultPageSizeIsTen() {
        createBook("Eleventh", "Horror", 1L);

        Response response = ok("/api/books");

        assertThat(items(response)).hasSize(10);
        assertThat(pageNumber(response, "totalElements")).isEqualTo(11);
        assertThat(pageNumber(response, "totalPages")).isEqualTo(2);
    }

    @Test
    void theSecondDefaultPageHasTheRest() {
        long id = createBook("Eleventh", "Horror", 1L);

        Response response = ok("/api/books?page=1");

        assertThat(ids(response)).containsExactly((int) id);
        assertThat(pageNumber(response, "number")).isEqualTo(1);
    }

    @Test
    void pageAndSizeSelectASlice() {
        Response response = ok("/api/books?page=1&size=3&sort=id");

        assertThat(ids(response)).containsExactly(4, 5, 6);
        assertThat(pageNumber(response, "number")).isEqualTo(1);
        assertThat(pageNumber(response, "size")).isEqualTo(3);
        assertThat(pageNumber(response, "totalPages")).isEqualTo(4);
        assertThat(pageNumber(response, "totalElements")).isEqualTo(10);
    }

    @Test
    void theLastPageCanBePartial() {
        assertThat(ids(ok("/api/books?page=3&size=3&sort=id"))).containsExactly(10);
    }

    @Test
    void aPageAfterTheLastIsEmptyButKeepsTheTotals() {
        Response response = ok("/api/books?page=5&size=3");

        assertThat(items(response)).isEmpty();
        assertThat(pageNumber(response, "totalElements")).isEqualTo(10);
    }

    @Test
    void sortsByAFieldAndDirection() {
        assertThat(titles(ok("/api/books?sort=price,desc&size=1"))).containsExactly("Go Set a Watchman");
        assertThat(titles(ok("/api/books?sort=title,asc&size=2"))).containsExactly("1984", "Animal Farm");
        assertThat(titles(ok("/api/books?sort=publishedDate&size=1"))).containsExactly("Sense and Sensibility");
    }

    @Test
    void sortingByAnUnknownFieldIsABadRequest() {
        Response response = get("/api/books?sort=nope");

        assertThat(response.status()).isEqualTo(400);
        assertThat(response.<String>read("$.message")).contains("nope");
    }

    @Test
    void reviewsAreAPageWithMetadata() {
        Response response = ok("/api/reviews/book/1");

        assertThat(isPage(response)).isTrue();
        assertThat(items(response)).hasSize(2);
        assertThat(pageNumber(response, "totalElements")).isEqualTo(2);
        assertThat(pageNumber(response, "totalPages")).isEqualTo(1);
        assertThat(pageNumber(response, "number")).isZero();
    }

    @Test
    void reviewsHonourPageAndSize() {
        Response response = ok("/api/reviews/book/1?size=1&page=1");

        assertThat(items(response)).hasSize(1);
        assertThat(pageNumber(response, "totalElements")).isEqualTo(2);
        assertThat(pageNumber(response, "totalPages")).isEqualTo(2);
        assertThat(pageNumber(response, "number")).isEqualTo(1);
    }

    @Test
    void reviewsDefaultPageSizeIsTen() {
        for (int i = 0; i < 11; i++) {
            createReview(6, 4);
        }

        Response response = ok("/api/reviews/book/6");

        assertThat(items(response)).hasSize(10);
        assertThat(pageNumber(response, "totalElements")).isEqualTo(12);
        assertThat(pageNumber(response, "totalPages")).isEqualTo(2);
    }

    @Test
    void reviewsSort() {
        List<Map<String, Object>> ascending = items(ok("/api/reviews/book/1?sort=rating,asc"));
        List<Map<String, Object>> descending = items(ok("/api/reviews/book/1?sort=rating,desc"));

        assertThat(ascending).extracting(review -> review.get("rating")).containsExactly(4, 5);
        assertThat(descending).extracting(review -> review.get("rating")).containsExactly(5, 4);
    }

    @Test
    void reviewsOfABookWithoutReviewsIsAnEmptyPage() {
        long book = createBook("No reviews yet", "Horror", 1L);

        Response response = ok("/api/reviews/book/" + book);

        assertThat(items(response)).isEmpty();
        assertThat(pageNumber(response, "totalElements")).isZero();
    }

    @Test
    void reviewsOfAMissingBookIs404() {
        assertThat(get("/api/reviews/book/999").status()).isEqualTo(404);
    }

}
