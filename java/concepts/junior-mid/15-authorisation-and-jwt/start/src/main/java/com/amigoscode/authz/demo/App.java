package com.amigoscode.authz.demo;

import com.amigoscode.authz.AuthzApplication;
import com.amigoscode.authz.security.JwtProperties;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.sql.DataSource;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * What ./demo and ./inspect share: the real application on a free port, real HTTP requests with a
 * real Authorization header, and a look at the database.
 */
final class App implements AutoCloseable {

    /** What came back from one request. {@code json} is an empty object when the body is not JSON. */
    record Reply(int status, String body, JsonNode json, String wwwAuthenticate) {
    }

    /** The demo users. All three have the password "password" (see schema.sql). */
    static final String PASSWORD = "password";

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final ConfigurableApplicationContext context;
    private final String baseUrl;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    private App(ConfigurableApplicationContext context) {
        this.context = context;
        this.baseUrl = "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    /** Starts the application. Returns null, after printing what to do, when Postgres is not reachable. */
    static App start(boolean sql) {
        if (!Db.isUp()) {
            return null;
        }
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--logging.level.root=WARN",
                // A 500 is shown as one line in the table instead of a full stack trace.
                "--logging.level.org.apache.catalina.core.ContainerBase=OFF"));
        if (sql) {
            args.add("--logging.level.org.hibernate.SQL=DEBUG");
            // The column list of a select is replaced by "...": the WHERE clause is what matters here.
            args.add("--logging.pattern.console=           SQL: %replace(%msg){'select [^ ]+ from','select ... from'}%n");
        }
        SpringApplication app = new SpringApplication(AuthzApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        return new App(app.run(args.toArray(String[]::new)));
    }

    /** Puts the six starting invoices back (src/main/resources/reset.sql). */
    void resetData() {
        new ResourceDatabasePopulator(new ClassPathResource("reset.sql")).execute(context.getBean(DataSource.class));
    }

    JdbcTemplate jdbc() {
        return context.getBean(JdbcTemplate.class);
    }

    <T> T bean(Class<T> type) {
        return context.getBean(type);
    }

    JwtProperties jwtProperties() {
        return context.getBean(JwtProperties.class);
    }

    /** POST /login with the demo password. Returns the token. */
    String login(String username) {
        Reply reply = post("/login", null, "{\"username\":\"" + username + "\",\"password\":\"" + PASSWORD + "\"}");
        if (reply.status() != 200) {
            throw new IllegalStateException("POST /login for " + username + " answered " + reply.status() + ": " + reply.body());
        }
        return reply.json().path("token").asString();
    }

    Reply get(String path, String token) {
        return send(request(path, token).GET());
    }

    Reply post(String path, String token, String json) {
        return send(request(path, token).header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)));
    }

    Reply put(String path, String token, String json) {
        return send(request(path, token).header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json)));
    }

    Reply delete(String path, String token) {
        return send(request(path, token).DELETE());
    }

    /** "3 invoices of merchant-a", "invoice 4 of merchant-b", "7 invoices of merchant-a, merchant-b", "no invoices". */
    static String whose(JsonNode json) {
        if (json.isArray()) {
            if (json.isEmpty()) {
                return "no invoices";
            }
            Map<String, Integer> perMerchant = new TreeMap<>();
            for (JsonNode invoice : json) {
                perMerchant.merge(invoice.path("merchantId").asString("?"), 1, Integer::sum);
            }
            return json.size() + (json.size() == 1 ? " invoice" : " invoices") + " of "
                    + String.join(", ", perMerchant.keySet());
        }
        if (json.has("merchantId")) {
            return "invoice " + json.path("id").asLong() + " of " + json.path("merchantId").asString();
        }
        return "nothing";
    }

    /** Terminal output stays ASCII: anything else (from a token someone pasted, say) is escaped. */
    static String ascii(String text) {
        StringBuilder out = new StringBuilder(text.length());
        text.codePoints().forEach(c -> {
            if (c >= 0x20 && c < 0x7f) {
                out.append((char) c);
            } else {
                out.append(String.format("\\u%04x", c));
            }
        });
        return out.toString();
    }

    private HttpRequest.Builder request(String path, String token) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path));
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    private Reply send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            JsonNode json;
            try {
                json = response.body().isBlank() ? JSON.createObjectNode() : JSON.readTree(response.body());
            } catch (RuntimeException notJson) {
                json = JSON.createObjectNode();
            }
            return new Reply(response.statusCode(), response.body(), json,
                    response.headers().firstValue("WWW-Authenticate").orElse(""));
        } catch (Exception e) {
            throw new IllegalStateException("Request failed: " + e, e);
        }
    }

    @Override
    public void close() {
        context.close();
    }
}
