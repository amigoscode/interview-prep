package com.amigoscode.interview;

import com.amigoscode.interview.review.ReviewController;
import com.amigoscode.interview.review.ReviewService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.data.repository.Repository;

import java.lang.reflect.Field;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 8: ReviewService, ReviewRequest/ReviewResponse DTOs, validation, thin controller. */
class Task8ReviewsTest extends ApiTestBase {

    @Autowired
    ApplicationContext context;

    private long reviewCount() {
        return jdbc.queryForObject("SELECT COUNT(*) FROM reviews", Long.class);
    }

    private void assertRejected(String json, String field) {
        long before = reviewCount();

        Response response = post("/api/reviews/book/1", json);

        assertThat(response.status()).as(response.body()).isEqualTo(400);
        assertThat(response.body().toLowerCase()).contains(field.toLowerCase());
        assertThat(reviewCount()).as("nothing saved").isEqualTo(before);
    }

    @Test
    void createsAReviewAndReturnsTheDto() {
        Response response = post("/api/reviews/book/1", reviewJson("Test User", "Great book!", 5));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.<Integer>read("$.id")).isEqualTo(16);
        assertThat(response.<String>read("$.reviewerName")).isEqualTo("Test User");
        assertThat(response.<String>read("$.content")).isEqualTo("Great book!");
        assertThat(response.<Integer>read("$.rating")).isEqualTo(5);
        assertThat(response.<Integer>read("$.bookId")).isEqualTo(1);
        assertThat(response.<String>read("$.bookTitle")).isEqualTo("1984");
        assertThat(response.<String>read("$.createdAt")).isNotBlank();
    }

    @Test
    void theResponseHasNoNestedEntities() {
        Response response = post("/api/reviews/book/1", reviewJson("Test User", "Great book!", 5));

        assertThat(response.body()).doesNotContain("\"reviews\"").doesNotContain("\"book\"").doesNotContain("\"author\"");
    }

    @Test
    void listingReturnsDtosWithoutNestedEntities() {
        Response response = get("/api/reviews/book/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(items(response)).extracting(review -> review.get("reviewerName"))
                .containsExactlyInAnyOrder("Alice Johnson", "Bob Smith");
        assertThat(response.body()).doesNotContain("\"reviews\"").doesNotContain("\"book\"");
    }

    @Test
    void aCreatedReviewIsListed() {
        post("/api/reviews/book/2", reviewJson("Zed", "Short and sharp.", 4));

        assertThat(items(get("/api/reviews/book/2"))).extracting(review -> review.get("reviewerName"))
                .contains("Zed");
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 5})
    void ratingBoundsAreAccepted(int rating) {
        assertThat(post("/api/reviews/book/1", reviewJson("Ann", "ok", rating)).status()).isEqualTo(201);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, 6, -1, 100})
    void ratingOutsideOneToFiveIsRejected(int rating) {
        assertRejected(reviewJson("Ann", "ok", rating), "rating");
    }

    @Test
    void missingRatingIsRejected() {
        assertRejected(reviewJson("Ann", "ok", null), "rating");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void blankReviewerNameIsRejected(String name) {
        assertRejected(reviewJson(name, "ok", 3), "reviewerName");
    }

    @Test
    void missingReviewerNameIsRejected() {
        assertRejected(reviewJson(null, "ok", 3), "reviewerName");
    }

    @Test
    void contentIsOptional() {
        assertThat(post("/api/reviews/book/1", reviewJson("Ann", null, 3)).status()).isEqualTo(201);
    }

    @Test
    void anIdInTheRequestCannotOverwriteAnExistingReview() {
        Response response = post("/api/reviews/book/2",
                "{\"id\": 1, \"reviewerName\": \"Mallory\", \"content\": \"overwritten\", \"rating\": 1}");

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.<Integer>read("$.id")).isNotEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT reviewer_name FROM reviews WHERE id = 1", String.class))
                .isEqualTo("Alice Johnson");
    }

    @Test
    void reviewForAMissingBookIs404() {
        long before = reviewCount();

        assertThat(post("/api/reviews/book/999", reviewJson("Ann", "ok", 3)).status()).isEqualTo(404);
        assertThat(reviewCount()).isEqualTo(before);
    }

    @Test
    void reviewServiceIsABean() {
        assertThat(context.getBean(ReviewService.class)).isNotNull();
    }

    @Test
    void theControllerDependsOnTheServiceNotOnRepositories() {
        Field[] fields = ReviewController.class.getDeclaredFields();

        assertThat(Arrays.stream(fields).map(Field::getType))
                .contains(ReviewService.class)
                .noneMatch(Repository.class::isAssignableFrom);
    }

}
