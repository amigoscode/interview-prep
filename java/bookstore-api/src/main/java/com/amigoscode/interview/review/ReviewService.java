package com.amigoscode.interview.review;

import com.amigoscode.interview.book.Book;
import com.amigoscode.interview.book.BookRepository;
import com.amigoscode.interview.config.CacheConfig;
import com.amigoscode.interview.exception.ResourceNotFoundException;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Caching;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;

@Service
@Transactional(readOnly = true)
public class ReviewService {

    private final ReviewRepository reviewRepository;
    private final BookRepository bookRepository;

    public ReviewService(ReviewRepository reviewRepository, BookRepository bookRepository) {
        this.reviewRepository = reviewRepository;
        this.bookRepository = bookRepository;
    }

    public Page<ReviewResponse> getReviewsForBook(Long bookId, Pageable pageable) {
        requireBook(bookId);
        return reviewRepository.findByBookId(bookId, pageable).map(ReviewResponse::from);
    }

    // A cached book embeds its reviews, so a new review evicts that book and every cached page.
    @Transactional
    @Caching(evict = {
            @CacheEvict(cacheNames = CacheConfig.BOOK, key = "#bookId"),
            @CacheEvict(cacheNames = CacheConfig.BOOKS, allEntries = true)
    })
    public ReviewResponse createReview(Long bookId, ReviewRequest request) {
        Book book = requireBook(bookId);
        Review review = new Review();
        review.setReviewerName(request.reviewerName().trim());
        review.setContent(request.content());
        review.setRating(request.rating());
        review.setCreatedAt(LocalDateTime.now());
        review.setBook(book);
        return ReviewResponse.from(reviewRepository.save(review));
    }

    private Book requireBook(Long bookId) {
        return bookRepository.findById(bookId)
                .orElseThrow(() -> new ResourceNotFoundException("Book", bookId));
    }

}
