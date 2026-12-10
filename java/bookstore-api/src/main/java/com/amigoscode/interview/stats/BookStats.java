package com.amigoscode.interview.stats;

import java.util.List;

/**
 * GET /api/books/stats.
 *
 * @param topRated             the 5 books with the highest average rating (books without reviews
 *                             have no average, so they are left out)
 * @param mostReviewed         the 5 books with the most reviews
 * @param averageRatingByGenre one entry per genre that has reviews, averaged over its reviews
 */
public record BookStats(
        List<BookRating> topRated,
        List<BookRating> mostReviewed,
        List<GenreRating> averageRatingByGenre) {

    public record BookRating(Long bookId, String title, double averageRating, long reviewCount) {
    }

    public record GenreRating(String genre, double averageRating, long reviewCount) {
    }

}
