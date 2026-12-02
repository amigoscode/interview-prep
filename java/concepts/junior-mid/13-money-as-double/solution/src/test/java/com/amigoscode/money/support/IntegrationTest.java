package com.amigoscode.money.support;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneOffset;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcPrint;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.cfg.JsonNodeFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Base class for the *IT tests. They start the real application against a real Postgres started by
 * Testcontainers (Docker must be running), because a double precision column only behaves like a
 * double precision column in a real database. One container is shared by every test class.
 *
 * The tests talk to the application the way a client does: JSON over HTTP (MockMvc), and they read
 * the table with plain SQL. So they do not care whether a field in your code is a double or a
 * BigDecimal: only what goes over the wire and what lands in the database counts.
 */
@SpringBootTest(properties = "spring.main.banner-mode=off")
// print = NONE: ./check prints one line per criterion, not every request and response.
@AutoConfigureMockMvc(print = MockMvcPrint.NONE)
@Import(IntegrationTest.TestBeans.class)
public abstract class IntegrationTest {

    /** "Today" for every test, so the daily total never depends on the clock. */
    protected static final LocalDate TODAY = LocalDate.of(2026, 3, 2);

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    /** Reads JSON numbers as BigDecimal with every digit the server sent: 100.00 stays 100.00. */
    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
            .disable(JsonNodeFeature.STRIP_TRAILING_BIGDECIMAL_ZEROES)
            .build();

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @TestConfiguration
    static class TestBeans {

        @Bean
        @Primary
        Clock fixedClock() {
            return Clock.fixed(TODAY.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC);
        }
    }

    /** A response: the status, the body as text, and the body parsed. */
    public record Reply(int status, String body, JsonNode json) {

        public JsonNode get(String field) {
            return json.get(field);
        }
    }

    @Autowired
    protected MockMvc mvc;

    @Autowired
    protected JdbcTemplate jdbc;

    @BeforeEach
    void emptyTable() {
        jdbc.execute("truncate table payment restart identity");
    }

    protected Reply post(String path, String json) {
        return send(MockMvcRequestBuilders.post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected Reply get(String path) {
        return send(MockMvcRequestBuilders.get(path));
    }

    /** Captures a payment of this amount, written into the JSON as it is: {"amount":"0.10"} or {"amount":0.10}. */
    protected Reply capture(String jsonAmount) {
        return post("/api/payments", "{\"amount\":" + jsonAmount + "}");
    }

    /** An amount from the JSON, whether the server sent it as a number (0.1) or as a string ("0.10"). */
    protected static BigDecimal amount(JsonNode node) {
        if (node == null || node.isNull()) {
            return null;
        }
        return node.isNumber() ? node.decimalValue() : new BigDecimal(node.asString());
    }

    private Reply send(RequestBuilder request) {
        try {
            MockHttpServletResponse response = mvc.perform(request).andReturn().getResponse();
            String body = response.getContentAsString(StandardCharsets.UTF_8);
            return new Reply(response.getStatus(), body, body.isBlank() ? null : JSON.readTree(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
