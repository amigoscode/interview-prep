package com.amigoscode.observability.demo;

import static com.amigoscode.observability.demo.Tool.cut;
import static com.amigoscode.observability.demo.Tool.line;
import static com.amigoscode.observability.demo.Tool.n;

import com.amigoscode.observability.demo.LogRecorder.Line;
import com.amigoscode.observability.demo.Tool.App;
import com.amigoscode.observability.demo.Tool.Reply;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.payment.PaymentServiceStub.Received;
import com.amigoscode.observability.tracing.SpanRecorder;
import io.micrometer.core.instrument.Meter;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.sdk.trace.data.SpanData;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Starts the application, sends 50 orders at the same moment with X-Request-Id req-001 to req-050
 * (as a gateway in front of the service would), and then looks at ONE request the way you would
 * after a support ticket: every log line of it, on every thread and in both services, what the
 * payment service received, its trace, and the metrics. ./inspect --help lists the flags.
 */
public final class Inspect {

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneOffset.UTC);
    private static final int REQUESTS = 50;

    public static void main(String[] args) throws Exception {
        String wanted = null;
        int requests = REQUESTS;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--help", "-h" -> {
                    printHelp();
                    return;
                }
                case "--request-id" -> wanted = i + 1 < args.length ? args[++i] : null;
                case "--requests" -> requests = i + 1 < args.length ? Integer.parseInt(args[++i]) : REQUESTS;
                default -> {
                    System.out.println("Unknown option: " + args[i]);
                    System.out.println();
                    printHelp();
                    return;
                }
            }
        }
        int count = Math.max(1, Math.min(requests, 999));
        int failing = Math.max(1, count * 3 / 4);
        String requestId = wanted != null ? wanted : id(failing);

        App app = Tool.start();
        try {
            System.out.println();
            System.out.println("Sent " + count + " orders at the same moment, with X-Request-Id " + id(1) + " to " + id(count)
                    + ". Request " + id(failing) + " is paid with an expired card.");
            List<Reply> replies = Tool.orders(app, count, n -> n == failing, Inspect::id);
            inspect(app, replies, requestId);
        } finally {
            app.context().close();
        }
        System.exit(0);
    }

    private static String id(int number) {
        return String.format("req-%03d", number);
    }

    private static void inspect(App app, List<Reply> replies, String requestId) {
        Reply reply = replies.stream()
                .filter(r -> requestId.equals(id(r.number())) || requestId.equals(r.requestId()))
                .findFirst().orElse(null);
        System.out.println();
        System.out.println("REQUEST " + requestId);
        if (reply == null) {
            System.out.println("  No request was sent with that id. Try one from " + id(1) + " to " + id(replies.size()) + ".");
            return;
        }
        line("  answer:", reply.status() + " " + cut(reply.body(), 150));
        line("  X-Request-Id in the answer:", reply.requestId() == null ? "(no header)" : reply.requestId());
        String orderId = reply.orderId();

        List<Line> lines = app.logs().lines();
        List<Line> found = lines.stream().filter(l -> l.text().contains(requestId)).toList();
        System.out.println();
        Set<String> threads = found.stream().map(Line::thread).collect(Collectors.toCollection(LinkedHashSet::new));
        Set<String> parts = found.stream().map(Tool::source).collect(Collectors.toCollection(LinkedHashSet::new));
        System.out.println("EVERY LOG LINE THAT CONTAINS " + requestId + " (" + found.size() + " of " + n(lines.size())
                + " lines, " + threads.size() + " threads, " + parts.size() + " parts of the system)");
        if (found.isEmpty()) {
            System.out.println("  None. No line printed on the console contains " + requestId + ".");
            List<Line> mentioning = lines.stream()
                    .filter(l -> l.event().getFormattedMessage().matches("(?i).*\\border " + orderId + "\\b.*")).toList();
            System.out.println("  The order service called it order " + orderId + ". Searching for \"order " + orderId + "\" instead finds "
                    + mentioning.size() + " lines:");
            mentioning.forEach(Inspect::printLine);
            System.out.println("  The price, the fraud check and the email lines of that order are in the log too, somewhere,"
                    + " but nothing in them says so.");
        } else {
            found.forEach(Inspect::printLine);
        }

        System.out.println();
        System.out.println("WHAT THE PAYMENT SERVICE RECEIVED FOR ORDER " + orderId);
        Received received = app.bean(PaymentServiceStub.class).received().stream()
                .filter(r -> String.valueOf(r.orderId()).equals(orderId)).findFirst().orElse(null);
        if (received == null) {
            System.out.println("  Nothing: the order never reached the payment service.");
        } else {
            line("  traceparent:", received.traceparent() == null ? "(no header)" : received.traceparent());
            line("  X-Request-Id:", received.requestId() == null ? "(no header)" : received.requestId());
            line("  served by thread:", received.thread());
        }

        System.out.println();
        String traceId = traceIdOf(found, received);
        if (traceId == null) {
            System.out.println("TRACE");
            System.out.println("  No trace id: no log line could be tied to this request, and the payment service received no"
                    + " traceparent.");
        } else {
            List<SpanData> trace = app.bean(SpanRecorder.class).trace(traceId);
            System.out.println("TRACE " + traceId + " (" + trace.size() + " spans)");
            if (trace.isEmpty()) {
                System.out.println("  No span was recorded for it: the trace was not sampled.");
            } else {
                printTree(trace);
            }
        }

        System.out.println();
        printMeters(app.bean(MeterRegistry.class), 15);
    }

    private static void printLine(Line l) {
        String more = l.printedLines() > 1 ? " (+" + (l.printedLines() - 1) + " lines)" : "";
        System.out.printf("  %s  %-19s %-16s %-5s %s%n", TIME.format(Instant.ofEpochMilli(l.event().getTimeStamp())),
                cut(l.thread(), 19), cut(Tool.source(l), 16), l.event().getLevel(),
                cut(l.event().getFormattedMessage(), 90) + more);
    }

    private static String traceIdOf(List<Line> lines, Received received) {
        if (received != null && received.traceId() != null) {
            return received.traceId();
        }
        return lines.stream().map(l -> l.mdc("traceId")).filter(id -> id != null).findFirst().orElse(null);
    }

    /** The spans of one trace as a tree: every span under its parent, in the order they started. */
    static void printTree(List<SpanData> trace) {
        Set<String> ids = trace.stream().map(SpanData::getSpanId).collect(Collectors.toSet());
        long start = trace.stream().mapToLong(SpanData::getStartEpochNanos).min().orElse(0);
        for (SpanData root : trace) {
            if (!ids.contains(root.getParentSpanId())) {
                printSpan(root, trace, start, 0);
            }
        }
        System.out.println("  (a payment-service span is not in the list: it runs in \"another service\" that has no recorder)");
    }

    private static void printSpan(SpanData span, List<SpanData> trace, long start, int depth) {
        String details = attributes(span);
        System.out.printf("  %s%-6s %-34s %s  +%d ms, %d ms%s%n", "  ".repeat(depth), span.getKind(), span.getName(),
                span.getSpanId(), (span.getStartEpochNanos() - start) / 1_000_000,
                Math.max(0, (span.getEndEpochNanos() - span.getStartEpochNanos()) / 1_000_000),
                details.isEmpty() ? "" : "  " + details);
        trace.stream().filter(child -> child.getParentSpanId().equals(span.getSpanId()))
                .forEach(child -> printSpan(child, trace, start, depth + 1));
    }

    private static String attributes(SpanData span) {
        List<String> shown = new ArrayList<>();
        for (String key : List.of("status", "outcome", "user.id", "order.id", "uri")) {
            String value = span.getAttributes().get(AttributeKey.stringKey(key));
            if (value != null) {
                shown.add(key + "=" + value);
            }
        }
        return String.join(" ", shown);
    }

    /** Every meter name with its number of time series: one per distinct combination of tag values. */
    static void printMeters(MeterRegistry registry, int top) {
        Map<String, List<Meter>> byName = registry.getMeters().stream()
                .collect(Collectors.groupingBy(m -> m.getId().getName(), TreeMap::new, Collectors.toList()));
        List<Map.Entry<String, List<Meter>>> sorted = byName.entrySet().stream()
                .sorted(Comparator.comparingInt((Map.Entry<String, List<Meter>> e) -> -e.getValue().size())
                        .thenComparing(Map.Entry::getKey))
                .toList();
        System.out.println("METERS (" + byName.size() + " names, " + n(registry.getMeters().size()) + " time series; the "
                + Math.min(top, sorted.size()) + " with the most series)");
        System.out.printf("  %-42s %8s  %s%n", "name", "series", "tag keys");
        sorted.stream().limit(top).forEach(e -> System.out.printf("  %-42s %8s  %s%n", cut(e.getKey(), 42),
                n(e.getValue().size()), e.getValue().get(0).getId().getTags().stream().map(t -> t.getKey())
                        .collect(Collectors.joining(", "))));
        if (byName.containsKey("orders.failed") && sorted.stream().limit(top).noneMatch(e -> e.getKey().equals("orders.failed"))) {
            List<Meter> failed = byName.get("orders.failed");
            System.out.printf("  %-42s %8s  %s%n", "orders.failed", n(failed.size()), failed.get(0).getId().getTags().stream()
                    .map(t -> t.getKey()).collect(Collectors.joining(", ")));
        }
    }

    static String describe(Meter.Id id) {
        return id.getName() + id.getTags().stream().map(t -> t.getKey() + "=" + t.getValue())
                .collect(Collectors.joining(", ", "{", "}"));
    }

    private static void printHelp() {
        System.out.println("Usage: ./inspect [options]        (Windows: .\\inspect [options])");
        System.out.println();
        System.out.println("Sends 50 orders at the same moment with X-Request-Id req-001 to req-050 (req-037 fails),");
        System.out.println("then prints, for one request: every log line that contains its id (all threads, both");
        System.out.println("services), what the payment service received, the trace tree, and every meter name with");
        System.out.println("its number of time series.");
        System.out.println();
        System.out.println("  --request-id <id>   the request to look at (default: req-037, the one that fails)");
        System.out.println("  --requests <n>      how many orders to send (default: 50)");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./inspect");
        System.out.println("  ./inspect --request-id req-012");
    }

    private Inspect() {
    }
}
