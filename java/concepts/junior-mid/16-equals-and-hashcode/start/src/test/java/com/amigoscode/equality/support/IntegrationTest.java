package com.amigoscode.equality.support;

import com.amigoscode.equality.db.ShopData;
import com.amigoscode.equality.order.OrderService;
import com.amigoscode.equality.product.ProductRepository;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They run real Hibernate against a real Postgres started by
 * Testcontainers (Docker must be running), because proxies, lazy loading and generated ids only
 * behave like this with a real persistence context. One container is shared by every test class.
 *
 * <p>The tests are not @Transactional on purpose: each one says where its transactions start and
 * end with {@code inTransaction(...)}, because what equals does depends on it.
 */
@SpringBootTest(properties = "spring.main.banner-mode=off")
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

    @Autowired
    protected OrderService orderService;

    @Autowired
    protected ProductRepository products;

    @Autowired
    protected EntityManager em;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @BeforeEach
    void freshShop() {
        ShopData.reset(jdbc);
    }

    /** Runs the work in one new transaction, and returns what it returns. */
    protected <T> T inTransaction(java.util.function.Supplier<T> work) {
        return transactions.execute(status -> work.get());
    }

    protected void inTransaction(Runnable work) {
        transactions.executeWithoutResult(status -> work.run());
    }

    protected int lineItemRows() {
        return jdbc.queryForObject("select count(*) from line_item", Integer.class);
    }

    protected long productId(String sku) {
        return jdbc.queryForObject("select id from product where sku = ?", Long.class, sku);
    }
}
