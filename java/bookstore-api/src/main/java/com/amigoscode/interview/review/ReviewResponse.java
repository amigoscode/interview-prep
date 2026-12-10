package com.amigoscode.interview.review;

import java.time.LocalDateTime;

/** What a client gets back. Refers to the book by id and title only: no entity graph, no loop. */
public record ReviewResponse(
        Long id,
        Long bookId,
        String bookTitle,
        String reviewerName,
        String content,
        Integer rating,
        LocalDateTime createdAt) {

    static ReviewResponse from(Review review) {
        return new ReviewResponse(
                review.getId(),
                review.getBook().getId(),
                review.getBook().getTitle(),
                review.getReviewerName(),
                review.getContent(),
                review.getRating(),
                review.getCreatedAt());
    }

}
