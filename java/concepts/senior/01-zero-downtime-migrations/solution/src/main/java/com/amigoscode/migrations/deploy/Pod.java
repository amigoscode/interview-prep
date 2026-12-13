package com.amigoscode.migrations.deploy;

import com.amigoscode.migrations.MigrationsApplication;
import com.amigoscode.migrations.release.Release;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.Banner;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * One running instance of one version of the app: a real Spring Boot application with its own web server
 * on a random port and its own connection pool, like one pod in Kubernetes. Starting it runs Flyway up
 * to the release's own migration version, exactly as the app would on startup.
 */
public final class Pod implements AutoCloseable {

    private static final Pattern ID = Pattern.compile("\"id\"\\s*:\\s*(\\d+)");
    private static final Pattern NAME = Pattern.compile("\"name\"\\s*:\\s*(null|\"((?:\\\\.|[^\"\\\\])*)\")");
    private static final Pattern ERROR = Pattern.compile("\"error\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"");

    /** What the app answered. {@code name} is null when the JSON said null or had no name. */
    public record Response(int status, Long id, String name, String error) {
    }

    private final Release release;
    private final ConfigurableApplicationContext context;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String baseUrl;

    private Pod(Release release, ConfigurableApplicationContext context) {
        this.release = release;
        this.context = context;
        this.baseUrl = "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    /**
     * Starts the release and returns once it is serving. Throws if it cannot start, for example because a
     * migration failed. {@code beans} are extra singletons for the context (the tests pass their gates).
     */
    public static Pod start(Release release, Db db, Map<String, Object> beans) {
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--app.plan=" + release.plan().id(),
                "--app.release=" + release.number(),
                "--spring.datasource.url=" + db.url(),
                "--spring.datasource.username=" + db.user(),
                "--spring.datasource.password=" + db.password(),
                "--spring.datasource.hikari.maximum-pool-size=3",
                "--spring.datasource.hikari.pool-name=app-" + release.label(),
                "--spring.datasource.hikari.data-source-properties.ApplicationName=app-" + release.label(),
                "--logging.level.root=ERROR",
                "--logging.level.org.flywaydb=OFF",
                "--logging.level.org.springframework.boot.SpringApplication=OFF"));
        SpringApplicationBuilder builder = new SpringApplicationBuilder(MigrationsApplication.class)
                .bannerMode(Banner.Mode.OFF)
                .logStartupInfo(false)
                .initializers(context -> beans.forEach(context.getBeanFactory()::registerSingleton));
        return new Pod(release, builder.run(args.toArray(String[]::new)));
    }

    public static Pod start(Release release, Db db) {
        return start(release, db, Map.of());
    }

    public Release release() {
        return release;
    }

    public String label() {
        return release.label();
    }

    public Response create(String name, String email) {
        String json = "{\"name\":\"" + name + "\",\"email\":\"" + email + "\"}";
        return send(HttpRequest.newBuilder(URI.create(baseUrl + "/customers"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build());
    }

    public Response get(long id) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + "/customers/" + id)).GET().build());
    }

    private Response send(HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            String body = response.body() == null ? "" : response.body();
            Matcher id = ID.matcher(body);
            Matcher name = NAME.matcher(body);
            Matcher error = ERROR.matcher(body);
            return new Response(response.statusCode(),
                    id.find() ? Long.valueOf(id.group(1)) : null,
                    name.find() && name.group(2) != null ? unescape(name.group(2)) : null,
                    error.find() ? unescape(error.group(1)) : null);
        } catch (IOException e) {
            return new Response(0, null, null, e.toString());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Response(0, null, null, "interrupted");
        }
    }

    private static String unescape(String json) {
        return json.replace("\\\"", "\"").replace("\\\\", "\\");
    }

    /** Stops the web server and closes the connection pool, like a pod being terminated. */
    @Override
    public void close() {
        context.close();
    }
}
