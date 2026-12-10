package com.amigoscode.interview.stats;

import com.amigoscode.interview.review.Review;
import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import java.util.List;

/**
 * Aggregates computed by the database (GROUP BY), not by loading every review into memory.
 * Ties are broken on purpose so the answer is stable: more reviews first (more evidence), then
 * title, then id.
 */
interface StatsRepository extends Repository<Review, Long> {

    @Query("""
            select new com.amigoscode.interview.stats.StatsRepository$Row(b.id, b.title, avg(r.rating), count(r))
            from Review r join r.book b
            group by b.id, b.title
            order by avg(r.rating) desc, count(r) desc, b.title asc, b.id asc
            """)
    List<Row> topRated(Limit limit);

    @Query("""
            select new com.amigoscode.interview.stats.StatsRepository$Row(b.id, b.title, avg(r.rating), count(r))
            from Review r join r.book b
            group by b.id, b.title
            order by count(r) desc, avg(r.rating) desc, b.title asc, b.id asc
            """)
    List<Row> mostReviewed(Limit limit);

    @Query("""
            select new com.amigoscode.interview.stats.StatsRepository$GenreRow(b.genre, avg(r.rating), count(r))
            from Review r join r.book b
            where b.genre is not null
            group by b.genre
            order by b.genre asc
            """)
    List<GenreRow> byGenre();

    record Row(Long bookId, String title, Double averageRating, Long reviewCount) {
    }

    record GenreRow(String genre, Double averageRating, Long reviewCount) {
    }

}
