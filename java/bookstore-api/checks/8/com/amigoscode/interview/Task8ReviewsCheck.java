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

/** Task 8: ReviewService, request/response DTOs, validation and a thin ReviewController. */
class Task8ReviewsCheck extends CheckBase {

    @Autowired
    ApplicationContext context;

    private void assertRejected(String json, String field) {
        long before = count("SELECT COUNT(*) FROM reviews");

        Response response = post("/api/reviews/book/1", json);

        assertThat(response.status()).as(response.body()).isEqualTo(400);
        assertThat(response.body().toLowerCase()).as("the error names the field").contains(field.toLowerCase());
        assertThat(count("SELECT COUNT(*) FROM reviews")).as("nothing saved").isEqualTo(before);
    }

    @Test
    void createsAReviewAndReturnsIt() {
        Response response = post("/api/reviews/book/1", reviewJson("Test User", "Great book!", 5));

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.<Integer>read("$.id")).isGreaterThan(15);
        assertThat(response.<String>read("$.reviewerName")).isEqualTo("Test User");
        assertThat(response.<String>read("$.content")).isEqualTo("Great book!");
        assertThat(response.<Integer>read("$.rating")).isEqualTo(5);
    }

    @Test
    void theResponseHasNoCircularReference() {
        Response response = post("/api/reviews/book/1", reviewJson("Test User", "Great book!", 5));

        assertThat(response.body()).as("no book -> reviews -> book loop").doesNotContain("\"reviews\"");
    }

    @Test
    void listingStillWorksWithoutCircularReferences() {
        Response response = get("/api/reviews/book/1");

        assertThat(response.status()).isEqualTo(200);
        assertThat(items(response)).extracting(review -> review.get("reviewerName"))
                .containsExactlyInAnyOrder("Alice Johnson", "Bob Smith");
        assertThat(response.body()).doesNotContain("\"reviews\"");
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
    void anIdInTheRequestCannotOverwriteAnExistingReview() {
        Response response = post("/api/reviews/book/2",
                "{\"id\": 1, \"reviewerName\": \"Mallory\", \"content\": \"overwritten\", \"rating\": 1}");

        assertThat(response.status()).isEqualTo(201);
        assertThat(response.<Integer>read("$.id")).isNotEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT reviewer_name FROM reviews WHERE id = 1", String.class))
                .isEqualTo("Alice Johnson");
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
