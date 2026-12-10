package com.amigoscode.interview;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import jakarta.servlet.ServletException;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;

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
 * Base for the official checks: your app with its real Spring context and H2, driven through
 * MockMvc. Before every check the seed data from data.sql is restored, so a check that deletes
 * user 1 doesn't affect the next one. An exception your code doesn't handle counts as a 500,
 * as it would for a real client.
 */
@SpringBootTest
public abstract class CheckApi {

    @Autowired
    private WebApplicationContext context;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    private MockMvc mockMvc;

    protected record Response(int status, String body) {

        public <T> T read(String jsonPath) {
            return JsonPath.read(body, jsonPath);
        }

        /** The todos of a list response, or of the "content" of a page. */
        public List<Map<String, Object>> items() {
            Object root = JsonPath.read(body, "$");
            return root instanceof List<?> ? JsonPath.read(body, "$") : JsonPath.read(body, "$.content");
        }

        public List<Integer> ids() {
            return items().stream().map(item -> ((Number) item.get("id")).intValue()).toList();
        }

        /** The first value of a key anywhere in the body, e.g. totalElements at the top or under "page". */
        public Object find(String key) {
            List<Object> found = JsonPath.read(body, "$.." + key);
            return found.isEmpty() ? null : found.getFirst();
        }

        public boolean isError() {
            return status >= 400;
        }
    }

    @BeforeEach
    void restoreSeedData() {
        mockMvc = MockMvcBuilders.webAppContextSetup(context).build();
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

    /** Every todo, read through GET /api/todos (a list, or the content of the first page). */
    protected List<Map<String, Object>> allTodos() {
        return getJson("/api/todos").items();
    }

    protected Map<String, Object> todoFromList(int id) {
        return allTodos().stream()
                .filter(todo -> ((Number) todo.get("id")).intValue() == id)
                .findFirst()
                .orElseThrow(() -> new AssertionError("todo " + id + " is not in GET /api/todos"));
    }

    /** How many SQL statements Hibernate prepared while the action ran. */
    protected long countQueries(Runnable action) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        try {
            action.run();
            return statistics.getPrepareStatementCount();
        } finally {
            statistics.setStatisticsEnabled(false);
        }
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
