package com.amigoscode.interview.stats;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;

@Service
@Transactional(readOnly = true)
public class StatsService {

    static final int TOP = 5;

    private final StatsRepository statsRepository;

    public StatsService(StatsRepository statsRepository) {
        this.statsRepository = statsRepository;
    }

    public BookStats getStats() {
        return new BookStats(
                statsRepository.topRated(Limit.of(TOP)).stream().map(StatsService::toBookRating).toList(),
                statsRepository.mostReviewed(Limit.of(TOP)).stream().map(StatsService::toBookRating).toList(),
                statsRepository.byGenre().stream()
                        .map(row -> new BookStats.GenreRating(row.genre(), round(row.averageRating()), row.reviewCount()))
                        .toList());
    }

    private static BookStats.BookRating toBookRating(StatsRepository.Row row) {
        return new BookStats.BookRating(row.bookId(), row.title(), round(row.averageRating()), row.reviewCount());
    }

    /** Two decimals for display: 4.333... becomes 4.33. */
    static double round(Double value) {
        return BigDecimal.valueOf(value).setScale(2, RoundingMode.HALF_UP).doubleValue();
    }

}
