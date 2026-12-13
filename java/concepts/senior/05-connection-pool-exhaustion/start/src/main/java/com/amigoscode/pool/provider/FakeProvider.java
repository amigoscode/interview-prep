package com.amigoscode.pool.provider;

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
 * Stands in for the payment and shipping provider: a small HTTP server on its own port, started
 * with the application.
 *
 * <pre>
 *   POST /payments          takes a payment. Honours an Idempotency-Key header, like real payment APIs
 *   POST /shipping-quotes   the price of sending a parcel of a given weight
 * </pre>
 *
 * Instead of sleeping, a "slow" provider holds every call at a gate until {@link #releaseAll()}: the
 * caller decides exactly when the provider answers. Nothing to change here.
 */
@Component
public class FakeProvider implements DisposableBean {

    /** A payment the provider took: money moved. */
    public record Payment(String paymentId, long amountCents, String idempotencyKey) {
    }

    private static final Pattern AMOUNT = Pattern.compile("\"amountCents\"\\s*:\\s*(\\d+)");
    private static final Pattern WEIGHT = Pattern.compile("\"weightGrams\"\\s*:\\s*(\\d+)");

    private final HttpServer server;
    private final ExecutorService handlers = Executors.newVirtualThreadPerTaskExecutor();

    private final Endpoint payments = new Endpoint();
    private final Endpoint shipping = new Endpoint();

    private final List<Payment> taken = Collections.synchronizedList(new ArrayList<>());
    private final List<String> keysReceived = Collections.synchronizedList(new ArrayList<>());
    private final Map<String, Payment> byKey = new ConcurrentHashMap<>();
    private final AtomicInteger replays = new AtomicInteger();
    private final AtomicInteger paymentIds = new AtomicInteger();

    public FakeProvider() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 1000);
        server.createContext("/payments", this::payment);
        server.createContext("/shipping-quotes", this::shippingQuote);
        // Every call gets its own virtual thread: a held call never stops the provider answering others.
        server.setExecutor(handlers);
        server.start();
    }

    public URI baseUri() {
        return URI.create("http://127.0.0.1:" + server.getAddress().getPort());
    }

    public Endpoint payments() {
        return payments;
    }

    public Endpoint shipping() {
        return shipping;
    }

    /** Both endpoints stop answering until {@link #releaseAll()}. */
    public void hang() {
        payments.hang();
        shipping.hang();
    }

    /** Lets every held call go. Safe to call at any time. */
    public void releaseAll() {
        payments.release();
        shipping.release();
    }

    /** Back to a healthy provider: releases every held call and clears every counter. */
    public void reset() {
        payments.reset();
        shipping.reset();
        taken.clear();
        keysReceived.clear();
        byKey.clear();
        replays.set(0);
    }

    /** Payments the provider actually took. Two for one order means the customer paid twice. */
    public List<Payment> paymentsTaken() {
        synchronized (taken) {
            return List.copyOf(taken);
        }
    }

    /** The Idempotency-Key header of every payment call, in order ("" when there was none). */
    public List<String> keysReceived() {
        synchronized (keysReceived) {
            return List.copyOf(keysReceived);
        }
    }

    /** Payment calls answered from the Idempotency-Key store instead of charging again. */
    public int replays() {
        return replays.get();
    }

    private void payment(HttpExchange exchange) throws IOException {
        String key = exchange.getRequestHeaders().getFirst("Idempotency-Key");
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        keysReceived.add(key == null ? "" : key);
        payments.handle(exchange, () -> {
            Payment earlier = key == null ? null : byKey.get(key);
            if (earlier != null) {
                replays.incrementAndGet();
                return new Reply(201, json(earlier));
            }
            Payment payment = new Payment("pay-" + paymentIds.incrementAndGet(), Long.parseLong(find(AMOUNT, body)), key);
            taken.add(payment);
            if (key != null) {
                byKey.put(key, payment);
            }
            return new Reply(201, json(payment));
        });
    }

    private void shippingQuote(HttpExchange exchange) throws IOException {
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        shipping.handle(exchange, () -> {
            long grams = Long.parseLong(find(WEIGHT, body));
            long cents = 499 + (grams / 1000) * 150;
            return new Reply(200, "{\"carrier\":\"Parcelway\",\"priceCents\":" + cents + "}");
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

    /** One endpoint of the provider, with its own gate and counters. */
    public static final class Endpoint {

        private final AtomicInteger received = new AtomicInteger();
        private final AtomicInteger inProgress = new AtomicInteger();
        private volatile CountDownLatch gate;

        /** Stops answering: every call waits at a gate until {@link #release()}. */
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

        /** Calls this endpoint received since the last reset, including the ones still held at the gate. */
        public int calls() {
            return received.get();
        }

        /** Calls held at the gate right now. */
        public int inProgress() {
            return inProgress.get();
        }

        private void reset() {
            release();
            received.set(0);
        }

        private void handle(HttpExchange exchange, Answer answer) throws IOException {
            received.incrementAndGet();
            inProgress.incrementAndGet();
            try {
                CountDownLatch current = gate;
                if (current != null) {
                    // Never hold a call for ever: a forgotten gate must not keep a test or the demo alive.
                    current.await(120, TimeUnit.SECONDS);
                }
                Reply reply = answer.get();
                byte[] body = reply.json().getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().set("Content-Type", "application/json");
                exchange.sendResponseHeaders(reply.status(), body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // The caller went away before the provider answered: nobody is listening.
            } finally {
                inProgress.decrementAndGet();
                exchange.close();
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
