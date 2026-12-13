package com.amigoscode.virtualthreads.support;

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
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Sends HTTP requests at the running application, all at the same moment, like many customers would. */
public final class Searches {

    public static final String SEARCH = "/api/fares?route=LHR-JFK";

    /** One answer. Status -1 means the request itself failed (see body). */
    public record Reply(int status, String body) {
    }

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(10))
            .executor(Executors.newVirtualThreadPerTaskExecutor())
            .build();

    private final ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
    private final List<Future<Reply>> futures = new ArrayList<>();
    private final AtomicInteger failed = new AtomicInteger();

    private Searches() {
    }

    /** Starts {@code count} requests for {@code path} at the same moment and returns straight away. */
    public static Searches start(int port, int count, String path, Duration timeout) {
        Searches searches = new Searches();
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 0; i < count; i++) {
            searches.futures.add(searches.senders.submit(() -> {
                go.await();
                Reply reply = send(port, path, timeout);
                if (reply.status() != 200) {
                    searches.failed.incrementAndGet();
                }
                return reply;
            }));
        }
        go.countDown();
        return searches;
    }

    public static Searches start(int port, int count) {
        return start(port, count, SEARCH, Duration.ofSeconds(30));
    }

    /** Requests that have already come back with something other than 200. */
    public int failed() {
        return failed.get();
    }

    /** Waits for every answer. */
    public List<Reply> finish() {
        List<Reply> replies = new ArrayList<>();
        try {
            for (Future<Reply> future : futures) {
                replies.add(future.get(60, TimeUnit.SECONDS));
            }
            return replies;
        } catch (Exception e) {
            throw new IllegalStateException("A request did not come back: " + e, e);
        } finally {
            senders.shutdownNow();
        }
    }

    public static Reply send(int port, String path, Duration timeout) {
        try {
            HttpResponse<String> response = HTTP.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(timeout).GET().build(), HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body());
        } catch (Exception e) {
            return new Reply(-1, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    /** "20 of 30 searches failed, for example: 503 {...}", or "" when all 200. */
    public static String failures(List<Reply> replies) {
        List<Reply> failed = replies.stream().filter(reply -> reply.status() != 200).toList();
        if (failed.isEmpty()) {
            return "";
        }
        String body = failed.getFirst().body();
        return failed.size() + " of " + replies.size() + " searches failed, for example: " + failed.getFirst().status() + " "
                + (body.length() > 220 ? body.substring(0, 220) + "..." : body);
    }
}
