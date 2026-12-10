package com.foodtakeway;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.kafka.test.context.EmbeddedKafka;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.MongoDBContainer;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/**
 * Base class for the checks: your whole app on a random port, with a real MongoDB (Testcontainers,
 * so Docker must be running) and an in-memory Kafka broker. They reach your app through
 * spring.data.mongodb.uri and spring.kafka.bootstrap-servers. Each check class gets a fresh app and
 * a fresh broker, so orders left processing by one class (10 seconds each) never queue up in front
 * of the next class's orders.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@EmbeddedKafka(partitions = 3, bootstrapServersProperty = "spring.kafka.bootstrap-servers")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
public abstract class CheckApplication {

    protected static final MongoDBContainer MONGO = new MongoDBContainer("mongo:6.0.15");

    static {
        MONGO.start();
    }

    @DynamicPropertySource
    static void mongo(DynamicPropertyRegistry registry) {
        registry.add("spring.data.mongodb.uri", () -> MONGO.getReplicaSetUrl("checks"));
    }

    /** Processing takes 10 seconds per order and may run one order at a time. */
    protected static final Duration PROCESSING_TIMEOUT = Duration.ofSeconds(90);

    protected static final ObjectMapper JSON = new ObjectMapper();
    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @LocalServerPort
    protected int port;

    protected HttpResponse<String> post(String path, String body) {
        return await(postAsync(path, body));
    }

    protected CompletableFuture<HttpResponse<String>> postAsync(String path, String body) {
        HttpRequest request = HttpRequest.newBuilder(uri(path))
                .timeout(Duration.ofSeconds(60))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString());
    }

    protected HttpResponse<String> get(String path) {
        return getUrl("http://localhost:" + port + path);
    }

    protected static HttpResponse<String> getUrl(String url) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/json")
                .GET()
                .build();
        return await(HTTP.sendAsync(request, HttpResponse.BodyHandlers.ofString()));
    }

    protected HttpResponse<String> placeOrder(String userEmail, String amount) {
        return post("/order", orderJson(userEmail, amount));
    }

    protected static String orderJson(String userEmail, String amount) {
        return "{\"userEmail\": \"" + userEmail + "\", \"amount\": " + amount + "}";
    }

    /** Places an order, expects a 2xx and returns its orderId from the response body. */
    protected String placeOrderAndGetId(String userEmail, String amount) {
        return orderIdOf(placeOrder(userEmail, amount));
    }

    protected static String orderIdOf(HttpResponse<String> response) {
        assertThat(response.statusCode()).as("POST /order status, body: %s", response.body()).isBetween(200, 299);
        JsonNode orderId = json(response).path("orderId");
        assertThat(orderId.isValueNode() && !orderId.asText().isBlank())
                .as("response has an orderId: %s", response.body()).isTrue();
        return orderId.asText();
    }

    /** Polls GET /order/{orderId} until its status is PROCESSED and returns that body. */
    protected JsonNode awaitProcessed(String orderId) {
        JsonNode[] last = new JsonNode[1];
        boolean processed = poll(PROCESSING_TIMEOUT, () -> {
            HttpResponse<String> response = get("/order/" + orderId);
            if (response.statusCode() != 200) {
                return false;
            }
            last[0] = json(response);
            return isProcessed(last[0]);
        });
        if (!processed) {
            fail("order " + orderId + " was not PROCESSED within " + PROCESSING_TIMEOUT + ", last seen: " + last[0]);
        }
        return last[0];
    }

    protected static boolean isProcessed(JsonNode order) {
        return "PROCESSED".equalsIgnoreCase(order.path("status").asText());
    }

    protected static JsonNode json(HttpResponse<String> response) {
        try {
            return JSON.readTree(response.body());
        } catch (IOException e) {
            throw new AssertionError("response body is not JSON: " + response.body(), e);
        }
    }

    protected static boolean poll(Duration timeout, BooleanSupplier condition) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return true;
            }
            try {
                Thread.sleep(250);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return condition.getAsBoolean();
    }

    protected static <T> T await(CompletableFuture<T> future) {
        try {
            return future.get();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        } catch (java.util.concurrent.ExecutionException e) {
            throw new AssertionError("HTTP call failed", e.getCause());
        }
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }
}
