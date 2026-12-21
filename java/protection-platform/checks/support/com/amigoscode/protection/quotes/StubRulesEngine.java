package com.amigoscode.protection.quotes;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * A stand-in for the Underwriting Rules Engine, on a random local port, built on the JDK's own
 * HTTP server so the checks need no extra library. It answers {@code POST /decisions} with
 * whatever a check told it to, and records every request it receives.
 *
 * <p>By default every insurer accepts at a standard premium of 10.00 with no loading.
 */
public final class StubRulesEngine {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final StubRulesEngine INSTANCE = start();

    private final HttpServer server;
    private final List<JsonNode> requests = new CopyOnWriteArrayList<>();
    private final Map<String, String> answers = new ConcurrentHashMap<>();
    private final Map<String, Integer> failures = new ConcurrentHashMap<>();

    private StubRulesEngine(HttpServer server) {
        this.server = server;
    }

    public static StubRulesEngine instance() {
        return INSTANCE;
    }

    private static StubRulesEngine start() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            StubRulesEngine stub = new StubRulesEngine(server);
            server.createContext("/decisions", stub::handle);
            server.start();
            return stub;
        } catch (IOException e) {
            throw new IllegalStateException("could not start the stub rules engine", e);
        }
    }

    public String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    public void reset() {
        requests.clear();
        answers.clear();
        failures.clear();
    }

    /** This insurer answers with this decision. */
    public void decides(String insurerId, String outcome, int loadingPercent, String standardMonthlyPremium, String... reasons) {
        String premium = standardMonthlyPremium == null ? "null" : standardMonthlyPremium;
        String reasonsJson;
        try {
            reasonsJson = JSON.writeValueAsString(List.of(reasons));
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        answers.put(insurerId, """
                {"insurerId":"%s","outcome":"%s","loadingPercent":%d,"standardMonthlyPremium":%s,"reasons":%s}
                """.formatted(insurerId, outcome, loadingPercent, premium, reasonsJson));
    }

    /** This insurer answers with this HTTP status and no decision. */
    public void failsWith(String insurerId, int status) {
        failures.put(insurerId, status);
    }

    public List<JsonNode> requests() {
        return List.copyOf(requests);
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            JsonNode request = JSON.readTree(exchange.getRequestBody());
            requests.add(request);
            String insurerId = request.path("insurerId").asText();

            Integer status = failures.get(insurerId);
            if (status != null) {
                send(exchange, status, "{\"error\":\"unavailable\"}");
                return;
            }
            String answer = answers.getOrDefault(insurerId, """
                    {"insurerId":"%s","outcome":"ACCEPT","loadingPercent":0,"standardMonthlyPremium":10.00,"reasons":[]}
                    """.formatted(insurerId));
            send(exchange, 200, answer);
        }
    }

    private static void send(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
    }
}
