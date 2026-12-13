package com.amigoscode.caching.demo;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.LoggerContext;
import ch.qos.logback.classic.turbo.TurboFilter;
import ch.qos.logback.core.spi.FilterReply;
import com.amigoscode.caching.CachingApplication;
import com.amigoscode.caching.product.SlowProductSource;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.slf4j.LoggerFactory;
import org.slf4j.Marker;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.data.redis.connection.RedisConnection;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the real application, sends requests at it over HTTP, and counts how many of them had to
 * call the slow source. Run it with ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private static final List<String> SCENARIOS = List.of("repeat", "update", "basket", "stampede", "redis-down");
    private static final Pattern PRICE = Pattern.compile("\"price\"\\s*:\\s*([0-9.]+)");
    private static final Pattern CODE = Pattern.compile("\"code\"\\s*:\\s*\"([A-Z_]+)\"");
    private static final Pattern MESSAGE = Pattern.compile("\"message\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"");
    private static final String NEW_PRICE = "79.00";
    private static final AtomicReference<String> SERVER_ERROR = new AtomicReference<>();

    private record Options(String scenario, int requests, long delayMillis, Integer ttlSeconds) {
    }

    private record Response(int status, String body, long millis, int sourceCalls) {

        String price() {
            return find(PRICE, body);
        }

        String describe() {
            if (status == 200) {
                List<String> prices = new ArrayList<>();
                Matcher matcher = PRICE.matcher(body);
                while (matcher.find()) {
                    prices.add(matcher.group(1));
                }
                return "200 price " + String.join(", ", prices);
            }
            String code = find(CODE, body);
            String message = find(MESSAGE, body);
            String text = code != null ? code : message == null ? "" : message;
            if (text.length() > 80) {
                text = text.substring(0, 80) + "...";
            }
            return status + (text.isEmpty() ? "" : " " + text);
        }
    }

    private final Options options;
    private final ConfigurableApplicationContext context;
    private final SlowProductSource source;
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private final String baseUrl;

    private Demo(Options options, ConfigurableApplicationContext context) {
        this.options = options;
        this.context = context;
        this.source = context.getBean(SlowProductSource.class);
        this.baseUrl = "http://localhost:" + context.getEnvironment().getProperty("local.server.port");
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
        boolean redisDown = options.scenario().equals("redis-down");
        if (!Db.isUp()) {
            return;
        }
        if (!redisDown) {
            Redis redis = Redis.connectOrExplain();
            if (redis == null) {
                return;
            }
            redis.close();
        }

        List<String> springArgs = new ArrayList<>(List.of(
                "--server.port=0",
                "--logging.level.root=WARN",
                "--logging.level.io.netty.resolver.dns=ERROR",
                "--spring.web.error.include-message=always",
                "--catalogue.source-delay-ms=" + options.delayMillis()));
        if (options.ttlSeconds() != null) {
            springArgs.add("--catalogue.cache.products-ttl=" + options.ttlSeconds() + "s");
        }
        if (redisDown) {
            springArgs.add("--spring.data.redis.port=" + closedPort());
            springArgs.add("--spring.data.redis.timeout=1s");
            springArgs.add("--spring.data.redis.connect-timeout=1s");
        }

        SpringApplication app = new SpringApplication(CachingApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        try (ConfigurableApplicationContext context = app.run(springArgs.toArray(String[]::new))) {
            captureServerErrors();
            new Demo(options, context).run();
        }
    }

    private void run() throws Exception {
        resetDatabase();
        if (!options.scenario().equals("redis-down")) {
            redis(connection -> connection.serverCommands().flushDb());
        }
        // One throwaway request so the first real one is not slowed down by startup work.
        http.send(HttpRequest.newBuilder(URI.create(baseUrl + "/warm-up")).build(), HttpResponse.BodyHandlers.discarding());

        System.out.println();
        switch (options.scenario()) {
            case "repeat" -> repeat();
            case "update" -> update();
            case "basket" -> basket();
            case "stampede" -> stampede();
            default -> redisDown();
        }
        System.out.println();
    }

    // ---------------------------------------------------------------- scenarios

    private void repeat() throws Exception {
        int n = options.requests();
        System.out.println("Scenario: repeat | requests: " + n + " | slow source: " + options.delayMillis() + " ms");
        System.out.println("The same product page is opened " + n + " times, one request after the other.");
        System.out.println();

        int callsBefore = source.calls();
        long startedAt = System.nanoTime();
        int failed = 0;
        Response firstFailure = null;
        for (int i = 1; i <= n; i++) {
            Response response = get("/api/products/1");
            if (response.status() != 200) {
                failed++;
                firstFailure = firstFailure == null ? response : firstFailure;
            }
            if (n <= 10 || i <= 5 || i == n) {
                printStep("Request " + pad(i, n), "GET /api/products/1", response);
            } else if (i == 6) {
                System.out.println("  ...");
            }
        }
        long millis = millisSince(startedAt);
        int calls = source.calls() - callsBefore;

        System.out.println();
        System.out.println("Requests:                  " + n);
        System.out.println("Calls to the slow source:  " + calls);
        System.out.println("Time taken:                " + millis + " ms (" + (millis / n) + " ms per request)");
        System.out.println();
        if (failed > 0) {
            System.out.println("RESULT: ERROR. " + failed + " of " + n + " requests failed: " + firstFailure.describe() + serverError());
        } else if (n > 1 && calls >= n) {
            System.out.println("RESULT: NO CACHE. " + n + " requests, " + calls
                    + " calls to the slow source: every request paid the full " + options.delayMillis() + " ms.");
        } else if (n == 1) {
            System.out.println("RESULT: OK. 1 request, " + calls + " " + plural(calls, "call")
                    + " to the slow source. The first request for a product always has to load it.");
        } else {
            System.out.println("RESULT: OK. " + n + " requests, " + calls + " " + plural(calls, "call")
                    + " to the slow source. " + (n - calls == 1 ? "The other request was" : "The other " + (n - calls) + " were")
                    + " answered from Redis.");
        }
    }

    private void update() throws Exception {
        System.out.println("Scenario: update | slow source: " + options.delayMillis() + " ms");
        System.out.println("Read product 1, change its price to " + NEW_PRICE + ", read it again.");
        System.out.println();

        Response first = get("/api/products/1");
        printStep("Step 1", "GET /api/products/1", first);
        Response second = get("/api/products/1");
        printStep("Step 2", "GET /api/products/1", second);
        Response put = send(HttpRequest.newBuilder(URI.create(baseUrl + "/api/products/1/price"))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString("{\"price\":" + NEW_PRICE + "}")));
        printStep("Step 3", "PUT /api/products/1/price " + NEW_PRICE, put);
        Response after = get("/api/products/1");
        printStep("Step 4", "GET /api/products/1", after);

        String inDatabase = context.getBean(JdbcTemplate.class)
                .queryForObject("select price::text from product where id = 1", String.class);
        System.out.println();
        System.out.println("Price in the database:     " + inDatabase);
        System.out.println("Price GET returned:        " + after.price());
        System.out.println();
        if (first.status() != 200 || put.status() != 200 || after.status() != 200) {
            System.out.println("RESULT: ERROR. A request failed: " + (put.status() != 200 ? put : after).describe() + serverError());
        } else if (!inDatabase.equals(after.price())) {
            System.out.println("RESULT: STALE. The price was changed to " + inDatabase + ", but GET still returns "
                    + after.price() + " from the cache.");
        } else {
            System.out.println("RESULT: OK. GET returns the new price, " + inDatabase + ".");
        }
    }

    private void basket() throws Exception {
        int n = options.requests();
        System.out.println("Scenario: basket | requests: " + n + " | slow source: " + options.delayMillis() + " ms");
        System.out.println("The product page for product 1 is opened twice, then the basket page with products 1, 2 and 3 "
                + n + " times.");
        System.out.println();

        int callsBefore = source.calls();
        printStep("Product page", "GET /api/products/1", get("/api/products/1"));
        printStep("Product page", "GET /api/products/1", get("/api/products/1"));
        int productPageCalls = source.calls() - callsBefore;

        callsBefore = source.calls();
        int failed = 0;
        for (int i = 1; i <= n; i++) {
            Response response = get("/api/products?ids=1,2,3");
            failed += response.status() == 200 ? 0 : 1;
            if (n <= 10 || i <= 5 || i == n) {
                printStep("Basket " + pad(i, n), "GET /api/products?ids=1,2,3", response);
            } else if (i == 6) {
                System.out.println("  ...");
            }
        }
        int basketCalls = source.calls() - callsBefore;

        System.out.println();
        System.out.println("Calls to the slow source, product page (2 requests):        " + productPageCalls);
        System.out.println("Calls to the slow source, basket (" + n + " requests x 3 products): " + basketCalls);
        System.out.println();
        if (failed > 0) {
            System.out.println("RESULT: ERROR. " + failed + " of " + n + " basket requests failed." + serverError());
        } else if (productPageCalls == 2 && basketCalls >= n * 3) {
            System.out.println("RESULT: NOT CACHED. Nothing is cached yet: the product page and the basket call the slow source"
                    + " for every product, every time.");
        } else if (basketCalls >= n * 3) {
            System.out.println("RESULT: NOT CACHED. The basket called the slow source " + basketCalls
                    + " times for 3 products. Product 1 was already in the cache, and the basket did not even look.");
        } else {
            System.out.println("RESULT: OK. The basket called the slow source " + basketCalls + " "
                    + plural(basketCalls, "time") + ": only for the products that were not cached yet.");
        }
    }

    private void stampede() throws Exception {
        int n = options.requests();
        System.out.println("Scenario: stampede | requests: " + n + " | slow source: " + options.delayMillis() + " ms");
        System.out.println("Products 1 and 2 are read once, to fill the cache. Then the entry for product 1 expires, and "
                + n + " requests for it arrive at the same moment.");
        System.out.println();

        get("/api/products/1");
        get("/api/products/2");
        redis(connection -> connection.keyCommands().del("products::1".getBytes()));
        System.out.println("  products::1 removed from Redis, as if its TTL had just run out.");
        System.out.println();

        int callsBefore = source.calls(1);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Response>> futures = new ArrayList<>();
        Future<Response> otherProduct;
        long startedAt;
        try (ExecutorService clients = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < n; i++) {
                futures.add(clients.submit(() -> {
                    go.await();
                    return get("/api/products/1");
                }));
            }
            // A little later, somebody opens product 2, which is still in the cache.
            otherProduct = clients.submit(() -> {
                go.await();
                Thread.sleep(Math.min(50, Math.max(1, options.delayMillis() / 4)));
                return get("/api/products/2");
            });
            startedAt = System.nanoTime();
            go.countDown();
        }
        long millis = millisSince(startedAt);
        int calls = source.calls(1) - callsBefore;
        int failed = 0;
        for (Future<Response> future : futures) {
            failed += future.get().status() == 200 ? 0 : 1;
        }
        Response other = otherProduct.get();

        System.out.println("Requests for product 1:          " + n + ", all at the same moment");
        System.out.println("Slow source calls for product 1: " + calls);
        System.out.println("Failed requests:                 " + failed);
        System.out.println("Time taken:                      " + millis + " ms");
        System.out.println("Meanwhile, GET /api/products/2:  " + other.millis() + " ms");
        System.out.println();
        if (failed > 0) {
            System.out.println("RESULT: ERROR. " + failed + " of " + n + " requests failed." + serverError());
        } else if (calls > 1) {
            System.out.println("RESULT: STAMPEDE. " + n + " requests missed the cache together and " + calls
                    + " of them called the slow source for the same product.");
        } else {
            System.out.println("RESULT: OK. " + n + " requests missed the cache together, " + calls
                    + " called the slow source, the others waited and read the result from Redis.");
        }
    }

    private void redisDown() throws Exception {
        int n = options.requests();
        System.out.println("Scenario: redis-down | requests: " + n + " | slow source: " + options.delayMillis() + " ms");
        System.out.println("The application is pointed at a Redis that is not there, then asked for product 1 "
                + n + " times.");
        System.out.println();

        int callsBefore = source.calls();
        int failed = 0;
        Response firstFailure = null;
        for (int i = 1; i <= n; i++) {
            Response response = get("/api/products/1");
            if (response.status() != 200) {
                failed++;
                firstFailure = firstFailure == null ? response : firstFailure;
            }
            if (n <= 10 || i <= 5 || i == n) {
                printStep("Request " + pad(i, n), "GET /api/products/1", response);
            } else if (i == 6) {
                System.out.println("  ...");
            }
        }
        int calls = source.calls() - callsBefore;

        System.out.println();
        System.out.println("Requests:                  " + n);
        System.out.println("Failed requests:           " + failed);
        System.out.println("Calls to the slow source:  " + calls);
        System.out.println();
        if (failed > 0) {
            System.out.println("RESULT: DOWN. Redis is not reachable, so " + failed + " of " + n
                    + " requests failed: " + firstFailure.describe() + serverError());
        } else {
            System.out.println("RESULT: OK. Redis is not reachable, and all " + n
                    + " requests were answered from the slow source instead.");
        }
    }

    // ---------------------------------------------------------------- helpers

    private Response get(String path) throws IOException, InterruptedException {
        return send(HttpRequest.newBuilder(URI.create(baseUrl + path)).GET());
    }

    private Response send(HttpRequest.Builder request) throws IOException, InterruptedException {
        int callsBefore = source.calls();
        long startedAt = System.nanoTime();
        HttpResponse<String> response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Response(response.statusCode(), response.body(), millisSince(startedAt), source.calls() - callsBefore);
    }

    private static void printStep(String label, String request, Response response) {
        String source = response.sourceCalls() == 0 ? "slow source not called"
                : "slow source called" + (response.sourceCalls() > 1 ? " " + response.sourceCalls() + " times" : "");
        System.out.printf("  %-14s %-34s <- %-26s %5d ms  %s%n", label, request, response.describe(), response.millis(), source);
    }

    /**
     * A 500 is logged by Tomcat with a long stack trace. Keep only the root cause, and print it in
     * the RESULT line instead. Added after startup, because Spring Boot resets logging when it starts.
     */
    private static void captureServerErrors() {
        LoggerContext logging = (LoggerContext) LoggerFactory.getILoggerFactory();
        logging.addTurboFilter(new TurboFilter() {
            @Override
            public FilterReply decide(Marker marker, Logger logger, Level level, String format, Object[] params, Throwable t) {
                if (t == null || !logger.getName().startsWith("org.apache.catalina.core.ContainerBase")) {
                    return FilterReply.NEUTRAL;
                }
                Throwable root = t;
                while (root.getCause() != null && root.getCause() != root) {
                    root = root.getCause();
                }
                SERVER_ERROR.compareAndSet(null, root.getClass().getSimpleName() + ": " + root.getMessage());
                return FilterReply.DENY;
            }
        });
    }

    /** " Cause: ..." for the first 500 the server logged, or nothing. */
    private static String serverError() {
        String error = SERVER_ERROR.get();
        return error == null ? "" : System.lineSeparator() + "        Cause: " + error;
    }

    private void resetDatabase() {
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        jdbc.execute("truncate table price_change restart identity");
        jdbc.update("""
                update product set price = v.price
                  from (values (1, 89.00), (2, 329.00), (3, 149.00)) as v(id, price)
                 where product.id = v.id
                """);
    }

    private interface RedisWork {
        void run(RedisConnection connection);
    }

    private void redis(RedisWork work) {
        try (RedisConnection connection = context.getBean(RedisConnectionFactory.class).getConnection()) {
            work.run(connection);
        }
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static long millisSince(long nanos) {
        return (System.nanoTime() - nanos) / 1_000_000;
    }

    private static String pad(int i, int n) {
        return String.format("%" + String.valueOf(n).length() + "d", i);
    }

    private static String plural(int count, String word) {
        return count == 1 ? word : word + "s";
    }

    private static String find(Pattern pattern, String body) {
        Matcher matcher = pattern.matcher(body == null ? "" : body);
        return matcher.find() ? matcher.group(1) : null;
    }

    private static Options parse(String[] args) {
        String scenario = "repeat";
        Integer requests = null;
        long delayMillis = 200;
        Integer ttlSeconds = null;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> {
                    scenario = value(args, ++i, arg);
                    if (!SCENARIOS.contains(scenario)) {
                        throw new IllegalArgumentException("Unknown scenario: " + scenario + ". Use one of " + SCENARIOS);
                    }
                }
                case "--requests" -> requests = number(value(args, ++i, arg), arg, 1, 500);
                case "--delay-ms" -> delayMillis = number(value(args, ++i, arg), arg, 0, 60_000);
                case "--ttl" -> ttlSeconds = number(value(args, ++i, arg), arg, 1, 86_400);
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        int defaultRequests = switch (scenario) {
            case "basket", "redis-down" -> 5;
            default -> 20;
        };
        return new Options(scenario, requests == null ? defaultRequests : requests, delayMillis, ttlSeconds);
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
        System.out.println("  --scenario <name>   what to run (default: repeat)");
        System.out.println("                        repeat      the same product page, many times in a row");
        System.out.println("                        update      read a product, change its price, read it again");
        System.out.println("                        basket      the basket page, which shows products 1, 2 and 3");
        System.out.println("                        stampede    a cached product expires and many requests arrive at once");
        System.out.println("                        redis-down  the application cannot reach Redis");
        System.out.println("  --requests <n>      how many requests (default: 20; basket and redis-down: 5)");
        System.out.println("  --delay-ms <n>      how long the slow source takes per product (default: 200)");
        System.out.println("  --ttl <seconds>     how long a cached product lives, instead of catalogue.cache.products-ttl");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario update");
        System.out.println("  ./demo --scenario stampede --requests 50");
        System.out.println("  ./demo --requests 1 --ttl 15     then ./inspect --watch, and see the entry expire");
    }
}
