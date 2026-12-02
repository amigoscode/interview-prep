package com.amigoscode.authz.support;

import com.amigoscode.authz.login.UserAccounts;
import com.amigoscode.authz.login.UserAccounts.UserAccount;
import com.amigoscode.authz.security.JwtProperties;
import com.amigoscode.authz.security.TokenService;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for the *IT tests. They start the real application on a free port, against a real
 * Postgres started by Testcontainers (Docker must be running), and send it real HTTP requests with
 * real tokens. One container is shared by every test class.
 *
 * <p>Every test starts from src/main/resources/reset.sql: invoices 1 to 3 belong to merchant-a
 * (alice), invoices 4 to 6 to merchant-b (bob). admin works for "platform" and has the ADMIN role.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "spring.main.banner-mode=off")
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
    protected JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private JwtProperties jwtProperties;

    @Autowired
    private TokenService tokenService;

    @Autowired
    private UserAccounts users;

    @Value("${local.server.port}")
    private int port;

    protected Api api;

    protected Tokens tokens;

    @BeforeEach
    void startingData() {
        new ResourceDatabasePopulator(new ClassPathResource("reset.sql")).execute(dataSource);
        api = new Api(port);
        tokens = new Tokens(jwtProperties);
    }

    /** The token POST /login would give this user, made by the application's own TokenService. */
    protected String tokenFor(String username) {
        UserAccount user = users.find(username).orElseThrow();
        return tokenService.issue(user.username(), user.merchantId(), user.roles()).value();
    }

    /** The merchant an invoice belongs to, straight from the database, or null when it does not exist. */
    protected String merchantOf(long invoiceId) {
        return jdbc.query("select merchant_id from invoice where id = ?", (row, n) -> row.getString(1), invoiceId)
                .stream().findFirst().orElse(null);
    }

    protected long amountOf(long invoiceId) {
        return jdbc.queryForObject("select amount_cents from invoice where id = ?", Long.class, invoiceId);
    }

    protected int invoicesOf(String merchantId) {
        return jdbc.queryForObject("select count(*) from invoice where merchant_id = ?", Integer.class, merchantId);
    }
}
