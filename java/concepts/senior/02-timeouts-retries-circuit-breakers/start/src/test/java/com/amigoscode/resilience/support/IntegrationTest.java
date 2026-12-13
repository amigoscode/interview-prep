package com.amigoscode.resilience.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.resilience.checkout.OrderBook;
import com.amigoscode.resilience.pricing.LastKnownPrices;
import com.amigoscode.resilience.provider.FakeProvider;
import com.amigoscode.resilience.threads.ServerThreads;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Base class for the *IT tests. They start the real application, with Tomcat on a free port and
 * its real thread pool, its real RestClient and the fake provider on another port. Nothing is
 * mocked: the provider is told to hang or fail, and the tests count what it received.
 *
 * The tests never measure time. A slow provider holds calls at a gate the test releases (in
 * {@link #releaseTheProvider()}, after every test). A request that gets no answer within
 * {@link #PATIENCE} counts as "no answer": that is a safety net so a broken start/ fails instead
 * of hanging, not a timing assertion.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.main.banner-mode=off",
        "spring.web.error.include-message=always"})
public abstract class IntegrationTest {

    protected static final Duration PATIENCE = Duration.ofSeconds(8);

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();

    private static final java.util.concurrent.ExecutorService SENDERS = Executors.newVirtualThreadPerTaskExecutor();

    @Value("${local.server.port}")
    protected int port;

    @Autowired
    protected FakeProvider provider;

    @Autowired
    protected CircuitBreakerRegistry breakers;

    @Autowired
    protected LastKnownPrices lastKnownPrices;

    @Autowired
    protected OrderBook orders;

    @Autowired
    protected ServerThreads server;

    @BeforeEach
    void cleanState() {
        provider.reset();
        breakers.getAllCircuitBreakers().forEach(CircuitBreaker::reset);
        lastKnownPrices.clear();
        orders.clear();
    }

    @AfterEach
    void releaseTheProvider() {
        provider.releaseAll();
    }

    protected CircuitBreaker pricingBreaker() {
        return breakers.circuitBreaker("pricing");
    }

    // ---- HTTP ----------------------------------------------------------------------------------

    /** One answer. Status -1: no answer within {@link #PATIENCE}. */
    public record Reply(int status, String body) {

        public String code() {
            return Json.field(body, "code");
        }

        public String field(String name) {
            return Json.field(body, name);
        }

        @Override
        public String toString() {
            return status == -1 ? "no answer within " + PATIENCE.toSeconds() + " s" : status + " " + body;
        }
    }

    protected Reply get(String path) {
        return get(path, PATIENCE);
    }

    private Reply get(String path, Duration patience) {
        return send(HttpRequest.newBuilder(uri(path)).timeout(patience).GET().build());
    }

    protected Reply checkout(String sku, String cardToken) {
        return send(HttpRequest.newBuilder(uri("/api/checkout")).timeout(PATIENCE)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"sku\":\"" + sku + "\",\"cardToken\":\"" + cardToken + "\"}"))
                .build());
    }

    /**
     * Sends {@code count} GETs at the same moment and returns at once: they keep running. Their own
     * patience is longer than {@link #PATIENCE}, so a request still waiting when the test looks is
     * not mistaken for one that was answered.
     */
    protected List<CompletableFuture<Reply>> getAtOnce(String path, int count) {
        List<CompletableFuture<Reply>> replies = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            replies.add(CompletableFuture.supplyAsync(() -> get(path, PATIENCE.multipliedBy(4)), SENDERS));
        }
        return replies;
    }

    /** The requests that got an answer so far. */
    protected static List<Reply> answered(List<CompletableFuture<Reply>> replies) {
        return replies.stream().filter(CompletableFuture::isDone).map(CompletableFuture::join)
                .filter(reply -> reply.status() != -1).toList();
    }

    private URI uri(String path) {
        return URI.create("http://localhost:" + port + path);
    }

    private static Reply send(HttpRequest request) {
        Reply reply = sendOnce(request);
        // A pooled connection the server had already closed fails at once, before the request is
        // read. For a GET that is safe to send again; it is not the application's answer.
        if (reply.status() == -1 && request.method().equals("GET") && !reply.body().equals("HttpTimeoutException")) {
            reply = sendOnce(request);
        }
        return reply;
    }

    private static Reply sendOnce(HttpRequest request) {
        try {
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply(-1, "interrupted");
        } catch (Exception e) {
            return new Reply(-1, e.getClass().getSimpleName());
        }
    }

    // ---- waiting -------------------------------------------------------------------------------

    /** Waits until {@code condition} is true. Not a timing assertion: it only decides when to look. */
    protected static void waitUntil(String what, Callable<Boolean> condition) {
        await(what).atMost(PATIENCE).pollInterval(Duration.ofMillis(10)).until(condition);
    }

    /** True if {@code condition} became true within {@link #PATIENCE}. For tests that must fail, not hang, in start/. */
    protected static boolean becomes(Callable<Boolean> condition) {
        try {
            waitUntil("condition", condition);
            return true;
        } catch (org.awaitility.core.ConditionTimeoutException e) {
            return false;
        }
    }

    /** Waits until {@code condition} has been true, without a break, for {@code steady}. */
    protected static void waitUntilSteady(Duration steady, Callable<Boolean> condition) {
        await().atMost(PATIENCE).pollInterval(Duration.ofMillis(10)).during(steady).until(condition);
    }
}
