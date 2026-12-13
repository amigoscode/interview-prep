package com.amigoscode.resilience.demo;

import com.amigoscode.resilience.ResilienceApplication;
import com.amigoscode.resilience.threads.ThreadReport;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/** What the demo and inspect tools share: starting the application quietly and sending HTTP requests at it. */
final class Tool {

    /** One answer. Status -1 means no answer within the patience (see body). */
    record Reply(int index, int status, String body) {

        String code() {
            return json(body, "code");
        }

        /** "503 PROVIDER_BUSY", "200", "no answer". */
        String describe() {
            if (status == -1) {
                return "no answer";
            }
            String code = code();
            return code == null ? String.valueOf(status) : status + " " + code;
        }
    }

    /** Requests sent at the same moment, still running. */
    record Pending(List<CompletableFuture<Reply>> futures, ExecutorService senders) {

        int done() {
            return (int) futures.stream().filter(CompletableFuture::isDone).count();
        }

        List<Reply> doneSoFar() {
            return futures.stream().filter(CompletableFuture::isDone).map(CompletableFuture::join).toList();
        }

        List<Reply> finish() {
            List<Reply> replies = futures.stream().map(CompletableFuture::join).toList();
            senders.shutdown();
            return replies;
        }
    }

    private Tool() {
    }

    /** Starts the real application on a free port, with the logging turned down. */
    static ConfigurableApplicationContext startApplication(String... extraArgs) {
        SpringApplication app = new SpringApplication(ResilienceApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        List<String> args = new ArrayList<>(List.of(
                "--server.port=0",
                // Do not wait for requests that are stuck on the provider when the tool exits.
                "--server.shutdown=immediate",
                "--logging.level.root=WARN",
                // A 500 is counted and shown as one line instead of a full stack trace per request.
                "--logging.level.org.apache.catalina.core.ContainerBase=OFF",
                "--logging.level.org.springframework.web.servlet.mvc.method.annotation.ExceptionHandlerExceptionResolver=OFF",
                "--logging.level.org.springframework.web.servlet=ERROR",
                "--spring.web.error.include-message=always"));
        args.addAll(List.of(extraArgs));
        return app.run(args.toArray(String[]::new));
    }

    static String baseUrl(ConfigurableApplicationContext context) {
        return "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
    }

    static HttpClient httpClient() {
        return HttpClient.newBuilder()
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(5))
                .executor(Executors.newVirtualThreadPerTaskExecutor())
                .build();
    }

    static HttpRequest get(String url, Duration patience) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(patience).GET().build();
    }

    static HttpRequest post(String url, String json, Duration patience) {
        return HttpRequest.newBuilder(URI.create(url)).timeout(patience)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json)).build();
    }

    static Reply send(HttpClient http, int index, HttpRequest request) {
        Reply reply = sendOnce(http, index, request);
        // A pooled connection the server had already closed fails at once, before the request is
        // read. For a GET that is safe to send again; it is not the application's answer.
        if (reply.status() == -1 && request.method().equals("GET") && !reply.body().startsWith("HttpTimeoutException")) {
            reply = sendOnce(http, index, request);
        }
        return reply;
    }

    private static Reply sendOnce(HttpClient http, int index, HttpRequest request) {
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            return new Reply(index, response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Reply(index, -1, "interrupted");
        } catch (Exception e) {
            return new Reply(index, -1, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** Sends {@code count} requests at the same moment and returns at once: they keep running. */
    static Pending start(HttpClient http, int count, IntFunction<HttpRequest> request) {
        ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
        List<CompletableFuture<Reply>> futures = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int index = i;
            futures.add(CompletableFuture.supplyAsync(() -> send(http, index, request.apply(index)), senders));
        }
        return new Pending(futures, senders);
    }

    /** "504 PROVIDER_TIMEOUT x 4, 503 PROVIDER_BUSY x 16". */
    static String tally(List<Reply> replies) {
        Map<String, Integer> counts = new TreeMap<>();
        replies.forEach(reply -> counts.merge(reply.describe(), 1, Integer::sum));
        List<String> parts = new ArrayList<>();
        counts.forEach((what, count) -> parts.add(what + " x " + count));
        return String.join(", ", parts);
    }

    static void pause(long millis) {
        try {
            TimeUnit.MILLISECONDS.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Waits until {@code done} is true or {@code millis} have passed. Returns true if it became true. */
    static boolean waitFor(long millis, java.util.function.BooleanSupplier done) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(millis);
        while (System.nanoTime() < deadline) {
            if (done.getAsBoolean()) {
                return true;
            }
            pause(20);
        }
        return done.getAsBoolean();
    }

    /** The value of one field in a small JSON answer, or null. Good enough for the flat answers of this app. */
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

    /** The thread dump summary: one line per (state, activity), with an example thread and frame. */
    static void printThreads(List<ThreadReport.Line> lines) {
        Map<String, Integer> summary = ThreadReport.summary(lines);
        for (Map.Entry<String, Integer> entry : summary.entrySet()) {
            String[] key = entry.getKey().split("\\|");
            ThreadReport.Activity activity = ThreadReport.Activity.valueOf(key[1]);
            ThreadReport.Line example = lines.stream()
                    .filter(line -> line.state().name().equals(key[0]) && line.activity() == activity)
                    .findFirst().orElseThrow();
            System.out.printf(Locale.ROOT, "  %3d x %-13s %s%n", entry.getValue(), key[0], activity.description());
            if (activity != ThreadReport.Activity.IDLE) {
                System.out.printf(Locale.ROOT, "        %-19s for example %s, top frame: %s%n", "", example.thread(), example.frame());
            }
        }
    }

    static void line(String label, Object value) {
        System.out.printf(Locale.ROOT, "  %-42s %s%n", label, value);
    }
}
