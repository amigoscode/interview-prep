package com.amigoscode.pool.support;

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
import java.util.function.IntFunction;
import tools.jackson.databind.json.JsonMapper;

/** Sends HTTP requests at the running application, all at the same moment, like many customers would. */
public final class Requests {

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
    private final AtomicInteger answered = new AtomicInteger();

    private Requests() {
    }

    /** Starts {@code count} requests at the same moment and returns straight away. {@code path} gets the index, from 1. */
    public static Requests start(int port, int count, String method, IntFunction<String> path) {
        Requests requests = new Requests();
        CountDownLatch go = new CountDownLatch(1);
        for (int i = 1; i <= count; i++) {
            int index = i;
            requests.futures.add(requests.senders.submit(() -> {
                go.await();
                Reply reply = send(port, method, path.apply(index));
                requests.answered.incrementAndGet();
                return reply;
            }));
        }
        go.countDown();
        return requests;
    }

    /** Requests that have already come back, whatever the answer. */
    public int answered() {
        return answered.get();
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

    public static Reply get(int port, String path) {
        return send(port, "GET", path);
    }

    public static Reply post(int port, String path) {
        return send(port, "POST", path);
    }

    public static Reply send(int port, String method, String path) {
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .timeout(Duration.ofSeconds(60))
                    .method(method, HttpRequest.BodyPublishers.noBody())
                    .build();
            HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
            return new Reply(response.statusCode(), response.body());
        } catch (Exception e) {
            return new Reply(-1, e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static final JsonMapper JSON = JsonMapper.builder().build();

    /** One value out of a JSON answer, by JSON pointer: {@code field(body, "/components/db/status")}. "" when missing. */
    public static String field(String body, String pointer) {
        try {
            return JSON.readTree(body).at(pointer).asString("");
        } catch (RuntimeException e) {
            return "";
        }
    }

    /** How many replies have this status. */
    public static long count(List<Reply> replies, int status) {
        return replies.stream().filter(reply -> reply.status() == status).count();
    }

    /** "3 of 20 answered something else, for example: 503 {...}", or "" when all have {@code status}. */
    public static String unexpected(List<Reply> replies, int status) {
        List<Reply> other = replies.stream().filter(reply -> reply.status() != status).toList();
        if (other.isEmpty()) {
            return "";
        }
        String body = other.getFirst().body();
        return other.size() + " of " + replies.size() + " answered something other than " + status + ", for example: "
                + other.getFirst().status() + " " + (body.length() > 260 ? body.substring(0, 260) + "..." : body);
    }
}
