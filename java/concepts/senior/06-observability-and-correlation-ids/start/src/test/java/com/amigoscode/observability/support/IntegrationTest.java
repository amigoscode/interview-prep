package com.amigoscode.observability.support;

import static org.awaitility.Awaitility.await;

import com.amigoscode.observability.orders.NotificationService;
import com.amigoscode.observability.orders.OrderService;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.tracing.SpanRecorder;
import io.micrometer.core.instrument.MeterRegistry;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;

/**
 * Base class for the *IT tests. They start the real application, with Tomcat on a free port, and
 * the payment service on another. One application is shared by every test class.
 *
 * Every test starts with the application idle (no confirmation email still on its way from an
 * earlier test), an empty span recorder, and a fresh LogCapture on the root logger, so every log
 * line captured during a test belongs to that test.
 *
 * logging.threshold.console=off: the console stays quiet so ./check prints one line per criterion.
 * The console appender is still there, and LogCapture uses its encoder to see what it would print.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"spring.main.banner-mode=off", "logging.threshold.console=off"})
public abstract class IntegrationTest {

    protected static final String VISA = "tok_visa";

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();

    @Value("${local.server.port}")
    private int port;

    @Autowired
    protected ApplicationContext context;

    @Autowired
    protected PaymentServiceStub paymentService;

    @Autowired
    protected SpanRecorder spans;

    @Autowired
    protected OrderService orders;

    @Autowired
    protected NotificationService notifications;

    @Autowired
    protected MeterRegistry meters;

    protected LogCapture logs;

    @BeforeEach
    void startClean() {
        waitUntilIdle();
        paymentService.reset();
        spans.clear();
        logs = LogCapture.onRootLogger();
    }

    @AfterEach
    void stopCapturing() {
        logs.stop();
    }

    /** Waits (a condition, not a timing assertion) until every confirmed order has had its email. */
    protected void waitUntilIdle() {
        await().atMost(Duration.ofSeconds(20)).until(() -> notifications.sent() == orders.confirmed());
    }

    /** POST /api/orders. {@code requestId} may be null: then no X-Request-Id header is sent. */
    protected HttpResponse<String> order(String userId, String sku, int quantity, String card, String requestId)
            throws IOException, InterruptedException {
        return HTTP.send(orderRequest(userId, sku, quantity, card, requestId), HttpResponse.BodyHandlers.ofString());
    }

    protected HttpRequest orderRequest(String userId, String sku, int quantity, String card, String requestId) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/orders"))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"userId\":\"" + userId + "\",\"sku\":\"" + sku
                        + "\",\"quantity\":" + quantity + ",\"card\":\"" + card + "\"}"));
        if (requestId != null) {
            request.header("X-Request-Id", requestId);
        }
        return request.build();
    }

    /**
     * Sends {@code count} requests at the same moment and returns the answers in order. The payment
     * service holds every charge until all of them have arrived, so they really overlap.
     */
    protected List<HttpResponse<String>> atTheSameMoment(int count, IntFunction<HttpRequest> request) throws Exception {
        paymentService.holdChargesUntil(count);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<HttpResponse<String>>> futures = new ArrayList<>();
        try (ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < count; i++) {
                HttpRequest next = request.apply(i);
                futures.add(senders.submit(() -> {
                    go.await();
                    return HTTP.send(next, HttpResponse.BodyHandlers.ofString());
                }));
            }
            go.countDown();
        }
        List<HttpResponse<String>> responses = new ArrayList<>();
        for (Future<HttpResponse<String>> future : futures) {
            responses.add(future.get());
        }
        return responses;
    }

    /** The value of one field in a small JSON answer, or null. */
    protected static String json(String body, String field) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"" + field + "\"\\s*:\\s*(\"([^\"]*)\"|[-0-9.]+)").matcher(body == null ? "" : body);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(2) != null ? matcher.group(2) : matcher.group(1);
    }
}
