package com.amigoscode.batching.support;

import com.amigoscode.batching.db.ManagedEntities;
import com.amigoscode.batching.db.Recording;
import com.amigoscode.batching.db.SqlRecorder;
import com.amigoscode.batching.price.PriceChangeRepository;
import com.amigoscode.batching.price.PriceHistory;
import com.amigoscode.batching.product.JdbcProductImporter;
import com.amigoscode.batching.product.ProductImporter;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They run the real application against a real Postgres started by
 * Testcontainers (Docker must be running), because how many round trips an import makes is decided
 * by Hibernate, the mapping and the JDBC driver together, and no mock can tell you that. One
 * container is shared by every test class.
 *
 * <p>The tests never measure time. They count: round trips to the database (SqlRecorder), statements
 * Postgres executed (pg_stat_statements), entities in the persistence context (ManagedEntities) and
 * rows in the tables.
 */
@SpringBootTest(properties = "spring.main.banner-mode=off")
public abstract class IntegrationTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine")
            .withCommand("postgres", "-c", "fsync=off", "-c", "shared_preload_libraries=pg_stat_statements");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", () -> POSTGRES.getJdbcUrl() + DriverOptions.fromApplicationProperties());
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    protected ProductImporter productImporter;

    @Autowired
    protected JdbcProductImporter jdbcImporter;

    @Autowired
    protected PriceHistory priceHistory;

    @Autowired
    protected PriceChangeRepository priceChanges;

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void emptyTables() {
        jdbc.execute("truncate table stock_level, product, price_change");
    }

    /** Runs the work and returns every round trip it made to Postgres. */
    protected Recording record(Runnable work) {
        ManagedEntities.reset();
        SqlRecorder.start();
        try {
            work.run();
        } catch (RuntimeException e) {
            SqlRecorder.stop();
            throw e;
        }
        return SqlRecorder.stop();
    }

    /** Runs the work and returns what Postgres itself executed while it ran (pg_stat_statements). */
    protected ServerSide.Executed onTheServer(Runnable work) {
        return ServerSide.during(jdbc, work);
    }

    protected long count(String table) {
        return jdbc.queryForObject("select count(*) from " + table, Long.class);
    }
}
