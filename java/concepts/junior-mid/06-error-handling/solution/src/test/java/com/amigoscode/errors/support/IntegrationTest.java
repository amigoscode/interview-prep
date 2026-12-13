package com.amigoscode.errors.support;

import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They start the real application on a random port, against a real
 * Postgres started by Testcontainers (Docker must be running), and talk to it over HTTP like any
 * client would. One container and one application are shared by every test class.
 *
 * Every test starts from the five orders of seed.sql:
 * 1 PO-1001, 2 PO-1002 PENDING | 3 PO-1003, 4 PO-1004 PAID | 5 PO-1005 SHIPPED
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "spring.main.banner-mode=off")
public abstract class IntegrationTest {

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    /** A complete, valid body for POST /api/orders: 2 x MOUSE and 1 x KEYBOARD, 90.00. */
    protected static final String VALID_ORDER = """
            {"customer": "Nina Patel", "reference": "PO-2001",
             "address": {"street": "8 Queen Square", "city": "Bath", "postcode": "BA1 2HN"},
             "lines": [{"product": "MOUSE", "quantity": 2}, {"product": "KEYBOARD", "quantity": 1}]}
            """;

    /** What no error body may contain: class names, stack frames, SQL. */
    protected static final String[] INTERNALS = {
            "exception", "java.", "com.amigoscode", "org.springframework", "org.hibernate", "trace",
            "insert into", "duplicate key", "orders_reference_key", "sqlstate"};

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private Environment environment;

    protected Api api;

    @BeforeEach
    void fiveKnownOrders() {
        new ResourceDatabasePopulator(new ClassPathResource("seed.sql")).execute(dataSource);
        api = new Api("http://localhost:" + environment.getProperty("local.server.port"));
    }

    protected String statusOf(long id) {
        return jdbc.queryForObject("select status from orders where id = ?", String.class, id);
    }

    protected int orderRows() {
        return jdbc.queryForObject("select count(*) from orders", Integer.class);
    }
}
