package com.amigoscode.ledgerhttp;

import com.amigoscode.ledger.Ledger;
import io.javalin.Javalin;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

/**
 * Starts your LedgerApp on a free port on 127.0.0.1 and sends it requests. Named CheckServer so
 * it never clashes with a helper of your own.
 */
final class CheckServer implements AutoCloseable {

    private final Javalin app;
    private final HttpClient http = HttpClient.newHttpClient();

    private CheckServer(Javalin app) {
        this.app = app;
    }

    static CheckServer start(Ledger ledger) {
        return new CheckServer(new LedgerApp(ledger).javalin().start("127.0.0.1", 0));
    }

    HttpResponse<String> get(String path) throws Exception {
        return http.send(HttpRequest.newBuilder(uri(path)).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    HttpResponse<String> post(String path, String json) throws Exception {
        return post(path, json, null);
    }

    HttpResponse<String> post(String path, String json, String idempotencyKey) throws Exception {
        HttpRequest.Builder b = HttpRequest.newBuilder(uri(path)).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json));
        if (idempotencyKey != null) b.header("Idempotency-Key", idempotencyKey);
        return http.send(b.build(), HttpResponse.BodyHandlers.ofString());
    }

    private URI uri(String path) {
        return URI.create("http://127.0.0.1:" + app.port() + path);
    }

    @Override
    public void close() {
        app.stop();
    }
}
