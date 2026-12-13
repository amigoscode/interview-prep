package com.amigoscode.caching.support;

import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Talks to the running application over real HTTP, the way a browser would. */
public final class Api {

    private static final Pattern PRICE = Pattern.compile("\"price\"\\s*:\\s*([0-9.]+)");

    public record Response(int status, String body) {

        /** The first price in the body. */
        public BigDecimal price() {
            List<BigDecimal> prices = prices();
            return prices.isEmpty() ? null : prices.getFirst();
        }

        public List<BigDecimal> prices() {
            List<BigDecimal> prices = new ArrayList<>();
            Matcher matcher = PRICE.matcher(body);
            while (matcher.find()) {
                prices.add(new BigDecimal(matcher.group(1)));
            }
            return prices;
        }
    }

    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String baseUrl;

    public Api(int port) {
        this.baseUrl = "http://localhost:" + port;
    }

    public Response get(String path) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET());
    }

    public Response changePrice(long productId, String price) {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/products/" + productId + "/price"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"price\":" + price + "}")));
    }

    /** Sends {@code count} GETs for {@code path} at the same moment and waits for all of them. */
    public List<Response> getAtTheSameMoment(String path, int count) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Response>> futures = new ArrayList<>();
        try (ExecutorService clients = Executors.newFixedThreadPool(count)) {
            for (int i = 0; i < count; i++) {
                futures.add(clients.submit(() -> {
                    go.await();
                    return get(path);
                }));
            }
            go.countDown();
            List<Response> responses = new ArrayList<>();
            for (Future<Response> future : futures) {
                responses.add(future.get(60, TimeUnit.SECONDS));
            }
            return responses;
        }
    }

    private Response send(HttpRequest.Builder request) {
        try {
            HttpResponse<String> response = http.send(request.timeout(java.time.Duration.ofSeconds(60)).build(),
                    HttpResponse.BodyHandlers.ofString());
            return new Response(response.statusCode(), response.body());
        } catch (IOException e) {
            throw new IllegalStateException(e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}
