package com.amigoscode.realdb.support;

import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * One real Postgres for the whole test run. Every test class that needs a database extends this
 * class, whatever kind of test it is (@DataJpaTest, @SpringBootTest).
 *
 * <ul>
 *   <li>The container is a static field, started once in a static block. It is not a JUnit
 *       {@code @Container}, so it is not stopped after each test class: it lives until the JVM ends,
 *       and Testcontainers removes it then.</li>
 *   <li>{@code @ServiceConnection} tells Spring Boot to take the URL, user and password from it. It
 *       also stops {@code @DataJpaTest} from swapping it for an embedded database.</li>
 *   <li>Every subclass declares the same container in the same place, so Spring's context cache can
 *       give all @DataJpaTest classes one context, and all @SpringBootTest classes another.</li>
 *   <li>The schema comes from the Flyway migrations in src/main/resources/db/migration, exactly as
 *       in production.</li>
 * </ul>
 */
public abstract class PostgresTest {

    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @Autowired
    private DataSource dataSource;

    /**
     * Every test starts from empty tables, whatever ran before it. A rollback only cleans up after the
     * test it belongs to: it cannot remove what an HTTP test committed. Ids keep counting up, on purpose:
     * no test may depend on their values. Inside a @DataJpaTest the TRUNCATE is rolled back with the rest.
     */
    @BeforeEach
    void startFromEmptyTables() {
        new JdbcTemplate(dataSource).execute("truncate table book, subscriber");
    }
}
