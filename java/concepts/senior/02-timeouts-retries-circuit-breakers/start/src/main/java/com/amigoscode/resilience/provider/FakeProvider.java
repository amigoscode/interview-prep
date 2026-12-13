package com.amigoscode.resilience.provider;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Component;

/**
 * Stands in for the provider the checkout depends on: a small HTTP server on its own port, started
 * with the application. It has two endpoints, and each can be told to misbehave:
 *
 * <pre>
 *   GET  /prices/{sku}   the current price of a product
 *   POST /payments       takes a payment. Honours an Idempotency-Key header, like real payment APIs
 * </pre>
 *
 * Instead of sleeping, a "slow" provider holds every call at a gate until {@link #releaseAll()}: the
 * caller decides exactly when the provider answers. It counts every call it receives, so the demo
 * and the tests can see what the checkout service really sent. Nothing to change here.
 */
@Component
public class FakeProvider implements DisposableBean {

    /** One call the provider received. {@code atMillis}: when it arrived, counted from the last reset. */
    public record Call(long atMillis, String method, String path, String idempotencyKey, int status) {
    }

    /** A payment the provider took: money moved. */
    public record Payment(String paymentId, long amountCents, String idempotencyKey) {
    }

    private static final Map<String, Long> PRICES = Map.of("sku-1", 2_499L, "sku-2", 12_900L, "sku-3", 399L);
    private static final Pattern AMOUNT = Pattern.compile("\"amountCents\"\\s*:\\s*(\\d+)");
    private static final Pattern CARD = Pattern.compile("\"cardToken\"\\s*:\\s*\"([^\"]*)\"");
    public static final String DECLINED_CARD = "tok_declined";

    private final HttpServer server;
    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();

    private final Endpoint prices = new Endpoint("GET /prices");
    private final Endpoint payments = new Endpoint("POST /payments");

    private final List<Call> calls = Collections.synchronizedList(new ArrayList<>());
    private final List<Payment> taken = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Payment> byKey = new ConcurrentHashMap<>();
    private final AtomicInteger replays = new AtomicInteger();
    private final AtomicInteger chargeThenFailLeft = new AtomicInteger();
    private final AtomicInteger paymentIds = new AtomicInteger();
    private volatile long resetAt = System.nanoTime();

    public FakeProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1000);
        server.createContext("/prices/", this::price);
        server.createContext("/payments", this::payment);
        // Every call gets its own virtual thread: a held call never stops the provider answering others.
        server.setExecutor(handlers);
        server.start();
    }

    public URI baseUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    public Endpoint prices() {
        return prices;
    }

    public Endpoint payments() {
        return payments;
    }

    /** The next {@code count} payment calls take the money, then answer 503: the answer is lost, the charge is not. */
    public void chargeThenFail(int count) {
        chargeThenFailLeft.set(count);
    }

    /** Back to a healthy provider: releases every held call and clears every counter. */
    public void reset() {
        prices.reset();
        payments.reset();
        chargeThenFailLeft.set(0);
        calls.clear();
        taken.clear();
        byKey.clear();
        replays.set(0);
        resetAt = System.nanoTime();
    }

    /** Lets every held call go. Safe to call at any time. */
    public void releaseAll() {
        prices.release();
        payments.release();
    }

    /** Every call received since the last reset, in order. */
    public List<Call> calls() {
        synchronized (calls) {
            return List.copyOf(calls);
        }
    }

    /** Payments the provider actually took. Two for one checkout means the customer paid twice. */
    public List<Payment> paymentsTaken() {
        synchronized (taken) {
            return List.copyOf(taken);
        }
    }

    /** Payment calls answered from the Idempotency-Key store instead of charging again. */
    public int replays() {
        return replays.get();
    }

    /** Calls the provider is holding at a gate right now, on both endpoints. */
    public int inProgress() {
        return prices.inProgress() + payments.inProgress();
    }

    // ---- the endpoints -------------------------------------------------------------------------

    private void price(HttpExchange exchange) throws IOException {
        String sku = exchange.getRequestURI().getPath().substring("/prices/".length());
        prices.handle(exchange, null, () -> {
            Long cents = PRICES.get(sku);
            return cents == null
                    ? new Reply(404, "{\"error\":\"unknown product " + sku + "\"}")
                    : new Reply(200, "{\"sku\":\"" + sku + "\",\"amountCents\":" + cents + "}");
        });
    }

    private void payment(HttpExchange exchange) throws IOException {
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        payments.handle(exchange, key, () -> {
            Payment earlier = key == null ? null : byKey.get(key);
            if (earlier != null) {
                replays.incrementAndGet();
                return new Reply(201, json(earlier));
            }
            if (DECLINED_CARD.equals(find(CARD, body))) {
                return new Reply(402, "{\"error\":\"card declined\"}");
            }
            Payment payment = new Payment("pay-" + paymentIds.incrementAndGet(), Long.parseLong(find(AMOUNT, body)), key);
            taken.add(payment);
            if (key != null) {
                byKey.put(key, payment);
            }
            if (chargeThenFailLeft.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                return new Reply(503, "{\"error\":\"internal error after the payment was captured\"}");
            }
            return new Reply(201, json(payment));
        });
    }

    private static String json(Payment payment) {
        return "{\"paymentId\":\"" + payment.paymentId() + "\",\"amountCents\":" + payment.amountCents()
                + ",\"status\":\"CAPTURED\"}";
    }

    private static String find(Pattern pattern, String body) {
        Matcher matcher = pattern.matcher(body);
        return matcher.find() ? matcher.group(1) : "0";
    }

    private record Reply(int status, String json) {
    }

    private interface Answer {
        Reply get();
    }

    /** One endpoint of the provider, with its own behaviour and counters. */
    public final class Endpoint {

        private final String name;
        private final AtomicInteger received = new AtomicInteger();
        private final AtomicInteger inProgress = new AtomicInteger();
        private final AtomicInteger failuresLeft = new AtomicInteger();
        private volatile int failNextStatus;
        private volatile int failStatus;
        private volatile CountDownLatch gate;

        private Endpoint(String name) {
            this.name = name;
        }

        /** Stops answering: every call waits at a gate until {@link #release()} or {@link FakeProvider#releaseAll()}. */
        public void hang() {
            gate = new CountDownLatch(1);
        }

        public void release() {
            CountDownLatch current = gate;
            gate = null;
            if (current != null) {
                current.countDown();
            }
        }

        /** Every call is answered with this status (500, 503, 400, ...). 0 means answer normally again. */
        public void failWith(int status) {
            failStatus = status;
        }

        /** The next {@code count} calls are answered with {@code status}, then it answers normally. */
        public void failNext(int count, int status) {
            failNextStatus = status;
            failuresLeft.set(count);
        }

        /** Calls this endpoint received since the last reset, including the ones still held at the gate. */
        public int calls() {
            return received.get();
        }

        /** Calls held at the gate right now. */
        public int inProgress() {
            return inProgress.get();
        }

        public String name() {
            return name;
        }

        private void reset() {
            release();
            failStatus = 0;
            failuresLeft.set(0);
            received.set(0);
        }

        private void handle(HttpExchange exchange, String key, Answer answer) throws IOException {
            long at = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - resetAt);
            received.incrementAndGet();
            inProgress.incrementAndGet();
            int status = 0;
            try {
                CountDownLatch current = gate;
                if (current != null) {
                    awaitQuietly(current);
                }
                Reply reply;
                if (failuresLeft.getAndUpdate(left -> Math.max(0, left - 1)) > 0) {
                    reply = new Reply(failNextStatus, "{\"error\":\"failing on purpose\"}");
                } else if (failStatus != 0) {
                    reply = new Reply(failStatus, "{\"error\":\"failing on purpose\"}");
                } else {
                    reply = answer.get();
                }
                status = reply.status();
                send(exchange, reply);
            } catch (IOException e) {
                // The caller gave up (read timeout) before the provider answered: nobody is listening.
                status = -1;
            } finally {
                inProgress.decrementAndGet();
                calls.add(new Call(at, exchange.getRequestMethod(), exchange.getRequestURI().getPath(), key, status));
                exchange.close();
            }
        }

        private void awaitQuietly(CountDownLatch latch) {
            try {
                // Never hold a call for ever: a forgotten gate must not keep a test or the demo alive.
                latch.await(120, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        private void send(HttpExchange exchange, Reply reply) throws IOException {
            byte[] body = reply.json().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.sendResponseHeaders(reply.status(), body.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(body);
            }
        }
    }

    @Override
    public void destroy() {
        releaseAll();
        server.stop(0);
        handlers.shutdownNow();
    }
}
