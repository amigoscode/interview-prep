package com.amigoscode.realdb.check.support;

import com.amigoscode.realdb.catalogue.Book;
import com.amigoscode.realdb.catalogue.CatalogueService;
import com.amigoscode.realdb.subscription.SubscriptionService;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Base class for the checks that ask "does the code in src/main work on real Postgres?". It runs the
 * whole application, with the Flyway migrations, against the checks' own Postgres, the way production
 * would. It does not look at your tests at all.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = "spring.main.banner-mode=off")
public abstract class ProductionTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> CheckPostgres.container().getJdbcUrl());
        registry.add("spring.datasource.username", () -> CheckPostgres.container().getUsername());
        registry.add("spring.datasource.password", () -> CheckPostgres.container().getPassword());
    }

    @Autowired
    protected CatalogueService catalogue;

    @Autowired
    protected SubscriptionService subscriptions;

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void emptyDatabase() {
        jdbc.execute("truncate table book, subscriber restart identity");
    }

    protected static List<String> titles(List<Book> books) {
        return books.stream().map(Book::getTitle).toList();
    }

    /** Runs the action, and turns an exception into a failure that quotes the database's own words. */
    protected static <T> T expectNoError(String what, java.util.function.Supplier<T> action) {
        try {
            return action.get();
        } catch (RuntimeException e) {
            Throwable deepest = e;
            while (deepest.getCause() != null && deepest.getCause() != deepest) {
                deepest = deepest.getCause();
            }
            String message = String.valueOf(deepest.getMessage());
            throw new AssertionError(what + " failed on Postgres:\n" + message.lines().findFirst().orElse(message));
        }
    }
}
