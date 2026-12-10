package com.amigoscode.interview;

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
 * Shared by every check. The app runs on a random port and the checks call it over real HTTP, so
 * they see exactly what a client sees and depend only on the endpoints, never on your classes.
 * <p>
 * Before every check the database goes back to your data.sql and every cache is cleared, so the
 * checks never depend on each other or on their order.
 * <p>
 * Authors are inserted with SQL, not POST /api/authors: in the skeleton, reading an Author from
 * JSON on its own breaks reading {"author": {"id": 1}} inside a book afterwards (see README).
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public abstract class CheckBase {

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Value("${local.server.port}")
    int port;

    @Autowired
    protected JdbcTemplate jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    EntityManagerFactory entityManagerFactory;

    @Autowired
    ObjectProvider<CacheManager> cacheManagers;

    @BeforeEach
    void resetToSeedData() {
        jdbc.execute("SET REFERENTIAL_INTEGRITY FALSE");
        List<String> tables = jdbc.queryForList(
                "SELECT TABLE_NAME FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_TYPE = 'BASE TABLE'",
                String.class);
        tables.forEach(table -> jdbc.execute("TRUNCATE TABLE \"" + table + "\" RESTART IDENTITY"));
        jdbc.execute("SET REFERENTIAL_INTEGRITY TRUE");
        new ResourceDatabasePopulator(new ClassPathResource("data.sql")).execute(dataSource);
        clearCaches();
    }

    protected void clearCaches() {
        cacheManagers.orderedStream().forEach(manager -> manager.getCacheNames().forEach(name -> {
            Cache cache = manager.getCache(name);
            if (cache != null) {
                cache.clear();
            }
        }));
    }

    // ---- HTTP ----------------------------------------------------------------------------------

    protected record Response(int status, String body) {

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

    /** Page metadata, in either Spring Data shape: {"page": {...}} or at the top level. */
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

    /** Inserts an author with SQL and returns its id. */
    protected long insertAuthor(String name) {
        jdbc.update("INSERT INTO authors (name, bio, created_at) VALUES (?, 'Check author', CURRENT_TIMESTAMP)", name);
        return jdbc.queryForObject("SELECT MAX(id) FROM authors", Long.class);
    }

    /** Inserts a book with SQL and returns its id. */
    protected long insertBook(String title, String genre, long authorId) {
        jdbc.update("INSERT INTO books (title, isbn, genre, price, published_date, author_id) "
                + "VALUES (?, ?, ?, 19.99, DATE '2001-02-03', ?)",
                title, "978-" + UUID.randomUUID().toString().substring(0, 10), genre, authorId);
        return jdbc.queryForObject("SELECT MAX(id) FROM books", Long.class);
    }

    /** Inserts a review with SQL. */
    protected void insertReview(long bookId, int rating) {
        jdbc.update("INSERT INTO reviews (reviewer_name, content, rating, created_at, book_id) "
                + "VALUES ('Check reader', 'Fine.', ?, CURRENT_TIMESTAMP, ?)", rating, bookId);
    }

    /** Creates a book through POST /api/books and returns its id. */
    protected long createBook(String title, String genre, Long authorId) {
        Response created = post("/api/books", bookJson(title, "978-" + UUID.randomUUID().toString().substring(0, 10),
                genre, "19.99", authorId));
        if (created.status() != 201) {
            throw new AssertionError("POST /api/books should return 201: " + created);
        }
        return ((Number) created.read("$.id")).longValue();
    }

    /** Creates a review through POST /api/reviews/book/{bookId}. */
    protected void createReview(long bookId, int rating) {
        Response created = post("/api/reviews/book/" + bookId, reviewJson("Check reader", "Fine.", rating));
        if (created.status() != 201) {
            throw new AssertionError("POST /api/reviews/book/" + bookId + " should return 201: " + created);
        }
    }

    protected long count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Long.class, args);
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
