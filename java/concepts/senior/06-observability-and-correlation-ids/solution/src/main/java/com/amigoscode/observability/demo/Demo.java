package com.amigoscode.observability.demo;

import static com.amigoscode.observability.demo.Tool.cut;
import static com.amigoscode.observability.demo.Tool.line;
import static com.amigoscode.observability.demo.Tool.n;

import com.amigoscode.observability.demo.LogRecorder.Line;
import com.amigoscode.observability.demo.Tool.App;
import com.amigoscode.observability.demo.Tool.Reply;
import com.amigoscode.observability.metrics.OrderMetrics;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.payment.PaymentServiceStub.Received;
import com.amigoscode.observability.tracing.SpanRecorder;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Starts the real application (and the payment service next to it), sends orders at it at the
 * same moment, and prints what the logs, the traces and the metrics make of it. Run it with
 * ./demo (or .\demo on Windows). ./demo --help lists the flags.
 *
 * Every run starts a fresh application, and everything is kept in memory, so every run starts
 * from a clean state.
 */
public final class Demo {

    private record Options(Scenario scenario, int requests) {
    }

    public static void main(String[] args) throws Exception {
        Options options;
        try {
            options = parse(args);
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
            System.out.println();
            printHelp();
            return;
        }
        if (options == null) {
            printHelp();
            return;
        }
        App app = Tool.start();
        try {
            System.out.println();
            switch (options.scenario()) {
                case ORDERS -> orders(app, options.requests());
                case TRACE -> trace(app, options.requests());
                case JSON -> json(app, options.requests());
                case METRICS -> metrics(app, options.requests());
            }
            System.out.println();
        } finally {
            app.context().close();
        }
        System.exit(0);
    }

    /** The order that fails in a run of {@code requests}: number 37 of 50. */
    private static int failing(int requests) {
        return Math.max(1, requests * 3 / 4);
    }

    // ---- orders: 50 at once, one fails ------------------------------------------------------------

    private static void orders(App app, int requests) throws Exception {
        int failing = failing(requests);
        System.out.println("Scenario: orders | " + n(requests) + " orders at the same moment, number " + failing
                + " is paid with an expired card");
        System.out.println();

        List<Reply> replies = Tool.orders(app, requests, n -> n == failing, n -> null);
        Reply failed = replies.get(failing - 1);
        List<Line> lines = app.logs().lines();

        line("Answered 201 Created:", n(count(replies, 201)));
        line("Answered 422:", n(count(replies, 422)) + "   (order " + failed.orderId() + ": "
                + cut(String.valueOf(Tool.json(failed.body(), "detail")), 60) + ")");
        line("X-Request-Id in the answers:", replies.stream().anyMatch(r -> r.requestId() != null)
                ? "yes, for example " + failed.requestId() + " (the failed one)" : "none");
        System.out.println();

        printTheWall(lines);
        System.out.println();
        System.out.println("Order " + failed.orderId() + " failed. Which of these lines belong to that request?");
        System.out.println("Only the ones that happen to print its order number. The price, the fraud check and the");
        System.out.println("payment service's lines do not say which order they were for, and " + n(requests)
                + " orders were in flight.");
        System.out.println();

        Set<String> requestIds = replies.stream().map(Reply::requestId).filter(id -> id != null)
                .collect(Collectors.toSet());
        printSources(lines, requestIds);

        int carrying = (int) lines.stream().filter(l -> carriesOneOf(l, requestIds)).count();
        List<Line> ofTheFailure = failed.requestId() == null ? List.of()
                : lines.stream().filter(l -> l.text().contains(failed.requestId())).toList();
        if (!ofTheFailure.isEmpty()) {
            System.out.println();
            System.out.println("SEARCH THE LOG FOR " + failed.requestId() + " (" + ofTheFailure.size() + " lines)");
            ofTheFailure.forEach(l -> System.out.println("  " + cut(l.shown(), 200)));
        }
        System.out.println();
        if (carrying == lines.size() && !lines.isEmpty()) {
            System.out.println("RESULT: OK. " + n(lines.size()) + " log lines, " + n(carrying) + " carry a request id; failing request "
                    + failed.requestId() + " has " + ofTheFailure.size() + " lines.");
        } else {
            System.out.println("RESULT: LOST. " + n(lines.size()) + " log lines, " + n(carrying) + " carry a request id. "
                    + (carrying == 0 ? "Nothing ties the lines of the failed order together."
                    : n(lines.size() - carrying) + " lines cannot be tied to the request that wrote them."));
        }
    }

    /** 16 lines of the log, as the console printed them, around the error. */
    private static void printTheWall(List<Line> lines) {
        int error = 0;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).event().getLevel().toString().equals("ERROR")) {
                error = i;
                break;
            }
        }
        int from = Math.max(0, Math.min(error - 8, lines.size() - 16));
        int to = Math.min(lines.size(), from + 16);
        System.out.println("THE LOG, AS THE CONSOLE PRINTED IT (lines " + (from + 1) + " to " + to + " of " + n(lines.size())
                + ", around the error)");
        for (int i = from; i < to; i++) {
            Line l = lines.get(i);
            String more = l.printedLines() > 1 ? "   (+" + (l.printedLines() - 1) + " lines of stack trace)" : "";
            System.out.println("  " + cut(l.shown(), 190) + more);
        }
    }

    private static void printSources(List<Line> lines, Set<String> requestIds) {
        System.out.println("WHERE THE LINES CAME FROM");
        System.out.printf("  %-18s %-24s %7s %18s%n", "part", "threads (for example)", "lines", "with a request id");
        Map<String, List<Line>> bySource = new LinkedHashMap<>();
        Tool.SOURCES.forEach(source -> bySource.put(source, new ArrayList<>()));
        lines.forEach(l -> bySource.get(Tool.source(l)).add(l));
        bySource.forEach((source, ofSource) -> {
            if (ofSource.isEmpty()) {
                return;
            }
            long carrying = ofSource.stream().filter(l -> carriesOneOf(l, requestIds)).count();
            System.out.printf("  %-18s %-24s %7s %18s%n", source, cut(ofSource.get(0).thread(), 24), n(ofSource.size()),
                    n(carrying));
        });
    }

    /** True when what the console printed contains one of the ids. The MDC alone is not enough: you search text. */
    private static boolean carriesOneOf(Line line, Set<String> requestIds) {
        return requestIds.stream().anyMatch(line.text()::contains);
    }

    // ---- trace: across the HTTP call ---------------------------------------------------------------

    private static void trace(App app, int requests) throws Exception {
        int failing = failing(requests);
        System.out.println("Scenario: trace | " + n(requests) + " orders at the same moment; follow number " + failing
                + " (expired card) into the payment service");
        System.out.println();

        List<Reply> replies = Tool.orders(app, requests, n -> n == failing, n -> null);
        String orderId = replies.get(failing - 1).orderId();
        Received received = app.bean(PaymentServiceStub.class).received().stream()
                .filter(r -> String.valueOf(r.orderId()).equals(orderId)).findFirst().orElse(null);
        List<Line> lines = app.logs().lines();
        List<Line> orderSide = lines.stream()
                .filter(l -> orderId.equals(l.mdc("orderId")) && !Tool.source(l).equals("payment service")).toList();
        List<Line> paymentSide = lines.stream()
                .filter(l -> Tool.source(l).equals("payment service") && mentionsOrder(l, orderId)).toList();

        System.out.println("WHAT THE PAYMENT SERVICE RECEIVED FOR ORDER " + orderId);
        line("  traceparent:", received == null || received.traceparent() == null ? "(no header)" : received.traceparent());
        line("  X-Request-Id:", received == null || received.requestId() == null ? "(no header)" : received.requestId());
        System.out.println();
        System.out.println("TRACE IDS IN THE LOG LINES OF ORDER " + orderId);
        printTraceIds("  order service", orderSide);
        printTraceIds("  payment service", paymentSide);
        System.out.println();

        String traceId = received == null ? null : received.traceId();
        List<SpanData> trace = traceId == null ? List.of() : app.bean(SpanRecorder.class).trace(traceId);
        if (traceId != null) {
            System.out.println("THE TRACE " + traceId + " (" + trace.size() + " spans recorded)");
            if (trace.isEmpty()) {
                System.out.println("  none: the traceparent ends in -00, \"not sampled\", so no span was recorded");
            } else {
                Inspect.printTree(trace);
            }
            System.out.println();
        }

        Set<String> orderTraceIds = traceIdsOf(orderSide);
        Set<String> paymentTraceIds = traceIdsOf(paymentSide);
        if (received == null || received.traceparent() == null) {
            System.out.println("RESULT: NOT PROPAGATED. The payment service received no traceparent header: its lines cannot be"
                    + " joined to the order service's lines of order " + orderId + ".");
        } else if (orderTraceIds.size() != 1 || !orderTraceIds.equals(paymentTraceIds)) {
            System.out.println("RESULT: SPLIT. The order service logged trace ids " + orderTraceIds + ", the payment service "
                    + paymentTraceIds + ".");
        } else if (trace.isEmpty()) {
            System.out.println("RESULT: NOT SAMPLED. Trace " + traceId + " reached the payment service and both services log it,"
                    + " but no span was recorded.");
        } else {
            System.out.println("RESULT: OK. Trace " + traceId + " reached the payment service: " + (orderSide.size()
                    + paymentSide.size()) + " lines in 2 services carry it, and the trace has " + trace.size() + " spans.");
        }
    }

    private static boolean mentionsOrder(Line line, String orderId) {
        String message = line.event().getFormattedMessage();
        return message.contains("order " + orderId + ":") || message.contains("order " + orderId + " ");
    }

    private static Set<String> traceIdsOf(List<Line> lines) {
        return lines.stream().map(l -> l.mdc("traceId") == null ? "(none)" : l.mdc("traceId"))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    private static void printTraceIds(String label, List<Line> lines) {
        Map<String, Long> counts = lines.stream().collect(Collectors.groupingBy(
                l -> l.mdc("traceId") == null ? "(none)" : l.mdc("traceId"), TreeMap::new, Collectors.counting()));
        line(label + ":", counts.isEmpty() ? "(no lines)" : counts.entrySet().stream()
                .map(e -> e.getKey() + " in " + e.getValue() + (e.getValue() == 1 ? " line" : " lines"))
                .collect(Collectors.joining(", ")));
    }

    // ---- json: the line of the failure --------------------------------------------------------------

    private static void json(App app, int requests) throws Exception {
        int failing = failing(requests);
        System.out.println("Scenario: json | " + n(requests) + (requests == 1 ? " order, paid" : " orders, number " + failing
                + " is paid") + " with an expired card");
        System.out.println();

        List<Reply> replies = Tool.orders(app, requests, n -> n == failing, n -> null);
        Reply failed = replies.get(failing - 1);
        String orderId = failed.orderId();
        if (failed.status() != 422 || orderId == null) {
            System.out.println("RESULT: UNEXPECTED ANSWER. Expected a 422 for the order with the expired card, got "
                    + failed.status() + ": " + cut(failed.body(), 200));
            return;
        }
        Line failure = app.logs().lines().stream()
                .filter(l -> l.event().getThrowableProxy() != null && orderId.equals(l.mdc("orderId")))
                .findFirst().orElse(null);
        if (failure == null) {
            System.out.println("RESULT: NO LINE. The order service logged no error for order " + orderId + ".");
            return;
        }
        String text = failure.text().stripTrailing();
        List<String> printed = text.lines().toList();
        System.out.println("THE ERROR LINE OF ORDER " + orderId + ", AS THE CONSOLE PRINTED IT (" + printed.size()
                + (printed.size() == 1 ? " line)" : " lines)"));
        printed.stream().limit(8).forEach(l -> System.out.println("  " + cut(l, 200)));
        if (printed.size() > 8) {
            System.out.println("  ... " + (printed.size() - 8) + " more lines");
        }
        System.out.println();

        boolean isJson = printed.size() == 1 && text.startsWith("{") && text.endsWith("}");
        if (!isJson) {
            System.out.println("RESULT: TEXT. One log event, " + printed.size() + " lines on the console. A search for a field"
                    + " means a regular expression, and only the first line has a timestamp and a level.");
            return;
        }
        System.out.println("THE SAME LINE, FIELD BY FIELD (the fields a log tool can filter on)");
        List<String> missing = new ArrayList<>();
        for (String field : List.of("@timestamp", "log.level", "process.thread.name", "service.name", "requestId",
                "traceId", "spanId", "orderId", "message", "error.type", "error.message")) {
            String value = jsonField(text, field);
            line("  " + field, value == null ? "(missing)" : cut(value, 90));
            if (value == null && List.of("requestId", "traceId", "orderId").contains(field)) {
                missing.add(field);
            }
        }
        System.out.println();
        if (missing.isEmpty()) {
            System.out.println("RESULT: JSON. One log event, one line, with requestId, traceId and orderId as fields, and the"
                    + " stack trace inside it.");
        } else {
            System.out.println("RESULT: JSON, BUT " + String.join(", ", missing) + (missing.size() == 1 ? " IS" : " ARE")
                    + " MISSING. One line per event, but it cannot be filtered on everything yet.");
        }
    }

    /** A field of a JSON log line: "log.level" is {"log":{"level":...}} in ECS, or a key with a dot in it. */
    private static String jsonField(String json, String path) {
        String direct = Tool.json(json, path.replace(".", "\\."));
        if (direct != null) {
            return direct;
        }
        String[] parts = path.split("\\.");
        String last = parts[parts.length - 1];
        int at = 0;
        for (int i = 0; i < parts.length - 1; i++) {
            at = json.indexOf("\"" + parts[i] + "\":{", at);
            if (at < 0) {
                return null;
            }
        }
        return Tool.json(json.substring(at), last);
    }

    // ---- metrics: the cardinality trap ----------------------------------------------------------------

    private static void metrics(App app, int requests) throws Exception {
        System.out.println("Scenario: metrics | " + n(requests) + " orders from " + n(requests) + " users, every 5th paid with an"
                + " expired card");
        System.out.println();

        List<Reply> replies = Tool.orders(app, requests, n -> n % 5 == 0, n -> null);
        MeterRegistry registry = app.bean(MeterRegistry.class);
        List<Meter> failedSeries = List.copyOf(registry.find(OrderMetrics.FAILED).meters());
        double failedCount = failedSeries.stream().mapToDouble(m -> ((Counter) m).count()).sum();

        line("Answered 201 Created:", n(count(replies, 201)));
        line("Answered 422:", n(count(replies, 422)));
        line("orders.failed, counted:", n((long) failedCount));
        line("orders.failed, time series:", n(failedSeries.size()));
        failedSeries.stream().limit(3).forEach(m -> System.out.println("    " + Inspect.describe(m.getId())));
        if (failedSeries.size() > 3) {
            System.out.println("    ... " + n(failedSeries.size() - 3) + " more");
        }
        System.out.println();
        Inspect.printMeters(registry, 8);
        System.out.println();

        int refused = count(replies, 422);
        if (failedSeries.size() > 2) {
            System.out.println("RESULT: EXPLODED. " + n(refused) + " refused orders made " + n(failedSeries.size())
                    + " time series of orders.failed: one for every user and order. A metrics backend stores and bills each one.");
        } else {
            System.out.println("RESULT: OK. " + n(refused) + " refused orders, " + n(failedSeries.size()) + " time series of "
                    + "orders.failed (endpoint and reason). Which user and which order is in the logs and the traces.");
        }
    }

    // ---- shared -----------------------------------------------------------------------------------

    private static int count(List<Reply> replies, int status) {
        return (int) replies.stream().filter(r -> r.status() == status).count();
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.ORDERS;
        Integer requests = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--requests" -> requests = number(value(args, ++i, arg), arg, 1, 5_000);
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        return new Options(scenario, requests == null ? scenario.defaultRequests() : requests);
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static int number(String value, String option, int min, int max) {
        try {
            int number = Integer.parseInt(value.replace(",", "").replace("_", ""));
            if (number < min || number > max) {
                throw new NumberFormatException();
            }
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be a number from " + min + " to " + max + ", got: " + value);
        }
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [options]        (Windows: .\\demo [options])");
        System.out.println();
        System.out.println("  --scenario <name>   what to show (default: orders)");
        System.out.println("  --requests <n>      how many orders to send at the same moment (default depends on the scenario)");
        System.out.println();
        System.out.println("Scenarios:");
        for (Scenario scenario : Scenario.values()) {
            System.out.printf("  %-9s tasks %-4s %5s %s%n", scenario.flag(), scenario.tasks(),
                    n(scenario.defaultRequests()), scenario.summary());
        }
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --requests 5                     five orders: is it easier to tell them apart?");
        System.out.println("  ./demo --scenario trace");
    }

    private Demo() {
    }
}
