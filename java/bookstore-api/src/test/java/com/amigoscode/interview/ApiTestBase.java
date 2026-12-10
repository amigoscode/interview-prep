package com.amigoscode.interview;

import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;

import javax.sql.DataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Real HTTP against the app on a random port, so responses are exactly what a client sees
 * (including Spring Boot's own error page when nothing handles an exception).
 * <p>
 * Before every test the database goes back to the seed data in data.sql and every cache is
 * cleared, so tests never depend on each other or on their order. No @Transactional on purpose:
 * a rolled-back test transaction never flushes, which would hide foreign-key errors (Task 3).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class ApiTestBase {

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Autowired
    ObjectProvider<CacheManager> cacheManagers;

    @BeforeEach
    void resetToSeedData() {
        resetToSeedData(jdbc, dataSource, cacheManagers);
    }

    /** Empties every table, reloads data.sql and clears every cache. */
    static void resetToSeedData(JdbcTemplate jdbc, DataSource dataSource, ObjectProvider<CacheManager> cacheManagers) {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        List<String> tables = jdbc.queryForList(
                "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_TYPE = 'BASE TABLE'",
                String.class);
        tables.forEach(table -> jdbc.execute("TRUNCATE TABLE \"" + table + "\" RESTART IDENTITY"));
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
        clearCaches(cacheManagers);
    }

    protected void clearCaches() {
        clearCaches(cacheManagers);
    }

    static void clearCaches(ObjectProvider<CacheManager> cacheManagers) {
        cacheManagers.orderedStream().forEach(manager -> manager.getCacheNames().forEach(name -> {
            Cache cache = manager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }));
    }

    // ---- HTTP ----------------------------------------------------------------------------------

    protected record Response(int status, String body) {

        public DocumentContext json() {
            return JsonPath.parse(body);
        }

        public <T> T read(String path) {
            return JsonPath.read(body, path);
        }
    }

    protected Response get(String path) {
        return send(HttpRequest.newBuilder(uri(path)).GET());
    }

    protected Response post(String path, String json) {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    protected Response put(String path, String json) {
        return send(HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json)));
    }

    protected Response put(String path) {
        return send(HttpRequest.newBuilder(uri(path)).PUT(HttpRequest.BodyPublishers.noBody()));
    }

    protected Response delete(String path) {
        return send(HttpRequest.newBuilder(uri(path)).DELETE());
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static Response send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = HTTP.send(
                    request.header("Accept", "application/json").build(),
                    HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        } catch (Exception e) {
            throw new IllegalStateException("HTTP call failed: " + e, e);
        }
    }

    // ---- JSON: a list endpoint may return a plain array or a page -----------------------------

    /** The items of a list response: the array itself, or "content" when it is a page. */
    protected static List<Map<String, Object>> items(Response response) {
        Object root = JsonPath.read(response.body(), "$");
        return root instanceof List ? JsonPath.read(response.body(), "$") : JsonPath.read(response.body(), "$.content");
    }

    protected static boolean isPage(Response response) {
        return JsonPath.read(response.body(), "$") instanceof Map;
    }

    /** Page metadata, in either Spring Data shape: {"page": {...}} (VIA_DTO) or top level (PageImpl). */
    protected static long pageNumber(Response response, String field) {
        Map<String, Object> root = JsonPath.read(response.body(), "$");
        Object page = root.get("page");
        Object value = page instanceof Map<?, ?> meta && meta.containsKey(field) ? meta.get(field) : root.get(field);
        if (value == null) {
            throw new AssertionError("No '" + field + "' in the page metadata: " + response.body());
        }
        return ((Number) value).longValue();
    }

    protected static List<Integer> ids(Response response) {
        return items(response).stream().map(item -> ((Number) item.get("id")).intValue()).toList();
    }

    protected static List<String> titles(Response response) {
        return items(response).stream().map(item -> (String) item.get("title")).toList();
    }

    // ---- Fixtures -------------------------------------------------------------------------------

    protected static String unique(String prefix) {
        return prefix + " " + UUID.randomUUID().toString().substring(0, 8);
    }

    protected static String bookJson(String title, String isbn, String genre, String price, Long authorId) {
        StringBuilder json = new StringBuilder("{");
        json.append("\"title\": ").append(quote(title));
        json.append(", \"isbn\": ").append(quote(isbn));
        json.append(", \"genre\": ").append(quote(genre));
        json.append(", \"price\": ").append(price == null ? "null" : price);
        json.append(", \"publishedDate\": \"2001-02-03\"");
        if (authorId != null) {
            json.append(", \"author\": {\"id\": ").append(authorId).append("}");
        }
        return json.append("}").toString();
    }

    protected static String reviewJson(String reviewerName, String content, Integer rating) {
        return "{\"reviewerName\": " + quote(reviewerName) + ", \"content\": " + quote(content)
                + ", \"rating\": " + rating + "}";
    }

    protected static String quote(String value) {
        return value == null ? "null" : "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    protected long createAuthor(String name) {
        Response created = post("/api/authors", "{\"name\": " + quote(name) + ", \"bio\": \"Test author\"}");
        if (created.status() != 201) {
            throw new AssertionError("Could not create author: " + created);
        }
        return ((Number) created.read("$.id")).longValue();
    }

    protected long createBook(String title, String genre, Long authorId) {
        Response created = post("/api/books", bookJson(title, "978-" + UUID.randomUUID().toString().substring(0, 10),
                genre, "19.99", authorId));
        if (created.status() != 201) {
            throw new AssertionError("Could not create book: " + created);
        }
        return ((Number) created.read("$.id")).longValue();
    }

    protected void createReview(long bookId, int rating) {
        Response created = post("/api/reviews/book/" + bookId, reviewJson("Reader", "Fine.", rating));
        if (created.status() != 201) {
            throw new AssertionError("Could not create review: " + created);
        }
    }

    // ---- SQL statement counting -----------------------------------------------------------------

    /** How many JDBC statements Hibernate prepared while {@code action} ran. */
    protected long statementsDuring(Runnable action) {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        action.run();
        return statistics.getPrepareStatementCount();
    }

}
