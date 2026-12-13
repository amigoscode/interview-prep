package com.amigoscode.virtualthreads.demo;

import static com.amigoscode.virtualthreads.demo.Tool.line;
import static com.amigoscode.virtualthreads.demo.Tool.n;

import com.amigoscode.virtualthreads.airline.FakeAirline;
import com.amigoscode.virtualthreads.airline.HttpAirlineClient;
import com.amigoscode.virtualthreads.demo.Tool.Reply;
import com.amigoscode.virtualthreads.demo.Tool.Sampler;
import com.amigoscode.virtualthreads.money.RateTable;
import com.amigoscode.virtualthreads.pinning.PinningLab;
import com.amigoscode.virtualthreads.threads.InFlightRequests;
import com.amigoscode.virtualthreads.threads.ServerThreads;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.net.http.HttpClient;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntSupplier;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the real application, sends many requests at it at the same moment, and prints how many
 * were in flight at once, which threads served them, and what ran out. Run it with ./demo (or
 * .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final String ROUTE = "LHR-JFK";
    private static final ThreadMXBean THREADS = ManagementFactory.getThreadMXBean();

    private record Options(String scenario, int requests, Boolean virtual, long airlineMillis, Integer poolSize) {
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
        switch (options.scenario()) {
            case "pinning" -> pinning();
            case "cpu" -> {
                if (Db.isUp()) {
                    cpu(options);
                }
            }
            default -> {
                if (Db.isUp()) {
                    searches(options);
                }
            }
        }
    }

    // ---------------------------------------------------------------- search and pooled

    private static void searches(Options options) throws Exception {
        boolean pooled = options.scenario().equals("pooled");
        List<String> springArgs = new ArrayList<>(List.of("--airline.delay-ms=" + options.airlineMillis()));
        if (options.virtual() != null) {
            springArgs.add("--spring.threads.virtual.enabled=" + options.virtual());
        }
        if (options.poolSize() != null) {
            springArgs.add("--spring.datasource.hikari.maximum-pool-size=" + options.poolSize());
        }
        try (ConfigurableApplicationContext context = Tool.startApplication(springArgs);
             ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            InFlightRequests inFlight = context.getBean(InFlightRequests.class);
            ServerThreads server = context.getBean(ServerThreads.class);
            FakeAirline airline = context.getBean(FakeAirline.class);
            HttpAirlineClient airlineClient = context.getBean(HttpAirlineClient.class);
            HikariDataSource dataSource = Tool.hikari(context);
            HikariPoolMXBean pool = dataSource.getHikariPoolMXBean();
            JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
            String baseUrl = Tool.baseUrl(context);
            HttpClient http = Tool.httpClient();
            String path = pooled ? "/api/fares/pooled?route=" + ROUTE : "/api/fares?route=" + ROUTE;

            // Fresh state for every run, and a few throwaway requests so startup work is not measured.
            jdbc.execute("truncate table fare_search restart identity");
            for (int i = 0; i < 3; i++) {
                Tool.send(http, Tool.get(baseUrl + path));
            }
            inFlight.reset();
            airline.resetCounters();
            airlineClient.resetCallerThreads();
            int tablesBefore = RateTable.timesBuilt();
            int platformBefore = THREADS.getThreadCount();
            THREADS.resetPeakThreadCount();

            System.out.println();
            System.out.println("Scenario: " + options.scenario() + " | " + n(options.requests()) + " searches at GET " + path
                    + ", all at the same moment");
            System.out.println("Virtual threads: " + (server.virtual() ? "ON" : "OFF") + " | Tomcat: " + server.describe());
            System.out.println("The airline answers in " + airline.delayMillis() + " ms and allows " + airline.maxConcurrentCalls()
                    + " calls at once | DB pool: " + dataSource.getMaximumPoolSize() + " connections, "
                    + dataSource.getConnectionTimeout() + " ms timeout");
            System.out.println();

            Map<String, IntSupplier> gauges = new LinkedHashMap<>();
            gauges.put("queued", server::queued);
            gauges.put("dbActive", pool::getActiveConnections);
            gauges.put("dbWaiting", pool::getThreadsAwaitingConnection);
            long startedAt = System.nanoTime();
            List<Reply> replies;
            long fastMillis;
            try (Sampler sampler = new Sampler(gauges)) {
                List<Future<Reply>> futures = Tool.fire(http, options.requests(), i -> Tool.get(baseUrl + path), senders);
                Future<Long> fast = senders.submit(() -> {
                    Thread.sleep(100);
                    long sentAt = System.nanoTime();
                    Tool.send(http, Tool.get(baseUrl + "/api/routes"));
                    return (System.nanoTime() - sentAt) / 1_000_000;
                });
                replies = Tool.collect(futures);
                fastMillis = fast.get();
                long millis = (System.nanoTime() - startedAt) / 1_000_000;
                sampler.close();

                List<String> threadNames = new ArrayList<>(inFlight.threadNames());
                List<String> carriers = new ArrayList<>(inFlight.carriers());
                int virtualServed = inFlight.servedByVirtualThreads();
                int platformServed = inFlight.servedByPlatformThreads();

                line("Requests in flight at once (peak):", inFlight.peak());
                line("Requests waiting in Tomcat's queue (peak):", sampler.highest("queued"));
                line("Airline calls at once (peak):", airline.peak());
                line("Served by:", servedBy(virtualServed, platformServed, threadNames));
                line("Carrier threads under them:", carriers.isEmpty()
                        ? "none: a platform thread is an OS thread, it is not mounted on anything"
                        : carriers.size() + " (" + Tool.some(carriers, 3) + ")");
                line("Airline called from:", calledFrom(airlineClient.callerThreads()));
                line("Platform threads in the JVM (peak):", THREADS.getPeakThreadCount() + " (" + platformBefore + " before the requests)");
                line("DB connections in use (peak):", sampler.highest("dbActive") + " of " + dataSource.getMaximumPoolSize());
                line("Requests waiting for a DB connection (peak):", sampler.highest("dbWaiting"));
                line("Rate tables built during the run:", (RateTable.timesBuilt() - tablesBefore)
                        + " (" + n((RateTable.timesBuilt() - tablesBefore) * RateTable.BYTES / 1024) + " KB)");
                line("Answers:", Tool.answers(replies));
                replies.stream().filter(reply -> reply.status() != 200).findFirst().ifPresent(reply ->
                        line("  for example:", reply.status() + " " + shorten(Tool.json(reply.body(), "message") == null
                                ? reply.body() : Tool.json(reply.body(), "message"), 110)));
                line("A fast GET /api/routes sent during the load:", "answered after " + n(fastMillis) + " ms");
                line("Time taken:", n(millis) + " ms");
                System.out.println();
                printResult(options, pooled, replies, inFlight.peak(), carriers.size(), airline, airlineClient, dataSource);
            }
        }
        System.out.println();
    }

    private static void printResult(Options options, boolean pooled, List<Reply> replies, int peak, int carriers,
                                    FakeAirline airline, HttpAirlineClient airlineClient, HikariDataSource dataSource) {
        int total = replies.size();
        long poolTimeouts = replies.stream().filter(reply -> "DB_POOL_TIMEOUT".equals(reply.code())).count();
        long airlineBusy = replies.stream().filter(reply -> "AIRLINE_BUSY".equals(reply.code())).count();
        long otherErrors = replies.stream().filter(reply -> reply.status() != 200).count() - poolTimeouts - airlineBusy;
        boolean failed = false;
        if (poolTimeouts > 0) {
            failed = true;
            System.out.println("RESULT: POOL EXHAUSTED. " + poolTimeouts + " of " + total
                    + " searches failed: no database connection within " + dataSource.getConnectionTimeout()
                    + " ms (pool of " + dataSource.getMaximumPoolSize() + ").");
        }
        if (airlineBusy > 0) {
            failed = true;
            System.out.println("RESULT: AIRLINE OVERLOADED. " + airlineBusy + " of " + total
                    + " searches were refused by the airline with 429: it allows " + airline.maxConcurrentCalls()
                    + " calls at once, it got " + airline.peak() + ".");
        }
        if (otherErrors > 0) {
            failed = true;
            System.out.println("RESULT: ERRORS. " + otherErrors + " of " + total + " searches failed.");
        }
        if (failed) {
            return;
        }
        if (peak < total) {
            System.out.println("RESULT: QUEUED. " + total + " requests, at most " + peak + " in flight.");
        } else if (pooled) {
            long platformCallers = airlineClient.callerThreads().stream().filter(name -> name.startsWith("platform ")).count();
            System.out.println("RESULT: POOLED. " + total + " requests in flight at once, but every airline call was handed to one of "
                    + platformCallers + " pooled platform threads.");
        } else if (carriers == 0) {
            System.out.println("RESULT: OK. " + total + " requests in flight at once, on " + total
                    + " platform threads, at most " + airline.peak() + " at the airline.");
        } else {
            System.out.println("RESULT: OK. " + total + " requests in flight at once on " + carriers
                    + " carrier threads, at most " + airline.peak() + " at the airline.");
        }
    }

    private static String servedBy(int virtual, int platform, List<String> names) {
        List<String> parts = new ArrayList<>();
        if (platform > 0) {
            List<String> platformNames = names.stream().filter(name -> !name.startsWith("tomcat-handler")).toList();
            parts.add(platformNames.size() + " platform threads (" + Tool.some(platformNames, 2) + ")");
        }
        if (virtual > 0) {
            List<String> virtualNames = names.stream().filter(name -> name.startsWith("tomcat-handler")).toList();
            parts.add(virtual + " virtual threads (" + Tool.some(virtualNames, 2) + ")");
        }
        return String.join(" and ", parts);
    }

    private static String calledFrom(java.util.Set<String> callers) {
        List<String> virtual = callers.stream().filter(name -> name.startsWith("virtual ")).map(name -> name.substring(8)).toList();
        List<String> platform = callers.stream().filter(name -> name.startsWith("platform ")).map(name -> name.substring(9)).toList();
        List<String> parts = new ArrayList<>();
        if (!virtual.isEmpty()) {
            parts.add(virtual.size() + " virtual threads, the request's own thread");
        }
        if (!platform.isEmpty()) {
            parts.add(platform.size() + " platform threads (" + Tool.some(platform, 2) + ")");
        }
        return parts.isEmpty() ? "nobody" : String.join(" and ", parts);
    }

    private static String shorten(String text, int max) {
        String oneLine = text == null ? "" : text.replaceAll("\\s+", " ");
        return oneLine.length() <= max ? oneLine : oneLine.substring(0, max) + "...";
    }

    // ---------------------------------------------------------------- cpu

    private static final int CPU_ROUNDS = 500_000;

    private static void cpu(Options options) throws Exception {
        int cores = Runtime.getRuntime().availableProcessors();
        System.out.println();
        System.out.println("Scenario: cpu | " + n(options.requests()) + " requests at GET /api/cpu, all at the same moment | "
                + cores + " CPU cores");
        System.out.println("Each request hashes a value " + n(CPU_ROUNDS) + " times: pure computation, no waiting.");
        System.out.println("The application is started twice: once with platform threads, once with virtual threads.");
        System.out.println();
        long[] millis = new long[2];
        int[] peaks = new int[2];
        String[] served = new String[2];
        for (int run = 0; run < 2; run++) {
            boolean virtual = run == 1;
            try (ConfigurableApplicationContext context = Tool.startApplication(List.of("--spring.threads.virtual.enabled=" + virtual));
                 ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
                InFlightRequests inFlight = context.getBean(InFlightRequests.class);
                String url = Tool.baseUrl(context) + "/api/cpu?rounds=" + CPU_ROUNDS;
                HttpClient http = Tool.httpClient();
                for (int i = 0; i < 2 * cores; i++) {
                    Tool.send(http, Tool.get(url));
                }
                inFlight.reset();
                long startedAt = System.nanoTime();
                List<Reply> replies = Tool.collect(Tool.fire(http, options.requests(), i -> Tool.get(url), senders));
                millis[run] = (System.nanoTime() - startedAt) / 1_000_000;
                peaks[run] = inFlight.peak();
                served[run] = Tool.answers(replies);
            }
        }
        System.out.printf(Locale.ROOT, "  %-30s %-22s %s%n", "", "Platform threads", "Virtual threads");
        System.out.printf(Locale.ROOT, "  %-30s %-22s %s%n", "In flight at once (peak)", peaks[0], peaks[1]);
        System.out.printf(Locale.ROOT, "  %-30s %-22s %s%n", "Answers", served[0], served[1]);
        System.out.printf(Locale.ROOT, "  %-30s %-22s %s%n", "Time taken", n(millis[0]) + " ms", n(millis[1]) + " ms");
        System.out.println();
        if (millis[1] * 4 >= millis[0] * 3) {
            System.out.println("RESULT: NO GAIN. CPU-bound work took " + n(millis[0]) + " ms on platform threads and " + n(millis[1])
                    + " ms on virtual threads: both are limited by " + cores + " CPU cores.");
        } else {
            System.out.println("RESULT: " + n(millis[0]) + " ms on platform threads, " + n(millis[1])
                    + " ms on virtual threads. Run it again: with " + cores + " cores the work itself cannot go faster.");
        }
        System.out.println();
    }

    // ---------------------------------------------------------------- pinning

    private static void pinning() {
        int cores = Runtime.getRuntime().availableProcessors();
        int threads = 2 * cores;
        long blockMillis = 100;
        System.out.println();
        System.out.println("Scenario: pinning | Java " + Runtime.version() + " | " + threads + " virtual threads per case, each blocks for "
                + blockMillis + " ms | " + cores + " CPU cores, so " + cores + " carrier threads");
        System.out.println("Pinned: the virtual thread could not unmount while it was blocked, so it held on to its carrier thread.");
        System.out.println("Every pinned block is recorded with JFR (event jdk.VirtualThreadPinned), in this JVM.");
        System.out.println();
        List<PinningLab.Result> results = PinningLab.run(threads, blockMillis);
        System.out.printf(Locale.ROOT, "  %-46s %-8s %-9s %s%n", "Case", "Pinned", "Time", "Why, as JFR reports it");
        System.out.printf(Locale.ROOT, "  %-46s %-8s %-9s %s%n", "-".repeat(44), "------", "-------", "-".repeat(22));
        boolean synchronizedPins = false;
        List<String> stillPins = new ArrayList<>();
        for (PinningLab.Result result : results) {
            if (result.unavailable() != null) {
                System.out.printf(Locale.ROOT, "  %-46s %s%n", result.name(), "skipped: " + result.unavailable());
                continue;
            }
            List<String> reasons = result.reasons().isEmpty() ? List.of("") : result.reasons();
            System.out.printf(Locale.ROOT, "  %-46s %-8s %-9s %s%n", result.name(), result.pinnedEvents(),
                    n(result.millis()) + " ms", reasons.getFirst());
            for (String reason : reasons.subList(1, reasons.size())) {
                System.out.printf(Locale.ROOT, "  %-46s %-8s %-9s %s%n", "", "", "", reason);
            }
            if (result.pinnedEvents() > 0) {
                if (result.name().startsWith("synchronized")) {
                    synchronizedPins = true;
                } else {
                    stillPins.add(result.name().replace("Thread.sleep ", "blocking "));
                }
            }
        }
        System.out.println();
        if (synchronizedPins) {
            System.out.println("RESULT: PINNED. On this JVM a virtual thread that blocks inside synchronized is pinned (Java 21 to 23).");
        } else {
            System.out.println("RESULT: synchronized does NOT pin on Java " + Runtime.version().feature()
                    + " (JEP 491). Still pinned: " + String.join("; ", stillPins) + ".");
        }
        System.out.println();
    }

    // ---------------------------------------------------------------- options

    private static Options parse(String[] args) {
        String scenario = "search";
        int requests = 200;
        Boolean virtual = null;
        long airlineMillis = 500;
        Integer poolSize = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = scenario(value(args, ++i, arg));
                case "--requests" -> requests = number(value(args, ++i, arg), arg, 1, 2_000);
                case "--virtual" -> virtual = onOff(value(args, ++i, arg));
                case "--airline-ms" -> airlineMillis = number(value(args, ++i, arg), arg, 0, 60_000);
                case "--pool-size" -> poolSize = number(value(args, ++i, arg), arg, 1, 1_000);
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        return new Options(scenario, requests, virtual, airlineMillis, poolSize);
    }

    private static String scenario(String value) {
        return switch (value) {
            case "search", "cpu", "pooled", "pinning" -> value;
            default -> throw new IllegalArgumentException("Unknown scenario: " + value + ". Use search, cpu, pooled or pinning.");
        };
    }

    private static Boolean onOff(String value) {
        return switch (value) {
            case "on", "true" -> true;
            case "off", "false" -> false;
            default -> throw new IllegalArgumentException("--virtual must be on or off, got: " + value);
        };
    }

    private static String value(String[] args, int index, String option) {
        if (index >= args.length) {
            throw new IllegalArgumentException(option + " needs a value");
        }
        return args[index];
    }

    private static int number(String value, String option, int min, int max) {
        try {
            int number = Integer.parseInt(value);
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
        System.out.println("  --scenario <name>     search (default): slow searches that wait for the airline and the database");
        System.out.println("                        cpu:      CPU-bound requests, on platform threads and then on virtual threads");
        System.out.println("                        pooled:   the same searches, with every airline call handed to a thread pool (exhibit)");
        System.out.println("                        pinning:  which kinds of blocking pin a virtual thread on this JVM (no database needed)");
        System.out.println("  --requests <n>        how many requests to send at the same moment (default: 200)");
        System.out.println("  --virtual on|off      virtual threads for this run only (default: what application.properties says)");
        System.out.println("  --airline-ms <n>      how long the airline takes to answer (default: 500)");
        System.out.println("  --pool-size <n>       database connections in the pool, for this run only (default: application.properties)");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --virtual on");
        System.out.println("  ./demo --scenario cpu");
        System.out.println("  ./demo --scenario pinning");
    }

    private Demo() {
    }
}
