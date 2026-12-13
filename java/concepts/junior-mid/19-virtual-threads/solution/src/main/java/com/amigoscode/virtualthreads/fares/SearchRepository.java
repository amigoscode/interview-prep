package com.amigoscode.virtualthreads.fares;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Saves every search, with the thread that served it. */
@Repository
public class SearchRepository {

    private final JdbcTemplate jdbc;

    public SearchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void save(FareQuote quote) {
        jdbc.update("""
                insert into fare_search (route, airline, price, currency, served_by, virtual)
                values (?, ?, ?, ?, ?, ?)
                """, quote.route(), quote.airline(), quote.price(), quote.currency(), quote.servedBy(), quote.virtual());
    }
}
