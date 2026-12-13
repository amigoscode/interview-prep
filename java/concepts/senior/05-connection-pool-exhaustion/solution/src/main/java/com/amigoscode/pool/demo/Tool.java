package com.amigoscode.pool.demo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.classic.spi.IThrowableProxy;
import ch.qos.logback.classic.spi.StackTraceElementProxy;
import ch.qos.logback.core.read.ListAppender;
import com.amigoscode.pool.PoolApplication;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.sql.Connection;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import java.util.function.IntSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;

/** What the demo and inspect tools share: starting the application quietly, sending requests, reading the pool. */
final class Tool {

    static final String APP = "checkout-service";

    /** One answer. Status -1 means the request itself failed (see body). */
    record Reply(int status, String body) {

        /** The error code, or the order status, or "" for a plain 200. */
        String code() {
            String code = json(body, "code");
            if (code == null) {
                code = json(body, "status");
            }
            return code == null || code.matches("\\d+") ? "" : code;
        }
    }

    private Tool() {
    }

    /** Starts the real application on a free port, with the logging turned down. */
    static ConfigurableApplicationContext startApplication(List<String> extraArgs) {
        SpringApplication app = new SpringApplication(PoolApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--server.shutdown=immediate",
                "--logging.level.root=WARN",
                // A 500 carries the exception's message, so the demo can show what went wrong.
                "--spring.web.error.include-message=always",
                // A failed request is counted and shown as one line instead of a full stack trace.
                "--logging.level.org.apache.catalina.core.ContainerBase=OFF",
                "--logging.level.org.springframework.web.servlet.mvc.support.DefaultHandlerExceptionResolver=OFF",
                "--logging.level.com.zaxxer.hikari=OFF",
                "--logging.level.org.springframework.boot.jpa=ERROR",
                "--logging.level.org.springframework.boot.SpringApplication=OFF",
                "--logging.level.org.springframework.boot.diagnostics=OFF",
                "--logging.level.org.springframework.boot.web=OFF",
                "--logging.level.org.springframework.context=OFF",
                "--logging.level.org.hibernate=ERROR",
                // The health check logs a stack trace when it cannot get a connection. The demo shows its answer instead.
                "--logging.level.org.springframework.boot.jdbc.health=OFF"));
        args.addAll(extraArgs);
        return app.run(args.toArray(String[]::new));
    }

    static String baseUrl(ConfigurableApplicationContext context) {
        return "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    static HttpClient httpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    static HttpRequest request(String method, String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(150))
                .method(method, HttpRequest.BodyPublishers.noBody()).build();
    }

    /** Starts {@code requests} requests at the same moment and returns without waiting for them. {@code url} gets the index, from 1. */
    static List<Future<Reply>> fire(HttpClient http, int requests, String method, IntFunction<String> url, ExecutorService senders) {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>(requests);
        for (int i = 1; i <= requests; i++) {
            int index = i;
            futures.add(senders.submit(() -> {
                go.await();
                return send(http, request(method, url.apply(index)));
            }));
        }
        go.countDown();
        return futures;
    }

    static Reply send(HttpClient http, HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body());
        } catch (Exception e) {
            return new Reply(-1, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    static List<Reply> collect(List<Future<Reply>> futures) throws Exception {
        List<Reply> replies = new ArrayList<>(futures.size());
        for (Future<Reply> future : futures) {
            replies.add(future.get());
        }
        return replies;
    }

    static int done(List<? extends Future<?>> futures) {
        return (int) futures.stream().filter(Future::isDone).count();
    }

    /** "20 x 200" or "3 x 201 PAID, 17 x 503 DB_POOL_TIMEOUT". */
    static String answers(List<Reply> replies) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        replies.stream().sorted((a, b) -> Integer.compare(a.status(), b.status()))
                .forEach(reply -> counts.merge((reply.status() + " " + reply.code()).strip(), 1, Integer::sum));
        List<String> parts = new ArrayList<>();
        counts.forEach((answer, count) -> parts.add(count + " x " + answer));
        return String.join(", ", parts);
    }

    static long count(List<Reply> replies, int status) {
        return replies.stream().filter(reply -> reply.status() == status).count();
    }

    /** The message of the first reply that does not have {@code status}, or null. */
    static String firstError(List<Reply> replies, int status) {
        return replies.stream().filter(reply -> reply.status() != status)
                .map(reply -> {
                    String message = json(reply.body(), "message");
                    return message == null ? reply.body() : message;
                })
                .findFirst().orElse(null);
    }

    /** Waits until {@code condition} is true, for at most {@code max}. Returns whether it became true. */
    static boolean waitUntil(Duration max, Callable<Boolean> condition) throws Exception {
        long deadline = System.nanoTime() + max.toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.call()) {
                return true;
            }
            Thread.sleep(5);
        }
        return condition.call();
    }

    /** Fresh state for every run: no orders, full stock. */
    static void resetShop(JdbcTemplate jdbc) {
        jdbc.execute("truncate table orders restart identity");
        jdbc.update("update product set stock = 1000000");
    }

    static HikariDataSource hikari(ConfigurableApplicationContext context) {
        return context.getBean(HikariDataSource.class);
    }

    static boolean openSessionInView(ConfigurableApplicationContext context) {
        return context.getBeanNamesForType(OpenEntityManagerInViewInterceptor.class).length > 0;
    }

    /** "active 10, idle 0, waiting 3, total 10" */
    static String poolState(HikariPoolMXBean pool) {
        return "active " + pool.getActiveConnections() + ", idle " + pool.getIdleConnections() + ", waiting "
                + pool.getThreadsAwaitingConnection() + ", total " + pool.getTotalConnections();
    }

    /** "Pool: 10 connections, connection-timeout 500 ms | Open Session in View: on | leak detection: off" */
    static String settings(ConfigurableApplicationContext context) {
        HikariDataSource dataSource = hikari(context);
        long leak = dataSource.getLeakDetectionThreshold();
        return "Pool: " + dataSource.getMaximumPoolSize() + " connections, connection-timeout " + dataSource.getConnectionTimeout()
                + " ms | Open Session in View: " + (openSessionInView(context) ? "on" : "off")
                + " | leak detection: " + (leak > 0 ? "after " + leak + " ms" : "off");
    }

    /** How this application's sessions look in pg_stat_activity: "10 idle in transaction" or "8 idle, 2 active". */
    static String sessionStates(Connection connection, String applicationName) throws SQLException {
        List<String[]> rows = Db.query(connection, "select coalesce(state, '?'), count(*) from pg_stat_activity where application_name = '"
                + applicationName + "' group by 1 order by 2 desc, 1");
        List<String> parts = new ArrayList<>();
        for (String[] row : rows.subList(1, rows.size())) {
            parts.add(row[1] + " " + row[0]);
        }
        return parts.isEmpty() ? "none" : String.join(", ", parts);
    }

    /** The value of one field in a small JSON answer, or null. Good enough for the flat answers of this app. */
    static String json(String body, String field) {
        Matcher matcher = Pattern.compile("\"" + field + "\"\\s*:\\s*(\"((?:[^\"\\\\]|\\\\.)*)\"|[-0-9.]+|true|false)")
                .matcher(body == null ? "" : body);
        if (!matcher.find()) {
            return null;
        }
        return matcher.group(2) != null ? matcher.group(2) : matcher.group(1);
    }

    static void line(String label, Object value) {
        System.out.printf(Locale.ROOT, "  %-44s %s%n", label, value);
    }

    static String shorten(String text, int max) {
        if (text == null) {
            return "";
        }
        String one = text.replaceAll("\\s+", " ").strip();
        return one.length() <= max ? one : one.substring(0, max) + "...";
    }

    /** Looks at a few numbers every 5 ms while something runs, and remembers the lowest and highest of each. */
    static final class Sampler implements AutoCloseable {

        private final Map<String, IntSupplier> gauges;
        private final Map<String, Integer> highest = new ConcurrentHashMap<>();
        private final Map<String, Integer> lowest = new ConcurrentHashMap<>();
        private volatile boolean running = true;
        private final CompletableFuture<Void> done = new CompletableFuture<>();

        Sampler(Map<String, IntSupplier> gauges) {
            this.gauges = gauges;
            Thread.ofPlatform().daemon().name("demo-sampler").start(() -> {
                while (running) {
                    sample();
                    try {
                        Thread.sleep(5);
                    } catch (InterruptedException e) {
                        break;
                    }
                }
                sample();
                done.complete(null);
            });
        }

        private void sample() {
            gauges.forEach((name, gauge) -> {
                int value = gauge.getAsInt();
                highest.merge(name, value, Math::max);
                lowest.merge(name, value, Math::min);
            });
        }

        int highest(String name) {
            return highest.getOrDefault(name, 0);
        }

        int lowest(String name) {
            return lowest.getOrDefault(name, 0);
        }

        @Override
        public void close() {
            running = false;
            done.join();
        }
    }

    /** Collects HikariCP's leak warnings (logger com.zaxxer.hikari.pool.ProxyLeakTask) without printing them. */
    static final class LeakLog implements AutoCloseable {

        private final Logger logger = (Logger) LoggerFactory.getLogger("com.zaxxer.hikari.pool.ProxyLeakTask");
        private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

        LeakLog() {
            appender.start();
            logger.addAppender(appender);
            logger.setLevel(Level.WARN);
            logger.setAdditive(false);
        }

        /** Warnings that say a connection looks leaked. */
        List<ILoggingEvent> leaks() {
            return List.copyOf(appender.list).stream()
                    .filter(event -> event.getFormattedMessage().contains("leak detection triggered"))
                    .toList();
        }

        /** The first frame of our own code in the stack trace of a leak warning: where the connection was taken. */
        static String takenAt(ILoggingEvent event) {
            IThrowableProxy proxy = event.getThrowableProxy();
            if (proxy == null) {
                return "?";
            }
            for (StackTraceElementProxy frame : proxy.getStackTraceElementProxyArray()) {
                StackTraceElement element = frame.getStackTraceElement();
                if (element.getClassName().startsWith("com.amigoscode.pool.") && !element.getClassName().contains(".demo.")) {
                    return element.toString();
                }
            }
            return "?";
        }

        static String message(ILoggingEvent event) {
            return event.getThrowableProxy() == null ? event.getFormattedMessage() : event.getThrowableProxy().getMessage();
        }

        @Override
        public void close() {
            logger.detachAppender(appender);
        }
    }
}
