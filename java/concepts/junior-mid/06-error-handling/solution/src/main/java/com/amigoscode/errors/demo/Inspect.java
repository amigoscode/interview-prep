package com.amigoscode.errors.demo;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.amigoscode.errors.demo.Http.Reply;
import java.util.ArrayList;
import java.util.List;

/**
 * The error contract of this application at a glance: a fixed set of probe requests, each one a
 * mistake a client can make (or a real bug), with the status code it got, the one it should get,
 * the type of the body and what the application wrote to its log.
 *
 * Run it with ./inspect (or .\inspect on Windows). It resets the database, like ./demo.
 */
public final class Inspect {

    public static void main(String[] args) throws Exception {
        boolean bodies = false;
        boolean log = false;
        for (String arg : args) {
            switch (arg) {
                case "--bodies" -> bodies = true;
                case "--log" -> log = true;
                default -> {
                    System.out.println("Usage: ./inspect [--bodies] [--log]     (Windows: .\\inspect ...)");
                    System.out.println();
                    System.out.println("  (no option)   the table of probe requests");
                    System.out.println("  --bodies      also print the body of every response");
                    System.out.println("  --log         also print every log entry each request caused");
                    return;
                }
            }
        }
        if (!Db.isUp()) {
            return;
        }
        try (App app = App.start()) {
            probes(app, bodies, log);
            app.reset();
            System.out.println();
        }
    }

    /** Extra things a probe can require besides the status code. Returns a complaint, or null. */
    private interface Extra {
        String check(Reply reply);
    }

    private record Probe(String what, String method, String path, String body, String contentType, int shouldBe, Extra extra) {

        Probe(String what, String method, String path, String body, int shouldBe) {
            this(what, method, path, body, "application/json", shouldBe, null);
        }

        Probe with(Extra extra) {
            return new Probe(what, method, path, body, contentType, shouldBe, extra);
        }
    }

    private static final String ADDRESS = "\"address\":{\"street\":\"8 Queen Square\",\"city\":\"Bath\",\"postcode\":\"BA1 2HN\"}";
    private static final String VALID_ORDER =
            "{\"customer\":\"Nina Patel\",\"reference\":\"PO-2001\"," + ADDRESS + ",\"lines\":[{\"product\":\"MOUSE\",\"quantity\":2}]}";

    private static Extra names(String... fields) {
        return reply -> {
            for (String field : fields) {
                if (!reply.body().contains("\"" + field + "\"")) {
                    return "does not name " + field;
                }
            }
            return null;
        };
    }

    private static void probes(App app, boolean bodies, boolean log) throws Exception {
        List<Probe> probes = List.of(
                new Probe("reads an order that does not exist", "GET", "/api/orders/999", null, 404),
                new Probe("uses an id that is not a number", "GET", "/api/orders/abc", null, 400),
                new Probe("filters by a status that does not exist", "GET", "/api/orders?status=DONE", null, 400),
                new Probe("asks for a URL that does not exist", "GET", "/api/nope", null, 404),
                new Probe("uses a method the URL does not have", "DELETE", "/api/orders", null, 405)
                        .with(reply -> reply.header("Allow") == null ? "no Allow header" : null),
                new Probe("sends a body that is not JSON", "POST", "/api/orders", "{\"customer\": \"Nina\", ", 400),
                new Probe("sends JSON as text/plain", "POST", "/api/orders", VALID_ORDER, "text/plain", 415, null),
                new Probe("orders a product that does not exist", "POST", "/api/orders", VALID_ORDER.replace("MOUSE", "PLAYSTATION"), 400),
                new Probe("leaves out the customer and the address", "POST", "/api/orders",
                        "{\"reference\":\"PO-2001\",\"lines\":[{\"product\":\"MOUSE\",\"quantity\":2}]}", 400)
                        .with(names("customer", "address")),
                new Probe("sends a blank postcode and a quantity of -5", "POST", "/api/orders",
                        VALID_ORDER.replace("BA1 2HN", "").replace("]}", ",{\"product\":\"KEYBOARD\",\"quantity\":-5}]}"), 400)
                        .with(names("address.postcode", "lines[1].quantity")),
                new Probe("reuses a reference (PO-1001)", "POST", "/api/orders", VALID_ORDER.replace("PO-2001", "PO-1001"), 409),
                new Probe("cancels a shipped order", "POST", "/api/orders/5/cancel", null, 409),
                new Probe("hits a real bug in the server", "GET", "/api/orders/average-total?status=CANCELLED", null, 500)
                        .with(reply -> Json.field(reply.body(), "errorId") == null ? "no errorId" : null));

        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"#", "THE CLIENT...", "REQUEST", "GOT", "SHOULD BE", "BODY TYPE", "LOGGED", "VERDICT"});
        List<String> details = new ArrayList<>();
        int right = 0;
        for (int i = 0; i < probes.size(); i++) {
            Probe probe = probes.get(i);
            app.reset();
            Reply reply = app.http.send(probe.method(), probe.path(), probe.body(), probe.contentType());
            List<ILoggingEvent> logged = app.logs.drain();

            List<String> complaints = new ArrayList<>();
            if (reply.status() != probe.shouldBe()) {
                complaints.add("wrong status");
            }
            if (reply.status() >= 400 && Json.leaksInternals(reply.body())) {
                complaints.add("leaks internals");
            }
            if (reply.status() >= 400 && !reply.contentType().equals("application/problem+json")) {
                complaints.add("not problem+json");
            }
            if (probe.shouldBe() < 500 && LogCapture.hasError(logged)) {
                complaints.add("4xx logged as ERROR");
            }
            if (probe.shouldBe() >= 500 && !LogCapture.hasError(logged)) {
                complaints.add("no ERROR logged");
            }
            if (probe.extra() != null) {
                String complaint = probe.extra().check(reply);
                if (complaint != null) {
                    complaints.add(complaint);
                }
            }
            right += complaints.isEmpty() ? 1 : 0;
            rows.add(new String[] {
                    String.valueOf(i + 1), probe.what(), probe.method() + " " + probe.path(),
                    String.valueOf(reply.status()), String.valueOf(probe.shouldBe()),
                    reply.body().isBlank() ? "(no body)" : reply.contentType().replace("application/", ""),
                    LogCapture.strongest(logged),
                    complaints.isEmpty() ? "ok" : "WRONG: " + String.join("; ", complaints)});
            StringBuilder detail = new StringBuilder("  " + (i + 1) + ". " + probe.method() + " " + probe.path()
                    + "  ->  " + reply.statusLine());
            if (bodies) {
                detail.append('\n').append(reply.body().isBlank() ? "     (no body)" : Json.pretty(reply.body()).indent(5).stripTrailing());
            }
            if (log) {
                detail.append('\n').append(logged.isEmpty() ? "     log: nothing" : String.join("\n",
                        logged.stream().map(event -> "     log: " + LogCapture.describe(event)).toList()));
            }
            details.add(detail.toString());
        }

        System.out.println();
        System.out.println("ERROR RESPONSES (" + probes.size() + " probe requests. The database is reset before each one)");
        System.out.println();
        printTable(rows);
        System.out.println();
        System.out.println("  " + right + " of " + probes.size() + " answers are right.");
        if (bodies || log) {
            System.out.println();
            System.out.println(bodies && log ? "RESPONSE BODIES AND LOG ENTRIES" : bodies ? "RESPONSE BODIES" : "LOG ENTRIES");
            System.out.println();
            details.forEach(detail -> {
                System.out.println(detail);
                System.out.println();
            });
        }
    }

    private static void printTable(List<String[]> rows) {
        int[] widths = new int[rows.get(0).length];
        for (String[] row : rows) {
            for (int c = 0; c < row.length; c++) {
                widths[c] = Math.max(widths[c], row[c].length());
            }
        }
        for (int r = 0; r < rows.size(); r++) {
            StringBuilder line = new StringBuilder("  ");
            for (int c = 0; c < widths.length; c++) {
                line.append(String.format("%-" + widths[c] + "s", rows.get(r)[c])).append("  ");
            }
            System.out.println(line.toString().stripTrailing());
            if (r == 0) {
                StringBuilder rule = new StringBuilder("  ");
                for (int width : widths) {
                    rule.append("-".repeat(width)).append("  ");
                }
                System.out.println(rule.toString().stripTrailing());
            }
        }
    }

    private Inspect() {
    }
}
