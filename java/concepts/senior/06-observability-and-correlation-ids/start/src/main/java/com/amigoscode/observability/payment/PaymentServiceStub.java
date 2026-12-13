package com.amigoscode.observability.payment;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * "The payment service": a second service, played by a small JDK HttpServer on a random port in
 * the same JVM, so the project needs no Docker. Nothing to change here.
 *
 * It behaves like a service whose own observability is already set up: it reads the W3C
 * traceparent header and our X-Request-Id header, puts them in its MDC and logs with them, under
 * the logger name "payment-service". A real second Spring Boot service with the OpenTelemetry
 * starter would read traceparent by itself; here it is done by hand, so you can see what is in it.
 *
 *   traceparent: 00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01
 *                |  |                                |                |
 *                |  trace id (16 bytes, hex)         parent span id   flags: 01 = sampled
 *                version
 *
 * POST /payments {"orderId":12,"amount":"59.98","card":"tok_visa"}
 *   201 {"paymentId":"pay-000012"}     for any card but tok_expired
 *   402 {"error":"card_expired"}       for tok_expired
 */
@Component
public class PaymentServiceStub implements DisposableBean {

    public static final String LOGGER = "payment-service";
    public static final String EXPIRED_CARD = "tok_expired";

    private static final Logger log = LoggerFactory.getLogger(LOGGER);
    private static final Pattern TRACEPARENT = Pattern.compile("00-([0-9a-f]{32})-([0-9a-f]{16})-([0-9a-f]{2})");

    /** One charge request, as the payment service saw it. */
    public record Received(long orderId, String traceparent, String requestId, String thread) {

        /** The trace id inside the traceparent header, or null. */
        public String traceId() {
            Matcher matcher = traceparent == null ? null : TRACEPARENT.matcher(traceparent);
            return matcher != null && matcher.matches() ? matcher.group(1) : null;
        }
    }

    private final HttpServer server;
    private final ExecutorService threads;
    private final List<Received> received = new CopyOnWriteArrayList<>();
    private volatile CountDownLatch gate = new CountDownLatch(0);

    public PaymentServiceStub() {
        try {
            server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 100);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        threads = Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("payment-service-", 1).factory());
        server.setExecutor(threads);
        server.createContext("/payments", this::charge);
        server.start();
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /**
     * Holds every charge request until {@code charges} of them have arrived, then lets them all go
     * at once. The demo uses it so that 50 orders really are in flight at the same moment, and
     * their log lines interleave every time, not only when the timing happens to be right.
     */
    public void holdChargesUntil(int charges) {
        gate = new CountDownLatch(charges);
    }

    /** The charge requests received since the last {@link #reset()}. */
    public List<Received> received() {
        return List.copyOf(received);
    }

    public void reset() {
        received.clear();
        gate = new CountDownLatch(0);
    }

    private void charge(HttpExchange exchange) throws IOException {
        String traceparent = exchange.getRequestHeaders().getFirst("traceparent");
        String requestId = exchange.getRequestHeaders().getFirst("X-Request-Id");
        Matcher trace = traceparent == null ? null : TRACEPARENT.matcher(traceparent);
        if (trace != null && trace.matches()) {
            MDC.put("traceId", trace.group(1));
            MDC.put("spanId", newSpanId());     // the payment service's own span, a child of the caller's
        }
        if (requestId != null) {
            MDC.put("requestId", requestId);
        }
        try {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            long orderId = Long.parseLong(field(body, "orderId"));
            String amount = field(body, "amount");
            String card = field(body, "card");
            received.add(new Received(orderId, traceparent, requestId, Thread.currentThread().getName()));
            log.info("Charge request for order {}: {} on card {}", orderId, amount, card);
            waitAtTheGate();
            if (EXPIRED_CARD.equals(card)) {
                log.warn("Charge for order {} declined: card expired", orderId);
                answer(exchange, 402, "{\"error\":\"card_expired\"}");
            } else {
                String paymentId = String.format("pay-%06d", orderId);
                log.info("Charge for order {} approved: {}", orderId, paymentId);
                answer(exchange, 201, "{\"paymentId\":\"" + paymentId + "\"}");
            }
        } finally {
            MDC.clear();
            exchange.close();
        }
    }

    private void waitAtTheGate() {
        CountDownLatch current = gate;
        current.countDown();
        try {
            // Never longer than this: a broken caller must not hang the demo or a test for ever.
            current.await(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static void answer(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }

    /** One field of the small, flat JSON body the order service sends. */
    private static String field(String json, String name) {
        Matcher matcher = Pattern.compile("\"" + name + "\"\\s*:\\s*(\"([^\"]*)\"|[-0-9.]+)").matcher(json);
        if (!matcher.find()) {
            throw new IllegalArgumentException("No " + name + " in " + json);
        }
        return matcher.group(2) != null ? matcher.group(2) : matcher.group(1);
    }

    private static String newSpanId() {
        return HexFormat.of().formatHex(java.nio.ByteBuffer.allocate(8).putLong(ThreadLocalRandom.current().nextLong()).array());
    }

    @Override
    public void destroy() {
        server.stop(0);
        threads.close();
    }
}
