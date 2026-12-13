package com.amigoscode.ratelimit.support;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Calls the running application over real HTTP, like a customer would. */
public final class Api {

    public record Response(int status, Map<String, List<String>> headers, String body) {

        public String header(String name) {
            return headers.entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                    .map(entry -> entry.getValue().getFirst())
                    .findFirst().orElse(null);
        }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String baseUrl;

    public Api(int port) {
        this.baseUrl = "http://localhost:" + port;
    }

    /** GET /api/quotes/ACME with this API key (null: no key), plus any extra headers. */
    public Response quote(String apiKey, String... extraHeaders) {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(baseUrl + "/api/quotes/ACME"));
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        if (extraHeaders.length > 0) {
            request.headers(extraHeaders);
        }
        try {
            HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.headers().map(), response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }

    /** Starts {@code requests} quote requests for one key at the same moment and returns at once. */
    public List<CompletableFuture<Response>> startFlood(String apiKey, int requests) {
        CountDownLatch go = new CountDownLatch(1);
        ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor();
        List<CompletableFuture<Response>> futures = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            futures.add(CompletableFuture.supplyAsync(() -> {
                try {
                    go.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                return quote(apiKey);
            }, threads));
        }
        go.countDown();
        threads.shutdown();
        return futures;
    }

    /** {@code requests} quote requests for one key at the same moment; waits for all of them. */
    public List<Response> flood(String apiKey, int requests) {
        return startFlood(apiKey, requests).stream().map(CompletableFuture::join).toList();
    }

    public static long count(List<Response> responses, int status) {
        return responses.stream().filter(response -> response.status() == status).count();
    }
}
