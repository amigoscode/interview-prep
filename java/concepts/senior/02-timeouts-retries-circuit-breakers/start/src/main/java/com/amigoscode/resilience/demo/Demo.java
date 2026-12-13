package com.amigoscode.resilience.demo;

import static com.amigoscode.resilience.demo.Tool.get;
import static com.amigoscode.resilience.demo.Tool.line;
import static com.amigoscode.resilience.demo.Tool.n;
import static com.amigoscode.resilience.demo.Tool.post;

import com.amigoscode.resilience.checkout.OrderBook;
import com.amigoscode.resilience.demo.Tool.Pending;
import com.amigoscode.resilience.demo.Tool.Reply;
import com.amigoscode.resilience.provider.FakeProvider;
import com.amigoscode.resilience.threads.ServerThreads;
import com.amigoscode.resilience.threads.ThreadReport;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Starts the real application with its fake provider, makes the provider misbehave, sends requests
 * at the checkout service and prints what happened. Run it with ./demo (or .\demo on Windows).
 * ./demo --help lists the scenarios. Every run starts a fresh application.
 */
public final class Demo {

    private static final Duration PATIENCE = Duration.ofSeconds(30);
    private static final String CHECKOUT = "{\"sku\":\"sku-1\",\"cardToken\":\"tok_visa\"}";

    private record Options(Scenario scenario, int requests) {
    }

    public static void main(String[] args) {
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
        String[] extra = options.scenario() == Scenario.BULKHEAD
                ? new String[] {"--spring.http.clients.read-timeout=10s"}
                : new String[0];
        try (ConfigurableApplicationContext context = Tool.startApplication(extra)) {
            HttpClient http = Tool.httpClient();
            String baseUrl = Tool.baseUrl(context);
            FakeProvider provider = context.getBean(FakeProvider.class);
            warmUp(http, baseUrl, context, provider);
            System.out.println();
            System.out.println("Scenario: " + options.scenario().flag() + " | requests: " + n(options.requests()));
            try {
                switch (options.scenario()) {
                    case HANG -> hang(options, context, http, baseUrl, provider, false);
                    case BULKHEAD -> hang(options, context, http, baseUrl, provider, true);
                    case RETRY_STORM -> retryStorm(options, http, baseUrl, provider);
                    case DECLINED -> declined(options, http, baseUrl, provider);
                    case DOUBLE_CHARGE -> doubleCharge(http, baseUrl, provider, context);
                    case OUTAGE -> outage(options, context, http, baseUrl, provider);
                    case FALLBACK -> fallback(http, baseUrl, provider, context);
                }
            } finally {
                provider.releaseAll();
            }
            System.out.println();
        }
        // A request thread still stuck on the provider must not keep the tool alive.
        System.exit(0);
    }

    // ---- hang / bulkhead ----------------------------------------------------------------------

    private static void hang(Options options, ConfigurableApplicationContext context, HttpClient http, String baseUrl,
                             FakeProvider provider, boolean bulkhead) {
        ServerThreads server = context.getBean(ServerThreads.class);
        int threads = server.maxThreads();
        String readTimeout = context.getEnvironment().getProperty("spring.http.clients.read-timeout", "not set (wait for ever)");
        System.out.println(bulkhead
                ? "The provider is slow: it holds every call. The read timeout is raised to 10 s for this run, so the"
                        + System.lineSeparator() + "timeout does not save you: only a limit on concurrent calls can."
                : "The provider stops answering: it holds every call and never replies.");
        System.out.println(n(options.requests()) + " customers open a product page at the same moment: GET /api/prices/sku-1.");
        line("Tomcat request threads:", threads + "   (server.tomcat.threads.max)");
        line("Read timeout:", readTimeout + "   (spring.http.clients.read-timeout)");
        System.out.println();

        provider.prices().hang();
        Pending pending = Tool.start(http, options.requests(), i -> get(baseUrl + "/api/prices/sku-1", PATIENCE));
        Tool.waitFor(1_000, () -> pending.done() == options.requests());

        List<ThreadReport.Line> snapshot = ThreadReport.requestThreads();
        long reading = ThreadReport.count(snapshot, ThreadReport.Activity.PROVIDER_READ);
        long permit = ThreadReport.count(snapshot, ThreadReport.Activity.CONCURRENCY_PERMIT);
        System.out.println("One second later:");
        line("Tomcat threads busy:", server.busy() + " of " + threads);
        line("Requests waiting in Tomcat's queue:", n(server.queued()));
        line("Calls the provider is holding:", n(provider.inProgress()));
        line("Requests answered so far:", n(pending.done()) + " of " + n(options.requests()));
        System.out.println();
        System.out.println("THREAD DUMP of the Tomcat request threads (like jstack, summarised):");
        Tool.printThreads(snapshot);
        System.out.println();

        Reply health = Tool.send(http, 0, get(baseUrl + "/actuator/health", Duration.ofSeconds(3)));
        Reply catalogue = Tool.send(http, 0, get(baseUrl + "/api/catalogue", Duration.ofSeconds(3)));
        line("GET /actuator/health:", health.status() == -1 ? noAnswer(health) : health.describe());
        line("GET /api/catalogue (needs no provider):", catalogue.status() == -1 ? noAnswer(catalogue) : catalogue.describe());

        Tool.waitFor(bulkhead ? 1_000 : 3_000, () -> pending.done() == options.requests());
        List<Reply> early = pending.doneSoFar();
        int answeredWhileHung = early.size();
        provider.releaseAll();
        List<Reply> replies = pending.finish();
        line("Answered while the provider hung:", n(answeredWhileHung) + " of " + n(options.requests())
                + (early.isEmpty() ? "" : "   (" + Tool.tally(early) + ")"));
        if (!early.isEmpty()) {
            System.out.println("  For example: " + early.get(0).body());
        }
        if (answeredWhileHung < options.requests()) {
            System.out.println("  (the provider was then released; the requests still waiting got their answer after that)");
        }
        System.out.println();

        boolean healthOk = health.status() == 200;
        boolean catalogueOk = catalogue.status() == 200;
        long stuck = reading + permit;
        if (!healthOk) {
            String why = permit == 0 ? "" : " (" + reading + " waiting on the provider, " + permit + " waiting for a permit)";
            System.out.println("RESULT: DOWN. " + stuck + " of " + threads + " server threads stuck waiting on the provider" + why
                    + "; /actuator/health did not answer.");
        } else if (bulkhead) {
            long turnedAway = replies.stream().filter(reply -> "PROVIDER_BUSY".equals(reply.code())).count();
            System.out.println("RESULT: OK. " + provider.prices().calls() + " calls waited on the provider, " + turnedAway
                    + " requests were turned away at once with 503; /actuator/health"
                    + (catalogueOk ? " and /api/catalogue answered." : " answered, /api/catalogue did not."));
        } else if (answeredWhileHung < options.requests()) {
            System.out.println("RESULT: STUCK. " + (options.requests() - answeredWhileHung) + " of " + options.requests()
                    + " requests got no answer while the provider hung; /actuator/health answered only because "
                    + (threads - stuck) + " of " + threads + " threads were still free.");
        } else if (early.stream().anyMatch(reply -> reply.status() == 500)) {
            long errors = early.stream().filter(reply -> reply.status() == 500).count();
            System.out.println("RESULT: UP, BUT " + errors + " of " + answeredWhileHung + " answers were 500 Internal Server Error:"
                    + " the caller cannot tell a slow provider from a bug in this service.");
        } else {
            System.out.println("RESULT: OK. " + answeredWhileHung + " of " + options.requests()
                    + " requests answered while the provider hung; /actuator/health answered 200.");
        }
    }

    // ---- retry-storm / declined / double-charge -----------------------------------------------

    private static void retryStorm(Options options, HttpClient http, String baseUrl, FakeProvider provider) {
        System.out.println("The payment provider answers 500 to every call. "
                + (options.requests() == 1 ? "One customer checks out once." : options.requests() + " customers check out once each."));
        System.out.println("POST /api/checkout -> price (GET /prices/sku-1) -> payment (POST /payments)");
        System.out.println();
        provider.payments().failWith(500);
        List<Reply> replies = new ArrayList<>();
        for (int i = 0; i < options.requests(); i++) {
            replies.add(Tool.send(http, i, post(baseUrl + "/api/checkout", CHECKOUT, PATIENCE)));
        }
        printCalls(provider, "POST", 30);
        int calls = provider.payments().calls();
        line("Customers told:", Tool.tally(replies));
        line("Payment calls the provider received:", n(calls));
        System.out.println();
        String per = options.requests() == 1 ? "1 request" : options.requests() + " requests";
        if (calls > 3L * options.requests()) {
            System.out.println("RESULT: RETRY STORM. provider calls: " + calls + " for " + per
                    + ". Every layer retried the layer below it.");
        } else {
            System.out.println("RESULT: OK. provider calls: " + calls + " for " + per + ".");
        }
    }

    private static void declined(Options options, HttpClient http, String baseUrl, FakeProvider provider) {
        System.out.println("The customer's card is declined: the provider answers 402. Sending it again cannot change that.");
        System.out.println();
        List<Reply> replies = new ArrayList<>();
        for (int i = 0; i < options.requests(); i++) {
            replies.add(Tool.send(http, i, post(baseUrl + "/api/checkout",
                    "{\"sku\":\"sku-1\",\"cardToken\":\"" + FakeProvider.DECLINED_CARD + "\"}", PATIENCE)));
        }
        printCalls(provider, "POST", 30);
        int calls = provider.payments().calls();
        line("Customers told:", Tool.tally(replies));
        line("Payment calls the provider received:", n(calls));
        System.out.println();
        String per = options.requests() == 1 ? "1 request" : options.requests() + " requests";
        if (calls > options.requests()) {
            System.out.println("RESULT: RETRY STORM. a declined card was sent " + calls + " times for " + per + ".");
        } else {
            System.out.println("RESULT: OK. provider calls: " + calls + " for " + per + ": a 4xx is not retried.");
        }
        if (replies.stream().anyMatch(reply -> reply.status() == 201)) {
            System.out.println("RESULT: FAKE SUCCESS. The customer was told the order is paid, with a declined card (Task 6).");
        }
    }

    private static void doubleCharge(HttpClient http, String baseUrl, FakeProvider provider,
                                     ConfigurableApplicationContext context) {
        System.out.println("The provider takes the payment, then fails before it answers: 503. The money moved, the answer was lost.");
        System.out.println("One customer checks out once.");
        System.out.println();
        provider.chargeThenFail(1);
        Reply reply = Tool.send(http, 0, post(baseUrl + "/api/checkout", CHECKOUT, PATIENCE));
        printCalls(provider, "POST", 30);
        List<FakeProvider.Payment> taken = provider.paymentsTaken();
        line("Customer told:", reply.describe());
        line("Orders marked PAID:", context.getBean(OrderBook.class).all().size());
        line("Payment calls the provider received:", provider.payments().calls());
        line("Payments the provider took:", taken.size() + "   " + taken.stream()
                .map(payment -> payment.paymentId() + " (key " + (payment.idempotencyKey() == null ? "none" : shortKey(payment.idempotencyKey())) + ")")
                .toList());
        line("Repeats answered by Idempotency-Key:", provider.replays());
        System.out.println();
        if (taken.size() > 1) {
            System.out.println("RESULT: CHARGED " + (taken.size() == 2 ? "TWICE" : taken.size() + " TIMES") + ". 1 checkout, the provider took "
                    + taken.size() + " payments.");
        } else {
            System.out.println("RESULT: OK. 1 checkout, " + provider.payments().calls() + " calls, " + taken.size()
                    + " payment taken: the retry carried the same Idempotency-Key.");
        }
    }

    // ---- outage -------------------------------------------------------------------------------

    private static void outage(Options options, ConfigurableApplicationContext context, HttpClient http, String baseUrl,
                               FakeProvider provider) {
        CircuitBreaker breaker = context.getBean(CircuitBreakerRegistry.class).circuitBreaker("pricing");
        List<String> transitions = new ArrayList<>();
        breaker.getEventPublisher().onStateTransition(event -> transitions.add(
                event.getStateTransition().getFromState() + " -> " + event.getStateTransition().getToState()));
        System.out.println("The pricing provider is down: it answers 500 to every call.");
        System.out.println(n(options.requests()) + " requests to GET /api/prices/sku-1, one after another.");
        System.out.println();
        provider.prices().failWith(500);

        int failedFast = 0;
        int lastSeen = 0;
        boolean skipped = false;
        CircuitBreaker.State lastState = breaker.getState();
        List<Reply> replies = new ArrayList<>();
        for (int i = 0; i < options.requests(); i++) {
            Reply reply = Tool.send(http, i, get(baseUrl + "/api/prices/sku-1", PATIENCE));
            replies.add(reply);
            int calls = provider.prices().calls();
            if (calls == lastSeen) {
                failedFast++;
            }
            boolean show = i < 3 || i == options.requests() - 1 || breaker.getState() != lastState;
            if (show) {
                if (skipped) {
                    System.out.println("  ...");
                    skipped = false;
                }
                System.out.printf(Locale.ROOT, "  request %3d  %-26s provider calls so far: %4d   breaker: %s%n",
                        i + 1, reply.describe(), calls, breaker.getState());
            } else {
                skipped = true;
            }
            lastSeen = calls;
            lastState = breaker.getState();
        }
        int calls = provider.prices().calls();
        System.out.println();
        line("Customers told:", Tool.tally(replies));
        line("Calls the provider received:", n(calls));
        line("Requests that never reached the provider:", n(failedFast));
        line("Breaker transitions:", transitions.isEmpty() ? "none" : String.join(", ", transitions));
        System.out.println();
        if (breaker.getState() != CircuitBreaker.State.OPEN) {
            System.out.println("RESULT: NO CIRCUIT BREAKER. " + options.requests() + " requests failed and every one of them reached"
                    + " the provider: " + n(calls) + " calls to a provider that is down.");
            return;
        }
        System.out.println("RESULT: OPEN. " + failedFast + " of " + options.requests() + " requests failed fast, provider received "
                + calls + " calls.");

        long waitMillis = breaker.getCircuitBreakerConfig().getWaitIntervalFunctionInOpenState().apply(1);
        System.out.println();
        System.out.println("The provider recovers. The breaker stays open for " + waitMillis / 1000.0 + " s, then lets trial calls through.");
        provider.prices().failWith(0);
        Tool.pause(waitMillis + 200);
        for (int i = 1; i <= 3; i++) {
            Reply reply = Tool.send(http, i, get(baseUrl + "/api/prices/sku-1", PATIENCE));
            System.out.printf(Locale.ROOT, "  trial %d  %-26s provider calls so far: %3d   breaker: %s%n",
                    i, reply.describe(), provider.prices().calls(), breaker.getState());
        }
        line("Breaker transitions:", String.join(", ", transitions));
        System.out.println();
        System.out.println(breaker.getState() == CircuitBreaker.State.CLOSED
                ? "RESULT: CLOSED again. The trial calls succeeded, so the breaker closed by itself."
                : "RESULT: still " + breaker.getState() + ".");
    }

    // ---- fallback -----------------------------------------------------------------------------

    private static void fallback(HttpClient http, String baseUrl, FakeProvider provider, ConfigurableApplicationContext context) {
        OrderBook orders = context.getBean(OrderBook.class);
        System.out.println("1. The provider is healthy. A customer looks at a product.");
        Reply fresh = Tool.send(http, 0, get(baseUrl + "/api/prices/sku-1", PATIENCE));
        line("GET /api/prices/sku-1:", fresh.describe() + "   " + shorten(fresh.body()));

        System.out.println("2. The pricing provider fails (500). Another customer looks at the same product.");
        provider.prices().failWith(500);
        Reply cached = Tool.send(http, 1, get(baseUrl + "/api/prices/sku-1", PATIENCE));
        line("GET /api/prices/sku-1:", cached.describe() + "   " + shorten(cached.body()));

        System.out.println("3. Pricing is back, the payment provider fails (500). A customer checks out.");
        provider.prices().failWith(0);
        provider.payments().failWith(500);
        Reply checkout = Tool.send(http, 2, post(baseUrl + "/api/checkout", CHECKOUT, PATIENCE));
        line("POST /api/checkout:", checkout.describe());
        line("Orders marked PAID:", orders.all().size());
        line("Payments the provider took:", provider.paymentsTaken().size());
        System.out.println();

        boolean priceFromCache = cached.status() == 200 && "cache".equals(Tool.json(cached.body(), "source"));
        boolean fakePaid = checkout.status() == 201 && provider.paymentsTaken().isEmpty();
        if (fakePaid) {
            System.out.println("RESULT: FAKE SUCCESS. The customer was told the payment succeeded (201, order PAID) and the provider"
                    + " took 0 payments.");
        }
        if (!priceFromCache) {
            System.out.println("RESULT: NO FALLBACK. The product page got " + cached.describe()
                    + " while the price from a moment ago was known.");
        }
        if (priceFromCache && !fakePaid) {
            System.out.println("RESULT: OK. The price came from the cache (marked \"cache\"); the checkout was refused with "
                    + checkout.describe() + " and no order is marked PAID.");
        }
    }

    // ---- shared -------------------------------------------------------------------------------

    private static void printCalls(FakeProvider provider, String method, int limit) {
        List<FakeProvider.Call> calls = provider.calls().stream().filter(call -> call.method().equals(method)).toList();
        System.out.println("What the provider received (" + method + " " + (method.equals("POST") ? "/payments" : "/prices") + "):");
        for (int i = 0; i < Math.min(limit, calls.size()); i++) {
            FakeProvider.Call call = calls.get(i);
            System.out.printf(Locale.ROOT, "  #%-3d +%5d ms  %s %s  Idempotency-Key: %-10s -> %s%n", i + 1, call.atMillis(),
                    call.method(), call.path(), call.idempotencyKey() == null ? "(none)" : shortKey(call.idempotencyKey()),
                    call.status() == -1 ? "nobody listening any more" : call.status());
        }
        if (calls.size() > limit) {
            System.out.println("  ... " + (calls.size() - limit) + " more");
        }
        System.out.println();
    }

    private static String noAnswer(Reply reply) {
        return reply.body().startsWith("HttpTimeoutException") ? "no answer within 3 s" : "failed: " + reply.body();
    }

    private static String shorten(String body) {
        return body == null || body.length() <= 70 ? body : body.substring(0, 70) + "...";
    }

    private static String shortKey(String key) {
        return key.length() > 8 ? key.substring(0, 8) : key;
    }

    /** A few calls nobody counts, so the first real request is not slowed down by startup work. */
    private static void warmUp(HttpClient http, String baseUrl, ConfigurableApplicationContext context, FakeProvider provider) {
        for (int i = 0; i < 3; i++) {
            Tool.send(http, i, get(baseUrl + "/api/prices/sku-2", PATIENCE));
            Tool.send(http, i, get(baseUrl + "/api/catalogue", PATIENCE));
        }
        provider.reset();
        context.getBean(com.amigoscode.resilience.pricing.LastKnownPrices.class).clear();
        context.getBean(CircuitBreakerRegistry.class).getAllCircuitBreakers().forEach(CircuitBreaker::reset);
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.HANG;
        Integer requests = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--requests" -> requests = number(value(args, ++i, arg), arg);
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

    private static int number(String value, String option) {
        try {
            int number = Integer.parseInt(value);
            if (number < 1 || number > 200) {
                throw new NumberFormatException();
            }
            return number;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(option + " must be a number from 1 to 200, got: " + value);
        }
    }

    private static void printHelp() {
        System.out.println("Usage: ./demo [options]        (Windows: .\\demo [options])");
        System.out.println();
        System.out.println("  --scenario <name>   what to show (default: hang)");
        System.out.println("  --requests <n>      how many requests to send, 1 to 200 (default depends on the scenario)");
        System.out.println();
        System.out.println("Scenarios:");
        for (Scenario scenario : Scenario.values()) {
            System.out.printf("  %-14s task %-5s %s%n", scenario.flag(), scenario.tasks(), scenario.summary());
        }
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --requests 5                     fewer requests than Tomcat has threads");
        System.out.println("  ./demo --scenario retry-storm");
        System.out.println("  ./demo --scenario outage --requests 20");
    }

    private Demo() {
    }
}
