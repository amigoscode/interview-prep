package com.amigoscode.resilience.demo;

import static com.amigoscode.resilience.demo.Tool.get;
import static com.amigoscode.resilience.demo.Tool.line;
import static com.amigoscode.resilience.demo.Tool.n;

import com.amigoscode.resilience.checkout.PaymentClient;
import com.amigoscode.resilience.demo.Tool.Pending;
import com.amigoscode.resilience.pricing.LastKnownPrices;
import com.amigoscode.resilience.pricing.PricingClient;
import com.amigoscode.resilience.provider.FakeProvider;
import com.amigoscode.resilience.threads.ServerThreads;
import com.amigoscode.resilience.threads.ThreadReport;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.circuitbreaker.CircuitBreakerRegistry;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.resilience.annotation.ConcurrencyLimit;
import org.springframework.resilience.annotation.Retryable;
import org.springframework.web.client.RestClient;

/**
 * Shows what you cannot see from outside: the resilience settings the application is really
 * running with, a thread dump of Tomcat's request threads while the provider hangs, the circuit
 * breaker's state and metrics while the provider fails, and what the provider received.
 *
 * Run it with ./inspect (or .\inspect on Windows). It starts the application by itself.
 */
public final class Inspect {

    private static final Duration PATIENCE = Duration.ofSeconds(30);

    public static void main(String[] args) {
        int requests = 12;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--requests") && i + 1 < args.length && args[i + 1].matches("[1-9]|[1-4][0-9]|50")) {
                requests = Integer.parseInt(args[++i]);
            } else {
                System.out.println("Usage: ./inspect [--requests <n>]     (Windows: .\\inspect [--requests <n>])");
                System.out.println();
                System.out.println("  --requests <n>   how many price lookups to send while the provider hangs, 1 to 50 (default: 12)");
                return;
            }
        }
        try (ConfigurableApplicationContext context = Tool.startApplication()) {
            FakeProvider provider = context.getBean(FakeProvider.class);
            try {
                settings(context);
                threads(context, provider, requests);
                breaker(context, provider);
                provider(provider);
            } finally {
                provider.releaseAll();
            }
            System.out.println();
        }
        System.exit(0);
    }

    // ---- 1. SETTINGS --------------------------------------------------------------------------

    private static void settings(ConfigurableApplicationContext context) {
        Environment env = context.getEnvironment();
        System.out.println();
        System.out.println("1. SETTINGS: what the application is really running with");
        System.out.println();
        line("Tomcat request threads:", context.getBean(ServerThreads.class).maxThreads());
        line("HTTP client factory:", env.getProperty("spring.http.clients.imperative.factory", "(Boot's choice)"));
        line("connect timeout:", env.getProperty("spring.http.clients.connect-timeout", "not set: wait for ever"));
        line("read timeout:", env.getProperty("spring.http.clients.read-timeout", "not set: wait for ever"));
        line("interceptors on pricingRestClient:", interceptors(context.getBean("pricingRestClient", RestClient.class)));
        line("interceptors on paymentsRestClient:", interceptors(context.getBean("paymentsRestClient", RestClient.class)));
        line("@Retryable on PricingClient.price:", retryable(PricingClient.class, "price"));
        line("@Retryable on PaymentClient.charge:", retryable(PaymentClient.class, "charge"));
        line("@ConcurrencyLimit on PricingClient.price:", limit(PricingClient.class, "price"));
        line("@ConcurrencyLimit on PaymentClient.charge:", limit(PaymentClient.class, "charge"));
        CircuitBreakerConfig config = context.getBean(CircuitBreakerRegistry.class).circuitBreaker("pricing").getCircuitBreakerConfig();
        line("circuit breaker 'pricing':", config.getSlidingWindowType() + " window of " + config.getSlidingWindowSize()
                + ", at least " + config.getMinimumNumberOfCalls() + " calls, opens at " + config.getFailureRateThreshold() + "% failed");
        line("", "stays open " + config.getWaitIntervalFunctionInOpenState().apply(1) + " ms, then "
                + config.getPermittedNumberOfCallsInHalfOpenState() + " trial calls (half-open)");
    }

    private static String retryable(Class<?> type, String method) {
        Retryable retry = annotation(type, method, Retryable.class);
        if (retry == null) {
            return "none";
        }
        String on = retry.includes().length == 0 && retry.value().length == 0 ? "every exception"
                : Arrays.stream(retry.includes().length > 0 ? retry.includes() : retry.value())
                        .map(Class::getSimpleName).collect(Collectors.joining(", "));
        return (retry.maxRetries() + 1) + " attempts, delay " + retry.delay() + " ms x" + retry.multiplier()
                + ", jitter " + retry.jitter() + " ms; retries on " + on;
    }

    private static String limit(Class<?> type, String method) {
        ConcurrencyLimit limit = annotation(type, method, ConcurrencyLimit.class);
        if (limit == null) {
            return "none";
        }
        int value = limit.limit() > 0 ? limit.limit() : limit.value();
        return value + " at once, policy " + limit.policy()
                + (limit.policy() == ConcurrencyLimit.ThrottlePolicy.BLOCK ? " (the next caller waits)" : " (the next caller is turned away)");
    }

    private static <A extends java.lang.annotation.Annotation> A annotation(Class<?> type, String name, Class<A> annotation) {
        for (Method method : type.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.isAnnotationPresent(annotation)) {
                return method.getAnnotation(annotation);
            }
        }
        return null;
    }

    private static String interceptors(RestClient client) {
        try {
            Field field = client.getClass().getDeclaredField("interceptors");
            field.setAccessible(true);
            Object value = field.get(client);
            if (!(value instanceof List<?> list) || list.isEmpty()) {
                return "none";
            }
            return list.stream().map(item -> item.getClass().getSimpleName()).collect(Collectors.joining(", "));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "(cannot tell)";
        }
    }

    // ---- 2. THREADS ---------------------------------------------------------------------------

    private static void threads(ConfigurableApplicationContext context, FakeProvider provider, int requests) {
        HttpClient http = Tool.httpClient();
        String baseUrl = Tool.baseUrl(context);
        ServerThreads server = context.getBean(ServerThreads.class);
        Tool.send(http, 0, get(baseUrl + "/api/catalogue", PATIENCE));

        provider.prices().hang();
        Pending pending = Tool.start(http, requests, i -> get(baseUrl + "/api/prices/sku-1", PATIENCE));
        Tool.waitFor(1_000, () -> pending.done() == requests);
        List<ThreadReport.Line> snapshot = ThreadReport.requestThreads();
        int busy = server.busy();
        int queued = server.queued();
        int held = provider.inProgress();
        int done = pending.done();

        System.out.println();
        System.out.println("2. THREADS: the provider stops answering, " + requests + " requests to GET /api/prices/sku-1, one second later");
        System.out.println();
        line("Tomcat threads busy:", busy + " of " + server.maxThreads());
        line("Requests waiting in Tomcat's queue:", queued);
        line("Calls the provider is holding:", held);
        line("Requests already answered:", done + " of " + requests);
        System.out.println();
        System.out.println("  Summary:");
        Tool.printThreads(snapshot);
        System.out.println();
        System.out.println("  Every request thread:");
        List<String[]> table = new ArrayList<>();
        table.add(new String[] {"thread", "state", "doing", "top frame"});
        for (ThreadReport.Line line : snapshot) {
            table.add(new String[] {line.thread(), line.state().name(), line.activity().name(), line.frame()});
        }
        printTable(table);
        System.out.println();
        System.out.println("  A thread blocked in a socket read shows as RUNNABLE: the JVM cannot tell waiting for the network");
        System.out.println("  from working. RUNNABLE in a thread dump does not mean busy.");

        provider.releaseAll();
        pending.finish();
    }

    // ---- 3. CIRCUIT BREAKER -------------------------------------------------------------------

    private static void breaker(ConfigurableApplicationContext context, FakeProvider provider) {
        HttpClient http = Tool.httpClient();
        String baseUrl = Tool.baseUrl(context);
        CircuitBreaker breaker = context.getBean(CircuitBreakerRegistry.class).circuitBreaker("pricing");
        context.getBean(LastKnownPrices.class).clear();
        breaker.reset();
        provider.reset();
        provider.prices().failWith(500);
        List<Tool.Reply> replies = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            replies.add(Tool.send(http, i, get(baseUrl + "/api/prices/sku-1", PATIENCE)));
        }
        CircuitBreaker.Metrics metrics = breaker.getMetrics();
        System.out.println();
        System.out.println("3. CIRCUIT BREAKER 'pricing': the provider answers 500, 10 requests one after another");
        System.out.println();
        line("Customers told:", Tool.tally(replies));
        line("Calls the provider received:", provider.prices().calls());
        line("State:", breaker.getState());
        line("Failure rate:", metrics.getFailureRate() < 0 ? "not calculated yet (fewer calls than the minimum)"
                : String.format(Locale.ROOT, "%.0f%%", metrics.getFailureRate()));
        line("Calls in the window (buffered):", metrics.getNumberOfBufferedCalls());
        line("  failed / successful:", metrics.getNumberOfFailedCalls() + " / " + metrics.getNumberOfSuccessfulCalls());
        line("Calls not permitted (failed fast):", metrics.getNumberOfNotPermittedCalls());
        provider.prices().failWith(0);
    }

    // ---- 4. PROVIDER --------------------------------------------------------------------------

    private static void provider(FakeProvider provider) {
        System.out.println();
        System.out.println("4. PROVIDER: what it received during step 3");
        System.out.println();
        line(provider.prices().name() + ":", n(provider.prices().calls()) + " calls");
        line(provider.payments().name() + ":", n(provider.payments().calls()) + " calls");
        line("Payments taken:", provider.paymentsTaken().size());
        line("Repeats answered by Idempotency-Key:", provider.replays());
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
