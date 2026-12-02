package com.amigoscode.virtualthreads.demo;

import com.amigoscode.virtualthreads.VirtualThreadsApplication;
import com.zaxxer.hikari.HikariDataSource;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** What the demo and inspect tools share: starting the application quietly and sending HTTP requests at it. */
final class Tool {

    /** One answer. Status -1 means the request itself failed (see body). */
    record Reply(int status, String body) {

        String code() {
            return status == 200 ? "OK" : json(body, "code");
        }
    }

    private Tool() {
    }

    /** Starts the real application on a free port, with the logging turned down. */
    static ConfigurableApplicationContext startApplication(List<String> extraArgs, Class<?>... extraSources) {
        List<Class<?>> sources = new ArrayList<>(List.of(VirtualThreadsApplication.class));
        sources.addAll(List.of(extraSources));
        SpringApplication app = new SpringApplication(sources.toArray(Class<?>[]::new));
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                "--server.shutdown=immediate",
                "--logging.level.root=WARN",
                // A failed request is counted and shown as one line instead of a full stack trace.
                "--logging.level.org.apache.catalina.core.ContainerBase=OFF",
                "--logging.level.com.zaxxer.hikari=OFF"));
        args.addAll(extraArgs);
        return app.run(args.toArray(String[]::new));
    }

    static String baseUrl(ConfigurableApplicationContext context) {
        return "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    /** The demo's own HTTP client. Its helper tasks run on virtual threads, so it adds no platform threads. */
    static HttpClient httpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(10))
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    static HttpRequest get(String url) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(120)).GET().build();
    }

    /** Starts {@code requests} requests at the same moment and returns without waiting for them. */
    static List<Future<Reply>> fire(HttpClient http, int requests, IntFunction<HttpRequest> request, ExecutorService senders) {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Reply>> futures = new ArrayList<>(requests);
        for (int i = 0; i < requests; i++) {
            int index = i;
            futures.add(senders.submit(() -> {
                go.await();
                return send(http, request.apply(index));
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

    /** "200 x 200 OK" or "40 x 200 OK, 160 x 503 DB_POOL_TIMEOUT". */
    static String answers(List<Reply> replies) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        replies.stream().sorted((a, b) -> Integer.compare(a.status(), b.status()))
                .forEach(reply -> counts.merge(reply.status() + " " + reply.code(), 1, Integer::sum));
        List<String> parts = new ArrayList<>();
        counts.forEach((answer, count) -> parts.add(count + " x " + answer));
        return String.join(", ", parts);
    }

    static HikariDataSource hikari(ConfigurableApplicationContext context) {
        return context.getBean(HikariDataSource.class);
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

    /** 20000 -> "20,000". */
    static String n(long number) {
        return String.format(Locale.ROOT, "%,d", number);
    }

    static void line(String label, Object value) {
        System.out.printf(Locale.ROOT, "%-46s %s%n", label, value);
    }

    /** Short list for people: "a, b, c ... (20)". */
    static String some(List<String> values, int max) {
        List<String> sorted = values.stream().sorted(Tool::naturalOrder).toList();
        if (sorted.size() <= max) {
            return String.join(", ", sorted);
        }
        return String.join(", ", sorted.subList(0, max)) + " ... " + sorted.getLast();
    }

    /** Sorts "exec-2" before "exec-10". */
    private static int naturalOrder(String a, String b) {
        String prefixA = a.replaceAll("\\d+$", "");
        String prefixB = b.replaceAll("\\d+$", "");
        if (!prefixA.equals(prefixB) || prefixA.equals(a) || prefixB.equals(b)) {
            return a.compareTo(b);
        }
        return Long.compare(Long.parseLong(a.substring(prefixA.length())), Long.parseLong(b.substring(prefixB.length())));
    }

    /** Looks at a few numbers every 5 ms while something runs, and remembers the highest value of each. */
    static final class Sampler implements AutoCloseable {

        private final Map<String, IntSupplier> gauges;
        private final Map<String, Integer> highest = new ConcurrentHashMap<>();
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
            gauges.forEach((name, gauge) -> highest.merge(name, gauge.getAsInt(), Math::max));
        }

        int highest(String name) {
            return highest.getOrDefault(name, 0);
        }

        @Override
        public void close() {
            running = false;
            done.join();
        }
    }
}
