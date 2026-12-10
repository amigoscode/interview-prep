package com.amigoscode.interview;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 12: GET /api/books/stats returns
 * {"topRated": [...], "mostReviewed": [...], "averageRatingByGenre": [...]}, where a book entry has
 * "bookId", "averageRating" and "reviewCount", and a genre entry has "genre" and "averageRating".
 * Ties in the seed data may come in any order, so the checks only fix what is not a tie.
 */
class Task12StatsCheck extends CheckBase {

    private Response stats() {
        Response response = get("/api/books/stats");
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        return response;
    }

    private static List<Double> doubles(Response response, String path) {
        List<Number> values = response.read(path);
        return values.stream().map(Number::doubleValue).toList();
    }

    private static List<Integer> bookIds(Response response, String list) {
        List<Number> values = response.read("$." + list + "[*].bookId");
        return values.stream().map(Number::intValue).toList();
    }

    @Test
    void topRatedIsTheFiveHighestAverages() {
        Response response = stats();
        List<Integer> ids = bookIds(response, "topRated");
        List<Double> averages = doubles(response, "$.topRated[*].averageRating");

        assertThat(ids).hasSize(5);
        // 5.0: books 2 and 5; then 4.5: books 1, 3, 7 and 9 (three of them fit)
        assertThat(ids.subList(0, 2)).containsExactlyInAnyOrder(2, 5);
        assertThat(ids.subList(2, 5)).isSubsetOf(1, 3, 7, 9);
        assertThat(averages.get(0)).isCloseTo(5.0, within(0.01));
        assertThat(averages.get(1)).isCloseTo(5.0, within(0.01));
        assertThat(averages.subList(2, 5)).allSatisfy(average -> assertThat(average).isCloseTo(4.5, within(0.01)));
    }

    @Test
    void mostReviewedStartsWithTheBooksWithTheMostReviews() {
        Response response = stats();
        List<Integer> ids = bookIds(response, "mostReviewed");
        List<Double> counts = doubles(response, "$.mostReviewed[*].reviewCount");

        assertThat(ids.size()).isGreaterThanOrEqualTo(5);
        assertThat(ids.subList(0, 5)).containsExactlyInAnyOrder(1, 3, 5, 7, 9);
        assertThat(counts.subList(0, 5)).containsOnly(2.0);
        assertThat(counts).isSortedAccordingTo((a, b) -> Double.compare(b, a));
    }

    @Test
    void mostReviewedFollowsNewReviews() {
        insertReview(6, 1);
        insertReview(6, 1);
        insertReview(6, 1);

        Response response = stats();

        assertThat(bookIds(response, "mostReviewed").getFirst()).isEqualTo(6);
        assertThat(doubles(response, "$.mostReviewed[*].reviewCount").getFirst()).isEqualTo(4.0);
    }

    @Test
    void aBookWithOnlyFiveStarReviewsIsTopRated() {
        long book = insertBook("Perfect", "Horror", 1);
        insertReview(book, 5);
        insertReview(book, 5);
        insertReview(book, 5);

        assertThat(bookIds(stats(), "topRated")).contains((int) book);
    }

    @Test
    void averageRatingByGenreCoversEveryGenre() {
        Response response = stats();
        List<Map<String, Object>> genres = response.read("$.averageRatingByGenre");

        assertThat(genres).extracting(genre -> genre.get("genre")).containsExactlyInAnyOrder(
                "Dystopian", "Fantasy", "Fiction", "Romance", "Satire", "Science Fiction");
    }

    @Test
    void averageRatingOfAOneBookGenre() {
        Response response = stats();

        assertThat(doubles(response, "$.averageRatingByGenre[?(@.genre == 'Dystopian')].averageRating"))
                .singleElement().satisfies(average -> assertThat(average).isCloseTo(4.5, within(0.01)));
        assertThat(doubles(response, "$.averageRatingByGenre[?(@.genre == 'Satire')].averageRating"))
                .singleElement().satisfies(average -> assertThat(average).isCloseTo(5.0, within(0.01)));
    }

}
