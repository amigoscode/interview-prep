package com.amigoscode.observability.demo;

import com.amigoscode.observability.ObservabilityApplication;
import com.amigoscode.observability.orders.NotificationService;
import com.amigoscode.observability.orders.OrderService;
import com.amigoscode.observability.orders.PricingService;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.tracing.SpanRecorder;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** What the demo and inspect tools share: starting the application, sending orders, waiting for it. */
final class Tool {

    /** One answer. {@code number} counts from 1. {@code requestId} is the X-Request-Id response header, or null. */
    record Reply(int number, int status, String body, String requestId) {

        String orderId() {
            return json(body, "orderId");
        }
    }

    /** The running application, and the recorder that took the place of its console. */
    record App(ConfigurableApplicationContext context, String baseUrl, HttpClient http, LogRecorder logs) {

        <T> T bean(Class<T> type) {
            return context.getBean(type);
        }
    }

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    private Tool() {
    }

    /** Starts the real application on a free port, warms it up, and replaces its console with a recorder. */
    static App start() throws Exception {
        SpringApplication application = new SpringApplication(ObservabilityApplication.class);
        application.setBannerMode(Banner.Mode.OFF);
        application.setLogStartupInfo(false);
        ConfigurableApplicationContext context = application.run(
                "--server.port=0",
                "--server.shutdown=immediate",
                "--spring.output.ansi.enabled=never",
                "--logging.level.root=WARN",
                "--logging.level.com.amigoscode.observability=INFO",
                "--logging.level." + PaymentServiceStub.LOGGER + "=INFO");
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10)).build();
        App app = new App(context, "http://localhost:" + context.getEnvironment().getProperty("local.server.port"),
                http, LogRecorder.replaceTheConsole());
        // A few orders nobody looks at, so the first real one is not slowed down by startup work.
        for (int i = 0; i < 5; i++) {
            http.send(order(app, "warm-up", "keyboard", 1, "tok_visa", null), HttpResponse.BodyHandlers.discarding());
        }
        waitUntilIdle(app);
        app.logs().clear();
        app.bean(SpanRecorder.class).clear();
        app.bean(PaymentServiceStub.class).reset();
        return app;
    }

    /**
     * Sends {@code count} orders at the same moment. Order number n is from user-n and is paid with
     * an expired card when {@code failing} says so. The payment service holds the charges until up to
     * 50 have arrived, so the orders really overlap and their log lines interleave. Then waits until
     * every confirmation email has gone out, so the log is complete.
     */
    static List<Reply> orders(App app, int count, IntPredicate failing, IntFunction<String> requestIdFor) throws Exception {
        app.bean(PaymentServiceStub.class).holdChargesUntil(Math.min(count, 50));
        List<String> skus = PricingService.skus();
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>(count);
        try (ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int n = 1; n <= count; n++) {
                int number = n;
                HttpRequest request = order(app, "user-" + n, skus.get(n % skus.size()), 1 + n % 3,
                        failing.test(n) ? PaymentServiceStub.EXPIRED_CARD : "tok_visa", requestIdFor.apply(n));
                futures.add(senders.submit(() -> {
                    go.await();
                    try {
                        HttpResponse<String> response = app.http().send(request, HttpResponse.BodyHandlers.ofString());
                        return new Reply(number, response.statusCode(), response.body(),
                                response.headers().firstValue("X-Request-Id").orElse(null));
                    } catch (Exception e) {
                        return new Reply(number, -1, e.getClass().getSimpleName() + ": " + e.getMessage(), null);
                    }
                }));
            }
            go.countDown();
        }
        List<Reply> replies = new ArrayList<>(count);
        for (Future<Reply> future : futures) {
            replies.add(future.get());
        }
        waitUntilIdle(app);
        return replies;
    }

    private static HttpRequest order(App app, String userId, String sku, int quantity, String card, String requestId) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(app.baseUrl() + "/api/orders"))
                .timeout(PATIENCE)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString("{\"userId\":\"" + userId + "\",\"sku\":\"" + sku
                        + "\",\"quantity\":" + quantity + ",\"card\":\"" + card + "\"}"));
        if (requestId != null) {
            request.header("X-Request-Id", requestId);
        }
        return request.build();
    }

    /** Until every confirmed order has had its confirmation email (the @Async work is done). */
    static void waitUntilIdle(App app) throws InterruptedException {
        OrderService orders = app.bean(OrderService.class);
        NotificationService notifications = app.bean(NotificationService.class);
        long deadline = System.nanoTime() + PATIENCE.toNanos();
        while (notifications.sent() != orders.confirmed() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
    }

    /** Which part of the system wrote a line, by the logger that wrote it. */
    static String source(LogRecorder.Line line) {
        String logger = line.logger();
        if (logger.equals(PaymentServiceStub.LOGGER)) {
            return "payment service";
        }
        if (logger.endsWith(".PricingService")) {
            return "pricing pool";
        }
        if (logger.endsWith(".FraudCheck")) {
            return "fraud check";
        }
        if (logger.endsWith(".NotificationService")) {
            return "@Async email";
        }
        if (logger.endsWith(".OrderService") || logger.endsWith(".PaymentClient")) {
            return "request thread";
        }
        return "other";
    }

    static final List<String> SOURCES = List.of("request thread", "pricing pool", "fraud check", "@Async email",
            "payment service", "other");

    /** The value of one field in a small, flat JSON answer, or null. */
    static String json(String body, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*(\"([^\"]*)\"|[-0-9.]+)").matcher(body == null ? "" : body);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(2) != null ? matcher.group(2) : matcher.group(1);
    }

    /** 20000 -> "20,000". */
    static String n(long number) {
        return String.format(Locale.ROOT, "%,d", number);
    }

    static void line(String label, Object value) {
        System.out.printf(Locale.ROOT, "%-34s %s%n", label, value);
    }

    static String cut(String text, int max) {
        return text.length() <= max ? text : text.substring(0, max - 3) + "...";
    }

    /** Short class names: com.amigoscode.observability.orders.OrderService -> OrderService. */
    static String shortLogger(String logger) {
        int dot = logger.lastIndexOf('.');
        return dot < 0 ? logger : logger.substring(dot + 1);
    }
}
