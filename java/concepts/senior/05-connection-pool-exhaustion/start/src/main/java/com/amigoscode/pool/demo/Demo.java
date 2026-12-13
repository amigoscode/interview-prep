package com.amigoscode.pool.demo;

import ch.qos.logback.classic.spi.ILoggingEvent;
import com.amigoscode.pool.demo.Tool.LeakLog;
import com.amigoscode.pool.demo.Tool.Reply;
import com.amigoscode.pool.demo.Tool.Sampler;
import com.amigoscode.pool.provider.FakeProvider;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the real application, makes the provider hang (or sends reports that leak), sends requests
 * at it over HTTP and prints what the connection pool and Postgres did. Ends with a RESULT line.
 * Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final String REJECTED_REPORT = "/api/reports/low-stock?below=100&limit=-1";

    private record Options(Scenario scenario, int slow, int requests, int instances, int poolSize) {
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
        if (!Db.isUp()) {
            return;
        }
        switch (options.scenario()) {
            case CHECKOUT, ONE_TRANSACTION, OSIV -> slowProvider(options);
            case BIG_POOL -> bigPool(options);
            case LEAK -> leak(options);
        }
        System.exit(0);
    }

    // ---- checkout, one-transaction, osiv ---------------------------------------------------------

    private static void slowProvider(Options options) throws Exception {
        Scenario scenario = options.scenario();
        String what = scenario == Scenario.OSIV ? "shipping quotes" : "checkouts";
        IntFunction<String> path = switch (scenario) {
            case OSIV -> i -> "/api/carts/" + cart(i) + "/shipping";
            case ONE_TRANSACTION -> i -> "/api/carts/" + cart(i) + "/checkout?flow=one-transaction";
            default -> i -> "/api/carts/" + cart(i) + "/checkout";
        };
        String method = scenario == Scenario.OSIV ? "GET" : "POST";

        try (ConfigurableApplicationContext context = Tool.startApplication(List.of());
             Connection monitor = Db.connect("demo");
             ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            FakeProvider provider = context.getBean(FakeProvider.class);
            FakeProvider.Endpoint endpoint = scenario == Scenario.OSIV ? provider.shipping() : provider.payments();
            HikariDataSource dataSource = Tool.hikari(context);
            HikariPoolMXBean pool = dataSource.getHikariPoolMXBean();
            String base = Tool.baseUrl(context);
            HttpClient http = Tool.httpClient();
            Tool.resetShop(context.getBean(JdbcTemplate.class));
            Tool.send(http, Tool.request("GET", base + "/api/products"));

            System.out.println();
            System.out.println("Scenario: " + scenario.flag() + " | " + options.slow() + " " + what + ", then "
                    + options.requests() + " x GET /api/products");
            System.out.println(Tool.settings(context));
            System.out.println();
            System.out.println("The provider stops answering. " + options.slow() + " customers ask for "
                    + (scenario == Scenario.OSIV ? "a shipping quote." : "a checkout."));
            System.out.println();

            List<Future<Reply>> slow;
            int heldLowest;
            int heldHighest;
            String poolWhileHung;
            String sessions;
            List<Reply> products;
            Reply health;
            int mostWaiting;
            provider.hang();
            try {
                slow = Tool.fire(http, options.slow(), method, i -> base + path.apply(i), senders);
                Tool.waitUntil(Duration.ofSeconds(30), () -> endpoint.inProgress() + Tool.done(slow) >= options.slow());
                try (Sampler quiet = new Sampler(Map.of("active", pool::getActiveConnections))) {
                    Thread.sleep(300);
                    quiet.close();
                    heldLowest = quiet.lowest("active");
                    heldHighest = quiet.highest("active");
                }
                poolWhileHung = Tool.poolState(pool);
                sessions = Tool.sessionStates(monitor, Tool.APP);

                try (Sampler during = new Sampler(Map.of("waiting", pool::getThreadsAwaitingConnection))) {
                    List<Future<Reply>> list = Tool.fire(http, options.requests(), "GET", i -> base + "/api/products", senders);
                    Future<Reply> healthFuture = senders.submit(() -> Tool.send(http, Tool.request("GET", base + "/actuator/health")));
                    products = Tool.collect(list);
                    health = healthFuture.get();
                    during.close();
                    mostWaiting = during.highest("waiting");
                }
            } finally {
                provider.releaseAll();
            }
            List<Reply> slowReplies = Tool.collect(slow);
            Tool.waitUntil(Duration.ofSeconds(5), () -> pool.getActiveConnections() == 0);

            System.out.println("While the provider hangs");
            Tool.line(what + " waiting on the provider", endpoint.calls());
            Tool.line("pool (HikariPoolMXBean)", poolWhileHung);
            Tool.line(Tool.APP + " sessions in Postgres", sessions);
            System.out.println();
            System.out.println(options.requests() + " x GET /api/products and GET /actuator/health, while it still hangs");
            Tool.line("/api/products", Tool.answers(products));
            Tool.line("most threads waiting for a connection", mostWaiting);
            String error = Tool.firstError(products, 200);
            if (error != null) {
                Tool.line("example error", Tool.shorten(error, 150));
            }
            String db = Tool.json(health.body().replaceFirst("^.*\"db\":\\{", "{"), "status");
            Tool.line("/actuator/health", health.status() + " " + Tool.json(health.body(), "status") + " (db: " + db + ")");
            System.out.println();
            System.out.println("The provider answers");
            Tool.line(what, Tool.answers(slowReplies));
            Tool.line("pool afterwards", Tool.poolState(pool));
            System.out.println();

            long failed = options.requests() - Tool.count(products, 200);
            long slowFailed = slowReplies.stream().filter(reply -> reply.status() / 100 != 2).count();
            if (slowFailed > 0 && failed == 0) {
                String slowError = slowReplies.stream().filter(reply -> reply.status() / 100 != 2).findFirst()
                        .map(reply -> reply.status() + " " + Tool.shorten(Tool.json(reply.body(), "message"), 110)).orElse("");
                System.out.println("RESULT: BROKEN. The pool is fine, but " + slowFailed + " of " + options.slow() + " " + what
                        + " failed: " + slowError);
            } else if (failed > 0) {
                System.out.println("RESULT: EXHAUSTED. " + heldHighest + " of " + dataSource.getMaximumPoolSize()
                        + " connections held by " + what + " waiting on HTTP; /products failed " + failed + " of " + options.requests());
            } else {
                System.out.println("RESULT: OK. provider hung, pool active " + heldLowest + "-" + heldHighest + " while "
                        + options.slow() + " " + what + " waited, /products answered " + options.requests() + " of " + options.requests());
            }
            System.out.println();
        }
    }

    // ---- big-pool --------------------------------------------------------------------------------

    private static void bigPool(Options options) throws Exception {
        int instances = options.instances();
        int poolSize = options.poolSize();
        int perInstance = options.slow() > 0 ? options.slow() : poolSize;
        List<ConfigurableApplicationContext> apps = new ArrayList<>();
        try (Connection monitor = Db.connect("demo");
             ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            int maxConnections = Db.number(monitor, "show max_connections");
            System.out.println();
            System.out.println("Scenario: big-pool | " + instances + " instances x pool " + poolSize + " = " + instances * poolSize
                    + " connections | Postgres max_connections: " + maxConnections);
            System.out.println();

            for (int i = 0; i < instances; i++) {
                String name = instanceName(i);
                try {
                    apps.add(Tool.startApplication(List.of(
                            "--spring.datasource.hikari.maximum-pool-size=" + poolSize,
                            "--spring.datasource.hikari.pool-name=instance-" + name,
                            "--spring.datasource.hikari.data-source-properties.ApplicationName=" + Tool.APP + "-" + name,
                            "--shop.instances=" + instances)));
                    Tool.line("instance " + name, "started");
                } catch (RuntimeException e) {
                    Throwable root = e;
                    while (root.getCause() != null) {
                        root = root.getCause();
                    }
                    Tool.line("instance " + name, "refused to start");
                    System.out.println();
                    System.out.println("  " + root.getMessage());
                    System.out.println();
                    System.out.println("RESULT: OK. The application refused to start: " + instances + " instances x pool " + poolSize
                            + " = " + instances * poolSize + " connections do not fit in max_connections " + maxConnections + ".");
                    System.out.println();
                    return;
                }
            }

            // HikariCP keeps minimum-idle connections open, and minimum-idle defaults to the pool size:
            // every pool tries to open all its connections at once. Wait until they stop growing.
            int[] last = {-1};
            long[] stableSince = {System.nanoTime()};
            Tool.waitUntil(Duration.ofSeconds(20), () -> {
                int total = apps.stream().mapToInt(app -> Tool.hikari(app).getHikariPoolMXBean().getTotalConnections()).sum();
                if (total != last[0]) {
                    last[0] = total;
                    stableSince[0] = System.nanoTime();
                }
                return System.nanoTime() - stableSince[0] > Duration.ofMillis(1500).toNanos();
            });
            System.out.println();
            System.out.println("After the pools stopped growing");
            for (int i = 0; i < apps.size(); i++) {
                Tool.line("instance " + instanceName(i) + " pool", Tool.poolState(Tool.hikari(apps.get(i)).getHikariPoolMXBean()));
            }
            Tool.line("Postgres connections by application", connectionsByApplication(monitor));
            Tool.line("in use / max_connections", Db.number(monitor, "select count(*) from pg_stat_activity where backend_type = 'client backend'")
                    + " / " + maxConnections);
            System.out.println();

            System.out.println("The provider hangs. " + perInstance + " checkouts (one transaction each) at every instance");
            List<List<Future<Reply>>> sent = new ArrayList<>();
            int failed = 0;
            int total = 0;
            String tooMany = null;
            try {
                for (ConfigurableApplicationContext app : apps) {
                    app.getBean(FakeProvider.class).hang();
                    String base = Tool.baseUrl(app);
                    HttpClient http = Tool.httpClient();
                    sent.add(Tool.fire(http, perInstance, "POST", i -> base + "/api/carts/" + cart(i) + "/checkout?flow=one-transaction", senders));
                }
                for (int i = 0; i < apps.size(); i++) {
                    FakeProvider provider = apps.get(i).getBean(FakeProvider.class);
                    List<Future<Reply>> futures = sent.get(i);
                    Tool.waitUntil(Duration.ofSeconds(30), () -> provider.payments().inProgress() + Tool.done(futures) >= perInstance);
                }
                for (int i = 0; i < apps.size(); i++) {
                    FakeProvider provider = apps.get(i).getBean(FakeProvider.class);
                    List<Reply> early = new ArrayList<>();
                    for (Future<Reply> future : sent.get(i)) {
                        if (future.isDone()) {
                            early.add(future.get());
                        }
                    }
                    failed += early.size();
                    total += perInstance;
                    String error = Tool.firstError(early, 201);
                    if (error != null && error.contains("too many clients") && tooMany == null) {
                        tooMany = error;
                    }
                    Tool.line("instance " + instanceName(i), provider.payments().inProgress() + " waiting on the provider, "
                            + early.size() + " failed" + (early.isEmpty() ? "" : ": " + Tool.answers(early)));
                }
                if (tooMany != null) {
                    int cause = tooMany.indexOf(" Caused by: ");
                    Tool.line("example error", Tool.shorten(cause < 0 ? tooMany : tooMany.substring(0, cause), 150));
                    if (cause >= 0) {
                        Tool.line("caused by", tooMany.substring(cause + " Caused by: ".length()));
                    }
                }
                Tool.line("Postgres connections by application", connectionsByApplication(monitor));
            } finally {
                for (ConfigurableApplicationContext app : apps) {
                    app.getBean(FakeProvider.class).releaseAll();
                }
            }
            for (List<Future<Reply>> futures : sent) {
                Tool.collect(futures);
            }
            System.out.println();
            if (failed > 0) {
                System.out.println("RESULT: TOO MANY CLIENTS. " + instances + " instances x pool " + poolSize + " = " + instances * poolSize
                        + " connections, max_connections " + maxConnections + "; " + failed + " of " + total + " checkouts failed"
                        + (tooMany != null ? " with FATAL: sorry, too many clients already" : ""));
            } else {
                System.out.println("RESULT: OK. " + total + " checkouts held " + total + " connections, and Postgres had room for all of them.");
            }
            System.out.println();
        } finally {
            for (ConfigurableApplicationContext app : apps) {
                app.close();
            }
        }
    }

    private static String connectionsByApplication(Connection monitor) throws Exception {
        List<String[]> rows = Db.query(monitor, """
                select coalesce(nullif(application_name, ''), '(none)'), count(*)
                  from pg_stat_activity
                 where backend_type = 'client backend'
                 group by 1 order by 1
                """);
        List<String> parts = new ArrayList<>();
        for (String[] row : rows.subList(1, rows.size())) {
            parts.add(row[0] + " " + row[1]);
        }
        return String.join(", ", parts);
    }

    private static String instanceName(int index) {
        return String.valueOf((char) ('a' + index));
    }

    // ---- leak ------------------------------------------------------------------------------------

    private static void leak(Options options) throws Exception {
        try (ConfigurableApplicationContext context = Tool.startApplication(List.of());
             Connection monitor = Db.connect("demo");
             ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor();
             LeakLog leakLog = new LeakLog()) {
            HikariDataSource dataSource = Tool.hikari(context);
            HikariPoolMXBean pool = dataSource.getHikariPoolMXBean();
            String base = Tool.baseUrl(context);
            HttpClient http = Tool.httpClient();
            Tool.resetShop(context.getBean(JdbcTemplate.class));
            Tool.send(http, Tool.request("GET", base + "/api/products"));

            System.out.println();
            System.out.println("Scenario: leak | " + options.slow() + " x GET " + REJECTED_REPORT + ", then "
                    + options.requests() + " x GET /api/products");
            System.out.println(Tool.settings(context));
            System.out.println();

            List<Reply> reports = Tool.collect(Tool.fire(http, options.slow(), "GET", i -> base + REJECTED_REPORT, senders));
            int leaked = pool.getActiveConnections();
            long threshold = dataSource.getLeakDetectionThreshold();
            if (leaked > 0 && threshold > 0) {
                // HikariCP checks a connection once, threshold ms after it was borrowed.
                Tool.waitUntil(Duration.ofMillis(threshold + 3000), () -> leakLog.leaks().size() >= leaked);
            }
            System.out.println(options.slow() + " low-stock reports with limit=-1 (Postgres rejects a negative LIMIT)");
            Tool.line("answers", Tool.answers(reports));
            String error = Tool.firstError(reports, 200);
            if (error != null) {
                Tool.line("example error", Tool.shorten(error, 110));
            }
            Tool.line("pool afterwards", Tool.poolState(pool));
            Tool.line(Tool.APP + " sessions in Postgres", Tool.sessionStates(monitor, Tool.APP));
            List<ILoggingEvent> leaks = leakLog.leaks();
            if (threshold <= 0) {
                Tool.line("leak detection", "off (leak-detection-threshold is 0): nothing logged");
            } else if (leaks.isEmpty()) {
                Tool.line("leak detection", "on (" + threshold + " ms): no leak reported");
            } else {
                Tool.line("leak detection", leaks.size() + " x \"" + LeakLog.message(leaks.getFirst()) + "\"");
                Tool.line("taken at", LeakLog.takenAt(leaks.getFirst()));
            }
            System.out.println();

            List<Reply> products = Tool.collect(Tool.fire(http, options.requests(), "GET", i -> base + "/api/products", senders));
            System.out.println(options.requests() + " x GET /api/products");
            Tool.line("answers", Tool.answers(products));
            System.out.println();

            long failed = options.requests() - Tool.count(products, 200);
            if (leaked > 0) {
                System.out.println("RESULT: LEAKED. " + leaked + " of " + options.slow() + " connections never returned; /products failed "
                        + failed + " of " + options.requests());
            } else {
                System.out.println("RESULT: OK. " + options.slow() + " rejected reports, every connection returned; /products answered "
                        + (options.requests() - failed) + " of " + options.requests());
            }
            System.out.println();
        }
    }

    // ---- flags -----------------------------------------------------------------------------------

    private static int cart(int index) {
        return (index - 1) % 50 + 1;
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.CHECKOUT;
        Integer slow = null;
        int requests = 20;
        int instances = 2;
        int poolSize = 60;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = scenario(value(args, ++i, arg));
                case "--checkouts" -> slow = number(value(args, ++i, arg), arg, 1, 500);
                case "--requests" -> requests = number(value(args, ++i, arg), arg, 1, 500);
                case "--instances" -> instances = number(value(args, ++i, arg), arg, 1, 5);
                case "--pool-size" -> poolSize = number(value(args, ++i, arg), arg, 1, 300);
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        int slowDefault = scenario == Scenario.BIG_POOL ? 0 : 10;
        return new Options(scenario, slow == null ? slowDefault : slow, requests, instances, poolSize);
    }

    private static Scenario scenario(String value) {
        try {
            return Scenario.from(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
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
        System.out.println("  --scenario <name>   which problem to show (default: checkout)");
        for (Scenario scenario : Scenario.values()) {
            System.out.printf("      %-16s %s (task %s)%n", scenario.flag(), scenario.summary(), scenario.tasks());
        }
        System.out.println("  --checkouts <n>     how many slow requests: checkouts, shipping quotes, or rejected reports (default: 10;");
        System.out.println("                      big-pool: one per connection of each pool)");
        System.out.println("  --requests <n>      how many GET /api/products to send while it is stuck (default: 20)");
        System.out.println("  --instances <n>     big-pool only: how many copies of the application (default: 2)");
        System.out.println("  --pool-size <n>     big-pool only: maximum-pool-size of each copy (default: 60)");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --checkouts 9");
        System.out.println("  ./demo --scenario osiv");
        System.out.println("  ./demo --scenario big-pool --instances 3 --pool-size 40");
        System.out.println("  ./demo --scenario leak");
    }

    private Demo() {
    }
}
