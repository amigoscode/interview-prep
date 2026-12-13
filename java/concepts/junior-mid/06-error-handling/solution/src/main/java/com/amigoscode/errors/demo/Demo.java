package com.amigoscode.errors.demo;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.amigoscode.errors.demo.Http.Reply;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Starts the real application, resets the database to five known orders, sends real HTTP requests
 * and prints each request, each response, what the application wrote to its log and what changed
 * in the database. Run it with ./demo (or .\demo on Windows). ./demo --help lists the scenarios.
 */
public final class Demo {

    private interface Scenario {
        void run(App app) throws Exception;
    }

    private record Entry(String task, String about, Scenario scenario) {
    }

    private static final Map<String, Entry> SCENARIOS = new LinkedHashMap<>();

    static {
        SCENARIOS.put("errors", new Entry("Tasks 1-3", "five client mistakes: status code, body and log (the default)", Demo::errors));
        SCENARIOS.put("validation", new Entry("Task 4", "an order with a blank postcode and a line of -5 keyboards", Demo::validation));
        SCENARIOS.put("duplicate", new Entry("Task 5", "a second order with a reference that is already used", Demo::duplicate));
        SCENARIOS.put("bug", new Entry("Task 6", "a real bug: what the client gets, what the log gets", Demo::bug));
    }

    public static void main(String[] args) throws Exception {
        String name = "errors";
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    printHelp();
                    return;
                }
                case "--scenario" -> {
                    if (++i >= args.length) {
                        System.out.println("--scenario needs a name");
                        System.out.println();
                        printHelp();
                        return;
                    }
                    name = args[i];
                }
                default -> {
                    System.out.println("Unknown option: " + args[i]);
                    System.out.println();
                    printHelp();
                    return;
                }
            }
        }
        Entry entry = SCENARIOS.get(name);
        if (entry == null) {
            System.out.println("Unknown scenario: " + name);
            System.out.println();
            printHelp();
            return;
        }
        if (!Db.isUp()) {
            return;
        }
        try (App app = App.start()) {
            System.out.println();
            System.out.println("Scenario: " + name + " | the database was reset to five orders: 1-2 PENDING, 3-4 PAID, 5 SHIPPED");
            entry.scenario().run(app);
            System.out.println();
        }
    }

    /** Sends one request, prints it, its response and what was logged while it ran. */
    private static Reply call(App app, String method, String path, String body) throws Exception {
        app.logs.drain();
        Reply reply = app.http.show(method, path, body);
        LogCapture.print(app.logs.drain());
        return reply;
    }

    // ---------------------------------------------------------------- errors (Tasks 1 to 3)

    private static void errors(App app) throws Exception {
        System.out.println("Five requests. In every one the CLIENT made the mistake, so every answer should be a 4xx,");
        System.out.println("and none of them is a reason to wake anybody up.");
        System.out.println();

        record Mistake(String title, String method, String path, String body, int shouldBe) {
        }
        List<Mistake> mistakes = List.of(
                new Mistake("1. An order that does not exist", "GET", "/api/orders/999", null, 404),
                new Mistake("2. A body that is not JSON (it stops halfway)", "POST", "/api/orders",
                        "{\"customer\": \"Nina Patel\", \"reference\": ", 400),
                new Mistake("3. A product the shop does not sell", "POST", "/api/orders", """
                        {"customer": "Nina Patel", "reference": "PO-2001",
                         "address": {"street": "8 Queen Square", "city": "Bath", "postcode": "BA1 2HN"},
                         "lines": [{"product": "PLAYSTATION", "quantity": 1}]}""", 400),
                new Mistake("4. A status that does not exist, in the filter", "GET", "/api/orders?status=DONE", null, 400),
                new Mistake("5. Cancelling an order that was already shipped", "POST", "/api/orders/5/cancel", null, 409));

        Map<Long, Map<String, String>> before = app.snapshot();
        List<String> summary = new ArrayList<>();
        int wrongStatus = 0;
        int leaks = 0;
        int notProblemJson = 0;
        int loggedAsError = 0;
        for (Mistake mistake : mistakes) {
            System.out.println(mistake.title());
            app.logs.drain();
            Reply reply = app.http.show(mistake.method(), mistake.path(), mistake.body());
            List<ILoggingEvent> logged = app.logs.drain();
            LogCapture.print(logged);
            boolean leak = Json.leaksInternals(reply.body());
            boolean statusOk = reply.status() == mistake.shouldBe();
            boolean error = LogCapture.hasError(logged);
            wrongStatus += statusOk ? 0 : 1;
            leaks += leak ? 1 : 0;
            loggedAsError += error ? 1 : 0;
            notProblemJson += reply.contentType().equals("application/problem+json") ? 0 : 1;
            summary.add(String.format("  %-48s got %d   should be %d   %-5s  %-15s  %s",
                    mistake.title(), reply.status(), mistake.shouldBe(), statusOk ? "ok" : "WRONG",
                    leak ? "LEAKS INTERNALS" : "no leak", error ? "LOGGED AS ERROR" : "no error logged"));
        }
        Db.printChanges(before, app.snapshot());
        System.out.println();
        summary.forEach(System.out::println);
        System.out.println();
        if (wrongStatus == 0 && leaks == 0 && notProblemJson == 0 && loggedAsError == 0) {
            System.out.println("RESULT: OK. 5 client mistakes, 5 answers in the 4xx range, all application/problem+json,");
            System.out.println("        no internals, nothing logged as an error.");
        } else {
            System.out.println("RESULT: 5 client mistakes. " + wrongStatus + " got the wrong status code. " + leaks
                    + " bodies show internals. " + notProblemJson + " are not application/problem+json.");
            System.out.println("        " + loggedAsError + " wrote an ERROR to the log.");
        }
    }

    // ---------------------------------------------------------------- validation (Task 4)

    private static void validation(App app) throws Exception {
        System.out.println("A client sends an order with a blank postcode, and a second line for -5 keyboards.");
        System.out.println("Address says @NotBlank postcode. OrderLine says @Positive quantity.");
        System.out.println();

        Map<Long, Map<String, String>> before = app.snapshot();
        Reply reply = call(app, "POST", "/api/orders", """
                {
                  "customer": "Nina Patel",
                  "reference": "PO-2001",
                  "address": {"street": "8 Queen Square", "city": "Bath", "postcode": ""},
                  "lines": [
                    {"product": "MOUSE", "quantity": 2},
                    {"product": "KEYBOARD", "quantity": -5}
                  ]
                }
                """);
        Map<Long, Map<String, String>> after = app.snapshot();
        Db.printChanges(before, after);
        System.out.println();

        boolean saved = after.size() > before.size();
        boolean namesFields = reply.body().contains("address.postcode") && reply.body().contains("lines[1].quantity");
        if (saved) {
            Map<String, String> row = after.get(after.keySet().stream().max(Long::compare).orElseThrow());
            System.out.println("RESULT: INVALID ORDER SAVED. Status " + reply.status() + ". An order with no postcode, for -5 keyboards,");
            System.out.println("        with a total of " + row.get("total") + ".");
        } else if (reply.status() == 400 && namesFields) {
            System.out.println("RESULT: OK. 400, nothing saved, and the body names both nested fields: address.postcode and lines[1].quantity.");
        } else {
            System.out.println("RESULT: NOT THERE YET. Nothing was saved, but the answer is " + reply.status()
                    + (namesFields ? "." : " and the body does not name address.postcode and lines[1].quantity."));
        }
    }

    // ---------------------------------------------------------------- duplicate (Task 5)

    private static void duplicate(App app) throws Exception {
        System.out.println("Order 1 has the reference PO-1001. A client sends a new, valid order with the same reference.");
        System.out.println("The database has a unique constraint on orders.reference.");
        System.out.println();

        Map<Long, Map<String, String>> before = app.snapshot();
        Reply reply = call(app, "POST", "/api/orders", """
                {
                  "customer": "Nina Patel",
                  "reference": "PO-1001",
                  "address": {"street": "8 Queen Square", "city": "Bath", "postcode": "BA1 2HN"},
                  "lines": [{"product": "MOUSE", "quantity": 2}]
                }
                """);
        Db.printChanges(before, app.snapshot());
        System.out.println();

        boolean leak = Json.leaksInternals(reply.body());
        if (reply.status() == 409 && !leak && reply.body().contains("PO-1001")) {
            System.out.println("RESULT: OK. 409 Conflict, the detail names the reference, and no SQL left the server.");
        } else {
            System.out.println("RESULT: " + (reply.status() == 409 ? "409" : "WRONG STATUS: " + reply.status() + ", should be 409")
                    + (leak ? ". The body shows SQL or class names." : ".")
                    + (reply.body().contains("PO-1001") ? "" : " The detail does not name the reference."));
        }
    }

    // ---------------------------------------------------------------- bug (Task 6)

    private static void bug(App app) throws Exception {
        System.out.println("The reporting screen asks for the average total of the PAID orders, then of the CANCELLED");
        System.out.println("ones. There are no cancelled orders, and averageTotal divides by the count: a real bug.");
        System.out.println();

        call(app, "GET", "/api/orders/average-total?status=PAID", null);
        app.logs.drain();
        Reply reply = app.http.show("GET", "/api/orders/average-total?status=CANCELLED", null);
        List<ILoggingEvent> logged = app.logs.drain();
        LogCapture.print(logged);

        String errorId = Json.field(reply.body(), "errorId");
        List<ILoggingEvent> errors = logged.stream().filter(event -> event.getLevel().toString().equals("ERROR")).toList();
        String logLine = errors.isEmpty() ? "" : errors.get(0).getFormattedMessage();
        List<String> missing = new ArrayList<>();
        if (reply.status() != 500) {
            missing.add("the status is " + reply.status() + ", not 500");
        }
        if (Json.leaksInternals(reply.body())) {
            missing.add("the body shows internals");
        }
        if (errors.size() != 1 || errors.get(0).getThrowableProxy() == null) {
            missing.add("the log should have exactly one ERROR, with the stack trace (it has " + errors.size() + ")");
        }
        if (!logLine.contains("GET") || !logLine.contains("/api/orders/average-total")) {
            missing.add("the log line does not say which request failed");
        }
        if (errorId == null) {
            missing.add("the body has no errorId");
        } else if (!logLine.contains(errorId)) {
            missing.add("the log line does not contain the errorId " + errorId);
        }
        if (missing.isEmpty()) {
            System.out.println("RESULT: OK. 500 with no internals. One ERROR in the log with the request and the stack trace,");
            System.out.println("        and errorId " + errorId + " in both, so support can find it.");
        } else {
            String all = String.join("; ", missing);
            System.out.println("RESULT: NOT THERE YET. " + Character.toUpperCase(all.charAt(0)) + all.substring(1) + ".");
        }
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [--scenario <name>]        (Windows: .\\demo [--scenario <name>])");
        System.out.println();
        System.out.println("Every run starts the application, resets the database to the same five orders,");
        System.out.println("sends real HTTP requests and prints what came back, what was logged and what changed.");
        System.out.println();
        System.out.println("Scenarios:");
        SCENARIOS.forEach((name, entry) ->
                System.out.printf("  %-12s %-10s %s%n", name, entry.task(), entry.about()));
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario validation");
        System.out.println("  ./demo --scenario bug");
    }

    private Demo() {
    }
}
