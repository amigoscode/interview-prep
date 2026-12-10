package com.amigoscode.interview;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.ServletException;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import javax.sql.DataSource;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

/**
 * Base for the API tests: the real Spring context and H2, the seed data from data.sql restored
 * before every test (so a test that deletes user 1 doesn't break the next one), and small helpers
 * that return the status and body of a request.
 *
 * <p>No @Transactional rollback on purpose: with it, a DELETE that breaks a foreign key is never
 * flushed inside the request, so the 500 a real client gets would be hidden.
 */
@SpringBootTest
@AutoConfigureMockMvc
public abstract class ApiTestSupport {

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    protected record Response(int status, String body) {

        public <T> T read(String jsonPath) {
            return JsonPath.read(body, jsonPath);
        }

        /** The todos in a list response, or in the "content" of a page. */
        public List<Map<String, Object>> items() {
            Object root = JsonPath.read(body, "$");
            return root instanceof List<?> ? JsonPath.read(body, "$") : JsonPath.read(body, "$.content");
        }

        public List<Integer> ids() {
            return items().stream().map(item -> (Integer) item.get("id")).toList();
        }
    }

    @BeforeEach
    void restoreSeedData() {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        jdbc.execute("TRUNCATE TABLE comments");
        jdbc.execute("TRUNCATE TABLE todos");
        jdbc.execute("TRUNCATE TABLE users");
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
    }

    protected Response getJson(String path) {
        return perform(get(path));
    }

    protected Response postJson(String path, String json) {
        return perform(post(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected Response putJson(String path, String json) {
        return perform(put(path).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    protected Response patchJson(String path) {
        return perform(patch(path));
    }

    protected Response deleteJson(String path) {
        return perform(delete(path));
    }

    /** Runs the request; an exception nobody handled becomes a 500, as a real server would send. */
    protected Response perform(MockHttpServletRequestBuilder request) {
        try {
            MockHttpServletResponse response = mockMvc.perform(request).andReturn().getResponse();
            return new Response(response.getStatus(), response.getContentAsString(StandardCharsets.UTF_8));
        } catch (ServletException unhandled) {
            return new Response(500, "");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** How many SQL statements Hibernate prepared while the action ran. */
    protected long countQueries(Runnable action) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        action.run();
        long count = statistics.getPrepareStatementCount();
        statistics.setStatisticsEnabled(false);
        return count;
    }

    protected static String todoJson(String title, String priority) {
        return """
                {"title": %s, "description": "d", "priority": %s, "dueDate": "2030-01-01", "user": {"id": 1}}
                """.formatted(quote(title), quote(priority));
    }

    protected static String quote(String value) {
        return value == null ? "null" : "\"" + value + "\"";
    }

}
