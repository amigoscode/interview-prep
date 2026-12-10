package com.amigoscode.interview.book.v2;

import com.amigoscode.interview.book.Book;
import com.amigoscode.interview.category.Category;
import com.amigoscode.interview.review.Review;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;

/**
 * Version 2 of a book: a flat DTO. Reviews are summarised (count and average) instead of embedded,
 * the author is an id and a name, categories are names. The entity can change without breaking it.
 */
public record BookResponse(
        Long id,
        String title,
        String isbn,
        String genre,
        BigDecimal price,
        LocalDate publishedDate,
        AuthorSummary author,
        List<String> categories,
        int reviewCount,
        Double averageRating) {

    public record AuthorSummary(Long id, String name) {
    }

    static BookResponse from(Book book) {
        List<Integer> ratings = book.getReviews().stream()
                .map(Review::getRating)
                .filter(Objects::nonNull)
                .toList();
        Double average = ratings.isEmpty() ? null : BigDecimal.valueOf(
                        ratings.stream().mapToInt(Integer::intValue).average().orElseThrow())
                .setScale(2, RoundingMode.HALF_UP).doubleValue();
        return new BookResponse(
                book.getId(),
                book.getTitle(),
                book.getIsbn(),
                book.getGenre(),
                book.getPrice(),
                book.getPublishedDate(),
                book.getAuthor() == null ? null
                        : new AuthorSummary(book.getAuthor().getId(), book.getAuthor().getName()),
                book.getCategories().stream().map(Category::getName).toList(),
                book.getReviews().size(),
                average);
    }

}
