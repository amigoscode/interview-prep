package com.amigoscode.virtualthreads.airline;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Stands in for the airline's API: a small HTTP server on its own port, started with the
 * application. It answers GET /quote?route=LHR-JFK after airline.delay-ms, and, like a real partner
 * API, it has a rate limit: when more than airline.max-concurrent-calls calls are in progress at
 * once, it answers 429 Too Many Requests straight away. Nothing to change here.
 */
@Component
public class FakeAirline implements DisposableBean {

    private final long delayMillis;
    private final int maxConcurrentCalls;
    private final HttpServer server;
    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();

    private final AtomicInteger inProgress = new AtomicInteger();
    private final AtomicInteger peak = new AtomicInteger();
    private final AtomicInteger answered = new AtomicInteger();
    private final AtomicInteger refused = new AtomicInteger();

    public FakeAirline(@Value("${airline.delay-ms:500}") long delayMillis,
                       @Value("${airline.max-concurrent-calls:50}") int maxConcurrentCalls) throws IOException {
        this.delayMillis = delayMillis;
        this.maxConcurrentCalls = maxConcurrentCalls;
        this.server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1000);
        server.createContext("/quote", this::quote);
        server.setExecutor(handlers);
        server.start();
    }

    public URI baseUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    public long delayMillis() {
        return delayMillis;
    }

    public int maxConcurrentCalls() {
        return maxConcurrentCalls;
    }

    /** Calls the airline is working on right now. */
    public int inProgress() {
        return inProgress.get();
    }

    /** The most calls that were in progress at the same moment since the last reset. */
    public int peak() {
        return peak.get();
    }

    public int answered() {
        return answered.get();
    }

    /** Calls refused with 429 because too many were in progress. */
    public int refused() {
        return refused.get();
    }

    public void resetCounters() {
        peak.set(inProgress.get());
        answered.set(0);
        refused.set(0);
    }

    private void quote(HttpExchange exchange) throws IOException {
        int now = inProgress.incrementAndGet();
        peak.accumulateAndGet(now, Math::max);
        try {
            if (now > maxConcurrentCalls) {
                refused.incrementAndGet();
                send(exchange, 429, "{\"error\":\"too many calls in progress, the limit is " + maxConcurrentCalls + "\"}");
                return;
            }
            sleep(delayMillis);
            String route = exchange.getRequestURI().getQuery() == null ? "" : exchange.getRequestURI().getQuery().replace("route=", "");
            answered.incrementAndGet();
            send(exchange, 200, "{\"airline\":\"Skyway\",\"priceCents\":" + priceCents(route) + "}");
        } finally {
            inProgress.decrementAndGet();
        }
    }

    /** A fixed price per route, between 99.00 and 698.99 dollars. */
    static long priceCents(String route) {
        return 9_900 + Math.floorMod(route.hashCode(), 60_000);
    }

    private static void send(HttpExchange exchange, int status, String json) throws IOException {
        byte[] body = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, body.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(body);
        }
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void destroy() {
        server.stop(0);
        handlers.shutdownNow();
    }
}
