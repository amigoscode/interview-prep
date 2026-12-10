package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Task 12: GET /api/books/stats, computed from the seed reviews. */
class Task12StatsTest extends ApiTestBase {

    private Response stats() {
        Response response = get("/api/books/stats");
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return response;
    }

    private static double genreAverage(Response response, String genre) {
        List<Double> values = response.read("$.averageRatingByGenre[?(@.genre == '" + genre + "')].averageRating");
        assertThat(values).as(genre).hasSize(1);
        return ((Number) values.getFirst()).doubleValue();
    }

    @Test
    void topRatedIsTheFiveHighestAverages() {
        Response response = stats();

        // 5.0: To Kill a Mockingbird (2 reviews), Animal Farm (1); then 4.5 (2 reviews each) by title
        assertThat(response.<List<Integer>>read("$.topRated[*].bookId")).containsExactly(5, 2, 1, 7, 3);
        assertThat(response.<List<Double>>read("$.topRated[*].averageRating")).containsExactly(5.0, 5.0, 4.5, 4.5, 4.5);
        assertThat(response.<List<Integer>>read("$.topRated[*].reviewCount")).containsExactly(2, 1, 2, 2, 2);
        assertThat(response.<String>read("$.topRated[0].title")).isEqualTo("To Kill a Mockingbird");
    }

    @Test
    void mostReviewedIsTheFiveHighestCounts() {
        Response response = stats();

        assertThat(response.<List<Integer>>read("$.mostReviewed[*].bookId")).containsExactly(5, 1, 7, 3, 9);
        assertThat(response.<List<Integer>>read("$.mostReviewed[*].reviewCount")).containsOnly(2);
    }

    @Test
    void mostReviewedFollowsNewReviews() {
        createReview(6, 1);
        createReview(6, 1);
        createReview(6, 1);

        Response response = stats();

        assertThat(response.<Integer>read("$.mostReviewed[0].bookId")).isEqualTo(6);
        assertThat(response.<Integer>read("$.mostReviewed[0].reviewCount")).isEqualTo(4);
        assertThat(response.<Double>read("$.mostReviewed[0].averageRating")).isEqualTo(1.5);
        assertThat(response.<List<Integer>>read("$.mostReviewed[*].bookId")).hasSize(5);
    }

    @Test
    void aNewTopBookLeadsTopRated() {
        long book = createBook("Perfect", "Horror", 1L);
        createReview(book, 5);
        createReview(book, 5);
        createReview(book, 5);

        assertThat(stats().<Integer>read("$.topRated[0].bookId")).isEqualTo((int) book);
    }

    @Test
    void booksWithoutReviewsAreNotRated() {
        jdbc.update("DELETE FROM reviews WHERE book_id <> 6");

        Response response = stats();

        assertThat(response.<List<Integer>>read("$.topRated[*].bookId")).containsExactly(6);
        assertThat(response.<List<Integer>>read("$.mostReviewed[*].bookId")).containsExactly(6);
    }

    @Test
    void averageRatingByGenreCoversEveryReviewedGenre() {
        Response response = stats();

        assertThat(response.<List<String>>read("$.averageRatingByGenre[*].genre")).containsExactly(
                "Dystopian", "Fantasy", "Fiction", "Romance", "Satire", "Science Fiction");
        assertThat(genreAverage(response, "Dystopian")).isCloseTo(4.5, within(0.01));
        assertThat(genreAverage(response, "Satire")).isCloseTo(5.0, within(0.01));
    }

    @Test
    void genreAverageIsOverReviewsNotOverBooks() {
        // Fantasy: 5, 4 (book 3) and 4 (book 4) = 13 / 3 = 4.33; the mean of the book averages is 4.25
        Response response = stats();

        assertThat(genreAverage(response, "Fantasy")).isEqualTo(4.33);
        assertThat(response.<List<Integer>>read("$.averageRatingByGenre[?(@.genre == 'Fantasy')].reviewCount"))
                .containsExactly(3);
    }

    @Test
    void emptyStoreGivesEmptyLists() {
        jdbc.update("DELETE FROM reviews");

        Response response = stats();

        assertThat(response.<List<?>>read("$.topRated")).isEmpty();
        assertThat(response.<List<?>>read("$.mostReviewed")).isEmpty();
        assertThat(response.<List<?>>read("$.averageRatingByGenre")).isEmpty();
    }

    @Test
    void statsIsNotMistakenForABookId() {
        assertThat(get("/api/books/stats").status()).isEqualTo(200);
    }

}
