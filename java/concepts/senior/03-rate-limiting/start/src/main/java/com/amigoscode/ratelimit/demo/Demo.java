package com.amigoscode.ratelimit.demo;

import com.amigoscode.ratelimit.RateLimitApplication;
import com.amigoscode.ratelimit.client.HttpTransport;
import com.amigoscode.ratelimit.client.QuotesClient;
import com.amigoscode.ratelimit.client.Transport;
import com.amigoscode.ratelimit.ratelimit.FailureMode;
import com.amigoscode.ratelimit.ratelimit.Plans;
import com.amigoscode.ratelimit.ratelimit.Policy;
import com.amigoscode.ratelimit.ratelimit.RateLimitProperties;
import com.amigoscode.ratelimit.ratelimit.Strategy;
import io.lettuce.core.KeyScanCursor;
import io.lettuce.core.ScanArgs;
import io.lettuce.core.ScanCursor;
import io.lettuce.core.api.sync.RedisCommands;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Starts one or more instances of the real application, all sharing one Redis and one clock, sends
 * requests at them over HTTP the way a load balancer would, and prints who got served. Run it with
 * ./demo (or .\demo on Windows). ./demo --help lists the flags.
 */
public final class Demo {

    private enum Scenario {
        FLOOD, CRASH, BOUNDARY, RETRIES, SPOOF, PLANS, REDIS_DOWN;

        String label() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        static Scenario from(String value) {
            for (Scenario scenario : values()) {
                if (scenario.label().equalsIgnoreCase(value)) {
                    return scenario;
                }
            }
            throw new IllegalArgumentException("Unknown scenario: " + value + ". Use one of: " + names());
        }

        static String names() {
            return Arrays.stream(values()).map(Scenario::label).collect(Collectors.joining(" | "));
        }
    }

    private record Options(Scenario scenario, Strategy strategy, Integer requests, int instances, FailureMode onRedisFailure) {

        int requestsOr(int fallback) {
            return requests == null ? fallback : requests;
        }
    }

    private record Instance(ConfigurableApplicationContext context, String baseUrl) {
    }

    private record Outcome(int status, Map<String, List<String>> headers, String body, long millis, int instance) {

        String header(String name) {
            return headers.entrySet().stream()
                    .filter(entry -> entry.getKey().equalsIgnoreCase(name))
                    .map(entry -> entry.getValue().getFirst())
                    .findFirst().orElse(null);
        }
    }

    private static final HttpClient HTTP = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).build();
    private static final DemoClock CLOCK = DemoBeans.CLOCK;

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

        if (options.scenario() != Scenario.REDIS_DOWN) {
            // Every run starts from an empty Redis, with no scripts cached.
            try (Redis redis = Redis.connectOrExplain()) {
                if (redis == null) {
                    return;
                }
                redis.commands().flushdb();
                redis.commands().scriptFlush();
            }
        } else {
            Redis.quietLogging();
        }

        Strategy strategy = strategyFor(options);
        int instanceCount = options.scenario() == Scenario.FLOOD ? options.instances() : 1;
        List<Instance> instances = new ArrayList<>();
        try {
            for (int i = 0; i < instanceCount; i++) {
                instances.add(start(options, strategy));
            }
            warmUp(instances);
            CLOCK.at(0);
            switch (options.scenario()) {
                case FLOOD -> flood(options, instances);
                case CRASH -> crash(options, instances.getFirst());
                case BOUNDARY -> boundary(options, instances.getFirst());
                case RETRIES -> retries(options, instances.getFirst());
                case SPOOF -> spoof(options, instances.getFirst());
                case PLANS -> plans(options, instances.getFirst());
                case REDIS_DOWN -> redisDown(options, instances.getFirst());
            }
        } finally {
            instances.forEach(instance -> instance.context().close());
        }
    }

    /** The strategy each scenario uses unless --strategy says otherwise. Null: whatever application.properties says. */
    private static Strategy strategyFor(Options options) {
        return switch (options.scenario()) {
            case FLOOD -> options.strategy();
            case CRASH -> Strategy.FIXED_WINDOW;
            case RETRIES -> options.strategy() == null ? Strategy.TOKEN_BUCKET : options.strategy();
            case BOUNDARY, SPOOF, PLANS, REDIS_DOWN -> options.strategy() == null ? Strategy.FIXED_WINDOW : options.strategy();
        };
    }

    private static Instance start(Options options, Strategy strategy) throws IOException {
        List<String> springArgs = new ArrayList<>(List.of(
                "--server.port=0",
                "--logging.level.root=WARN",
                // A 500 is shown as one line in the output instead of a full stack trace.
                "--logging.level.org.apache.catalina.core.ContainerBase=OFF",
                "--logging.level.com.amigoscode.ratelimit=ERROR"));
        if (strategy != null) {
            springArgs.add("--ratelimit.strategy=" + strategy.label());
        }
        if (options.scenario() == Scenario.CRASH) {
            springArgs.add("--ratelimit.faults.crash-after-first-count=true");
        }
        if (options.scenario() == Scenario.REDIS_DOWN) {
            springArgs.add("--spring.data.redis.port=" + closedPort());
            springArgs.add("--spring.data.redis.connect-timeout=1s");
            springArgs.add("--spring.data.redis.timeout=1s");
            springArgs.add("--ratelimit.on-redis-failure=" + options.onRedisFailure().name().toLowerCase(Locale.ROOT));
        }
        SpringApplication app = new SpringApplication(RateLimitApplication.class, DemoBeans.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        ConfigurableApplicationContext context = app.run(springArgs.toArray(String[]::new));
        return new Instance(context, "http://localhost:" + context.getEnvironment().getProperty("local.server.port"));
    }

    // ---------------------------------------------------------------------------------------------
    // Scenarios
    // ---------------------------------------------------------------------------------------------

    private static void flood(Options options, List<Instance> instances) throws Exception {
        int requests = options.requestsOr(500);
        Instance first = instances.getFirst();
        Strategy strategy = first.context().getBean(RateLimitProperties.class).strategy();
        Policy free = first.context().getBean(Plans.class).policyFor("free");
        long backendMillis = Long.parseLong(first.context().getEnvironment().getProperty("ratelimit.backend.delay-ms", "0"));
        String workers = first.context().getEnvironment().getProperty("ratelimit.backend.workers");

        header(Scenario.FLOOD, strategy, instances.size(), limitText(free));
        System.out.println("Key A sends " + requests + " requests at once. Keys B and C send 5 each, 50 ms later.");
        System.out.println("The quote engine has " + workers + " workers and takes " + backendMillis + " ms per quote.");
        if (instances.size() > 1) {
            System.out.println("A load balancer spreads the requests round-robin over " + instances.size() + " instances.");
        }
        System.out.println();

        CountDownLatch go = new CountDownLatch(1);
        Map<String, List<Future<Outcome>>> byKey = new LinkedHashMap<>();
        long[] startedAt = new long[1];
        AtomicInteger roundRobin = new AtomicInteger();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (String key : List.of("key-a", "key-b", "key-c")) {
                int count = key.equals("key-a") ? requests : 5;
                long delay = key.equals("key-a") ? 0 : 50;
                List<Future<Outcome>> futures = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    int target = Math.floorMod(roundRobin.getAndIncrement(), instances.size());
                    futures.add(threads.submit(() -> {
                        go.await();
                        if (delay > 0) {
                            Thread.sleep(delay);
                        }
                        return send(instances, target, key, startedAt[0]);
                    }));
                }
                byKey.put(key, futures);
            }
            startedAt[0] = System.nanoTime();
            go.countDown();
        }

        System.out.println("  Client  Plan  Sent  Served (200)  Rejected (429)  Other  Slowest");
        System.out.println("  ------  ----  ----  ------------  --------------  -----  -------");
        Map<String, int[]> tallies = new LinkedHashMap<>();
        long slowestOthers = 0;
        int[] servedPerInstance = new int[instances.size()];
        for (Map.Entry<String, List<Future<Outcome>>> entry : byKey.entrySet()) {
            int served = 0;
            int rejected = 0;
            int other = 0;
            long slowest = 0;
            for (Future<Outcome> future : entry.getValue()) {
                Outcome outcome = future.get();
                slowest = Math.max(slowest, outcome.millis());
                switch (outcome.status()) {
                    case 200 -> {
                        served++;
                        if (entry.getKey().equals("key-a")) {
                            servedPerInstance[outcome.instance()]++;
                        }
                    }
                    case 429 -> rejected++;
                    default -> other++;
                }
            }
            if (!entry.getKey().equals("key-a")) {
                slowestOthers = Math.max(slowestOthers, slowest);
            }
            tallies.put(entry.getKey(), new int[] {served, rejected});
            String plan = first.context().getBean(Plans.class).planOf(entry.getKey()).orElse("?");
            System.out.printf("  %-6s  %-4s  %4d  %12d  %14d  %5d  %4d ms%n", label(entry.getKey()), plan,
                    entry.getValue().size(), served, rejected, other, slowest);
        }
        if (instances.size() > 1) {
            System.out.println();
            List<String> perInstance = new ArrayList<>();
            for (int i = 0; i < servedPerInstance.length; i++) {
                perInstance.add("instance " + (i + 1) + ": " + servedPerInstance[i]);
            }
            System.out.println("Key A served per instance: " + String.join(", ", perInstance));
        }
        System.out.println();

        int servedA = tallies.get("key-a")[0];
        int rejectedA = tallies.get("key-a")[1];
        int servedOthers = tallies.get("key-b")[0] + tallies.get("key-c")[0];
        String fleet = instances.size() + (instances.size() == 1 ? " instance" : " instances");
        if (strategy == Strategy.NONE) {
            System.out.println("RESULT: UNLIMITED. key A: " + servedA + " of " + requests + " served. Keys B and C waited up to "
                    + slowestOthers + " ms behind it for a " + backendMillis + " ms quote.");
        } else if (servedA > free.limit()) {
            System.out.println("RESULT: " + (instances.size() > 1 ? "LEAKY" : "NOT LIMITED") + ". limit " + free.limit()
                    + ", " + fleet + " served " + servedA + " of key A's " + requests + " requests"
                    + (instances.size() > 1 ? ": each instance counted on its own." : "."));
        } else {
            System.out.println("RESULT: OK. limit " + free.limit() + ", " + fleet + " served " + servedA + ", "
                    + rejectedA + " got 429. Keys B and C: " + servedOthers + " of 10 served, slowest " + slowestOthers + " ms.");
        }
        System.out.println();
    }

    private static void crash(Options options, Instance instance) throws Exception {
        int requests = options.requestsOr(100);
        Policy free = instance.context().getBean(Plans.class).policyFor("free");
        header(Scenario.CRASH, Strategy.FIXED_WINDOW, 1, limitText(free));
        System.out.println("The instance \"dies\" right after it has counted key A's first request");
        System.out.println("(ratelimit.faults.crash-after-first-count=true), then key A carries on.");
        System.out.println();

        Outcome crashed = send(List.of(instance), 0, "key-a", System.nanoTime());
        System.out.println("  " + CLOCK.time() + "  request 1          <- " + crashed.status()
                + (crashed.status() == 500 ? " (the instance crashed right after counting it)" : ""));
        List<Outcome> outcomes = burst(instance, "key-a", requests);
        System.out.println("  " + CLOCK.time() + "  requests 2 to " + (requests + 1) + "  <- " + summary(outcomes));

        System.out.println();
        System.out.println("  Limiter keys in Redis:");
        List<String> withoutTtl = new ArrayList<>();
        try (Redis redis = Redis.connectOrExplain()) {
            if (redis == null) {
                return;
            }
            for (String key : limiterKeys(redis.commands())) {
                long ttl = redis.commands().ttl(key);
                if (ttl == -1) {
                    withoutTtl.add(key);
                }
                System.out.printf("    %-40s count %-5s TTL %s%n", key, redis.commands().get(key),
                        ttl == -1 ? "-1 (never expires)" : ttl + " s");
            }
        }

        CLOCK.advance(Duration.ofMinutes(1));
        Outcome later = send(List.of(instance), 0, "key-a", System.nanoTime());
        System.out.println();
        System.out.println("  " + CLOCK.time() + "  one minute later, request " + (requests + 2) + "  <- " + later.status());
        System.out.println();

        if (!withoutTtl.isEmpty() && later.status() == 429) {
            System.out.println("RESULT: LOCKED OUT. " + withoutTtl.getFirst() + " has no TTL (TTL -1): its count never resets,"
                    + " so key A gets 429 from now on, a minute later or a year later.");
        } else if (withoutTtl.isEmpty() && later.status() == 200) {
            System.out.println("RESULT: OK. Every limiter key has a TTL, and a minute later key A is served again.");
        } else {
            System.out.println("RESULT: " + withoutTtl.size() + " limiter key(s) without a TTL; one minute later key A got "
                    + later.status() + ".");
        }
        System.out.println();
    }

    private static void boundary(Options options, Instance instance) throws Exception {
        int requests = options.requestsOr(100);
        Strategy strategy = instance.context().getBean(RateLimitProperties.class).strategy();
        Policy free = instance.context().getBean(Plans.class).policyFor("free");
        header(Scenario.BOUNDARY, strategy, 1, limitText(free));
        System.out.println("Key A sends " + requests + " requests at 12:00:59 and " + requests + " more at 12:01:00.");
        System.out.println("The application's clock is moved forward; nobody waits.");
        System.out.println();

        CLOCK.at(59);
        List<Outcome> before = burst(instance, "key-a", requests);
        System.out.println("  " + CLOCK.time() + "  " + requests + " requests  <- " + summary(before));
        CLOCK.at(60);
        List<Outcome> after = burst(instance, "key-a", requests);
        System.out.println("  " + CLOCK.time() + "  " + requests + " requests  <- " + summary(after));
        System.out.println();

        try (Redis redis = Redis.connectOrExplain()) {
            if (redis != null) {
                long total = 0;
                List<String> keys = limiterKeys(redis.commands());
                for (String key : keys) {
                    Long bytes = redis.commands().memoryUsage(key);
                    total += bytes == null ? 0 : bytes;
                    System.out.printf("  Redis: %-40s %-6s %6d bytes%n", key, redis.commands().type(key), bytes);
                }
                if (keys.isEmpty()) {
                    System.out.println("  Redis: no limiter keys (this limiter keeps its state in memory, or nowhere)");
                } else {
                    System.out.println("  Redis memory used by key A's limiter: " + total + " bytes");
                }
                System.out.println();
            }
        }

        long served = count(before, 200) + count(after, 200);
        if (served >= free.limit() * 3L / 2) {
            System.out.println("RESULT: BURST. limit " + free.limit() + " per minute, " + served
                    + " served between 12:00:59 and 12:01:00.");
        } else {
            System.out.println("RESULT: OK. limit " + free.limit() + " per minute, " + served
                    + " served between 12:00:59 and 12:01:00.");
        }
        System.out.println();
    }

    private static void retries(Options options, Instance instance) throws Exception {
        int calls = options.requestsOr(10);
        Strategy strategy = instance.context().getBean(RateLimitProperties.class).strategy();
        Policy free = instance.context().getBean(Plans.class).policyFor("free");
        header(Scenario.RETRIES, strategy, 1, limitText(free));
        System.out.println("Key A has already sent its " + free.limit() + " requests this minute. Its script then asks for "
                + calls + " quotes, one after the other,");
        System.out.println("through QuotesClient. When the client waits, the demo moves the clock instead of sleeping.");
        System.out.println();

        List<Outcome> spent = burst(instance, "key-a", free.limit());
        Outcome sample = send(List.of(instance), 0, "key-a", System.nanoTime());
        if (count(spent, 429) == 0 && sample.status() == 200) {
            System.out.println("  " + free.limit() + " + 1 requests: all served.");
            System.out.println();
            System.out.println("RESULT: NOT LIMITED. Nothing was rejected, so there is nothing to retry. Is the "
                    + strategy.label() + " limiter written yet?");
            System.out.println();
            return;
        }
        System.out.println("  A 429, as the client sees it:");
        System.out.println("    HTTP " + sample.status());
        for (String name : List.of("Retry-After", "RateLimit-Policy", "RateLimit", "Content-Type")) {
            String value = sample.header(name);
            System.out.println("    " + name + ": " + (value == null ? "(missing)" : value));
        }
        System.out.println("    " + abbreviate(sample.body(), 110));
        System.out.println();

        AtomicInteger requests = new AtomicInteger();
        AtomicInteger rejected = new AtomicInteger();
        long[] waitedMillis = new long[1];
        HttpTransport http = new HttpTransport(instance.baseUrl(), "key-a");
        Transport counting = path -> {
            requests.incrementAndGet();
            Transport.Response response = http.get(path);
            if (response.status() == 429) {
                rejected.incrementAndGet();
            }
            return response;
        };
        QuotesClient client = new QuotesClient(counting, duration -> {
            waitedMillis[0] += duration.toMillis();
            CLOCK.advance(duration);
        }, Math::random);

        int served = 0;
        for (int call = 1; call <= calls; call++) {
            int requestsBefore = requests.get();
            long waitedBefore = waitedMillis[0];
            QuotesClient.Result result = client.quote("ACME");
            if (result.status() == 200) {
                served++;
            }
            System.out.printf("  %s  call %2d  requests sent %2d  waited %5.1f s  <- %d%n", CLOCK.time(), call,
                    requests.get() - requestsBefore, (waitedMillis[0] - waitedBefore) / 1000.0, result.status());
        }
        System.out.println();
        System.out.println("Requests sent:    " + requests.get());
        System.out.println("Served (200):     " + served + " of " + calls + " calls");
        System.out.println("Rejected (429):   " + rejected.get());
        System.out.println("Time spent waiting (on the application's clock): " + waitedMillis[0] / 1000.0 + " s");
        System.out.println();
        if (waitedMillis[0] == 0 && rejected.get() > calls) {
            System.out.println("RESULT: RETRY STORM. " + calls + " calls sent " + requests.get()
                    + " requests in the same instant: " + served + " served, " + rejected.get() + " got 429.");
        } else {
            System.out.println("RESULT: OK. " + calls + " calls sent " + requests.get() + " requests and waited "
                    + waitedMillis[0] / 1000.0 + " s in total, as Retry-After asked: " + served + " served, "
                    + rejected.get() + " got 429.");
        }
        System.out.println();
    }

    private static void spoof(Options options, Instance instance) throws Exception {
        int requests = options.requestsOr(30);
        Strategy strategy = instance.context().getBean(RateLimitProperties.class).strategy();
        Policy anonymous = instance.context().getBean(Plans.class).anonymous();
        header(Scenario.SPOOF, strategy, 1, anonymous.limit() + " per minute per client address (no API key)");
        System.out.println("A script without an API key sends " + requests
                + " requests, each with a different made-up X-Forwarded-For header.");
        System.out.println("It talks to the instance directly: there is no proxy in front of it.");
        System.out.println();

        List<Outcome> outcomes = new ArrayList<>();
        for (int i = 1; i <= requests; i++) {
            String forwardedFor = "198.51.100." + i;
            Outcome outcome = send(instance, null, "X-Forwarded-For", forwardedFor);
            outcomes.add(outcome);
            if (i <= 3 || i > requests - 2) {
                System.out.printf("  request %3d  X-Forwarded-For: %-15s  <- %d%n", i, forwardedFor, outcome.status());
            } else if (i == 4) {
                System.out.println("  ...");
            }
        }
        System.out.println();
        long served = count(outcomes, 200);
        if (served > anonymous.limit()) {
            System.out.println("RESULT: BYPASSED. limit " + anonymous.limit() + " per address, " + served + " of " + requests
                    + " served: each made-up X-Forwarded-For got its own allowance.");
        } else {
            System.out.println("RESULT: OK. limit " + anonymous.limit() + " per address, " + served + " of " + requests
                    + " served, " + count(outcomes, 429) + " got 429: X-Forwarded-For from a peer that is not your proxy is ignored.");
        }
        System.out.println();
    }

    private static void plans(Options options, Instance instance) throws Exception {
        int requests = options.requestsOr(150);
        Strategy strategy = instance.context().getBean(RateLimitProperties.class).strategy();
        Plans plans = instance.context().getBean(Plans.class);
        Policy free = plans.policyFor("free");
        Policy pro = plans.policyFor("pro");
        header(Scenario.PLANS, strategy, 1, free.limit() + " per minute on free, " + pro.limit() + " on pro");
        System.out.println("Key A (free) and key C (pro) each send " + requests + " requests at once.");
        System.out.println();

        List<Outcome> keyA = burst(instance, "key-a", requests);
        List<Outcome> keyC = burst(instance, "key-c", requests);
        System.out.println("  Client  Plan  Limit  Sent  Served (200)  Rejected (429)  RateLimit-Policy sent");
        System.out.println("  ------  ----  -----  ----  ------------  --------------  ---------------------");
        printPlanRow("key A", free, keyA);
        printPlanRow("key C", pro, keyC);
        System.out.println();

        long servedC = count(keyC, 200);
        if (servedC < Math.min(requests, pro.limit())) {
            System.out.println("RESULT: WRONG PLAN. key C is on the pro plan (" + pro.limit() + " per minute) but got "
                    + servedC + " of " + requests + ".");
        } else {
            System.out.println("RESULT: OK. key A (free): " + count(keyA, 200) + " of " + requests + " served. key C (pro): "
                    + servedC + " of " + requests + " served.");
        }
        System.out.println();
    }

    private static void redisDown(Options options, Instance instance) throws Exception {
        int requests = options.requestsOr(20);
        Strategy strategy = instance.context().getBean(RateLimitProperties.class).strategy();
        Policy free = instance.context().getBean(Plans.class).policyFor("free");
        header(Scenario.REDIS_DOWN, strategy, 1, limitText(free));
        System.out.println("The instance is pointed at a Redis port where nothing listens: what it sees when the");
        System.out.println("Redis container is stopped. On Redis failure: " + options.onRedisFailure().name().toLowerCase(Locale.ROOT)
                + " (ratelimit.on-redis-failure). Key A sends " + requests + " requests.");
        System.out.println();

        List<Outcome> outcomes = new ArrayList<>();
        for (int i = 0; i < requests; i++) {
            outcomes.add(send(List.of(instance), 0, "key-a", System.nanoTime()));
        }
        Outcome first = outcomes.getFirst();
        System.out.println("  " + requests + " requests  <- " + summary(outcomes));
        System.out.println("  First answer: HTTP " + first.status()
                + (first.header("Retry-After") == null ? "" : ", Retry-After: " + first.header("Retry-After"))
                + "  " + abbreviate(first.body(), 90));
        System.out.println();

        long served = count(outcomes, 200);
        long unavailable = count(outcomes, 503);
        if (served == requests) {
            System.out.println("RESULT: FAIL-OPEN. Redis is down: " + served + " of " + requests
                    + " served, without any limit. The API stays up and is unprotected.");
        } else if (unavailable == requests) {
            System.out.println("RESULT: FAIL-CLOSED. Redis is down: " + unavailable + " of " + requests
                    + " got 503 with Retry-After. The API is protected and down.");
        } else {
            System.out.println("RESULT: BROKEN. Redis is down and " + count(outcomes, 500) + " of " + requests
                    + " requests got 500: nobody decided what should happen, so the limiter took the API down with it.");
        }
        System.out.println();
    }

    // ---------------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------------

    private static void header(Scenario scenario, Strategy strategy, int instances, String limit) {
        System.out.println();
        System.out.println("Scenario: " + scenario.label()
                + " | strategy: " + strategy.label()
                + " | instances: " + instances
                + " | limit: " + limit);
    }

    private static String limitText(Policy policy) {
        return policy.limit() + " per minute (" + policy.name() + " plan)";
    }

    private static void printPlanRow(String client, Policy policy, List<Outcome> outcomes) {
        String sent = outcomes.getFirst().header("RateLimit-Policy");
        System.out.printf("  %-6s  %-4s  %5d  %4d  %12d  %14d  %s%n", client, policy.name(), policy.limit(),
                outcomes.size(), count(outcomes, 200), count(outcomes, 429), sent == null ? "(none)" : sent);
    }

    /**
     * Opens connections and starts threads before the clock starts, so the first requests are not
     * slowed down by start-up work. /warm-up is outside /api, so nothing is counted or limited.
     */
    private static void warmUp(List<Instance> instances) throws Exception {
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (Instance instance : instances) {
                for (int i = 0; i < 200; i++) {
                    threads.submit(() -> HTTP.send(HttpRequest.newBuilder(URI.create(instance.baseUrl() + "/warm-up")).build(),
                            HttpResponse.BodyHandlers.discarding()));
                }
            }
        }
    }

    /** {@code requests} requests for one key, all at once, to one instance. */
    private static List<Outcome> burst(Instance instance, String apiKey, int requests) throws Exception {
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Outcome>> futures = new ArrayList<>();
        try (ExecutorService threads = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < requests; i++) {
                futures.add(threads.submit(() -> {
                    go.await();
                    return send(List.of(instance), 0, apiKey, System.nanoTime());
                }));
            }
            go.countDown();
        }
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<Outcome> future : futures) {
            outcomes.add(future.get());
        }
        return outcomes;
    }

    private static Outcome send(List<Instance> instances, int target, String apiKey, long startedAtNanos) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(instances.get(target).baseUrl() + "/api/quotes/ACME"));
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        long millis = (System.nanoTime() - startedAtNanos) / 1_000_000;
        return new Outcome(response.statusCode(), response.headers().map(), response.body(), millis, target);
    }

    private static Outcome send(Instance instance, String apiKey, String headerName, String headerValue) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(instance.baseUrl() + "/api/quotes/ACME"))
                .header(headerName, headerValue);
        if (apiKey != null) {
            request.header("X-API-Key", apiKey);
        }
        HttpResponse<String> response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
        return new Outcome(response.statusCode(), response.headers().map(), response.body(), 0, 0);
    }

    private static List<String> limiterKeys(RedisCommands<String, String> commands) {
        TreeSet<String> keys = new TreeSet<>();
        ScanCursor cursor = ScanCursor.INITIAL;
        do {
            KeyScanCursor<String> page = commands.scan(cursor, ScanArgs.Builder.matches("ratelimit:*").limit(500));
            keys.addAll(page.getKeys());
            cursor = page;
        } while (!cursor.isFinished());
        return new ArrayList<>(keys);
    }

    /** "99 x 200, 1 x 429" */
    private static String summary(List<Outcome> outcomes) {
        Map<Integer, Long> byStatus = outcomes.stream()
                .collect(Collectors.groupingBy(Outcome::status, java.util.TreeMap::new, Collectors.counting()));
        return byStatus.entrySet().stream()
                .map(entry -> entry.getValue() + " x " + entry.getKey())
                .collect(Collectors.joining(", "));
    }

    private static long count(List<Outcome> outcomes, int status) {
        return outcomes.stream().filter(outcome -> outcome.status() == status).count();
    }

    private static String label(String apiKey) {
        return "key " + apiKey.substring(apiKey.length() - 1).toUpperCase(Locale.ROOT);
    }

    private static String abbreviate(String text, int max) {
        String oneLine = text == null ? "" : text.replaceAll("\\s+", " ").strip();
        return oneLine.length() > max ? oneLine.substring(0, max) + "..." : oneLine;
    }

    private static int closedPort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.FLOOD;
        Strategy strategy = null;
        Integer requests = null;
        int instances = 1;
        FailureMode onRedisFailure = FailureMode.OPEN;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = Scenario.from(value(args, ++i, arg));
                case "--strategy" -> strategy = strategy(value(args, ++i, arg));
                case "--requests" -> requests = number(value(args, ++i, arg), arg, 1, 2000);
                case "--instances" -> instances = number(value(args, ++i, arg), arg, 1, 5);
                case "--on-redis-failure" -> onRedisFailure = failureMode(value(args, ++i, arg));
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        if (scenario == Scenario.SPOOF && requests != null && requests > 250) {
            throw new IllegalArgumentException("--requests must be 250 or less for the spoof scenario");
        }
        return new Options(scenario, strategy, requests, instances, onRedisFailure);
    }

    private static Strategy strategy(String value) {
        try {
            return Strategy.from(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(e.getMessage());
        }
    }

    private static FailureMode failureMode(String value) {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "open" -> FailureMode.OPEN;
            case "closed" -> FailureMode.CLOSED;
            default -> throw new IllegalArgumentException("--on-redis-failure must be open or closed, got: " + value);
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
        System.out.println("  --scenario <name>        " + Scenario.names() + " (default: flood)");
        System.out.println("                             flood       key A sends a burst; keys B and C arrive just after it");
        System.out.println("                             crash       the instance dies between counting a request and setting the TTL");
        System.out.println("                             boundary    100 requests at 12:00:59 and 100 at 12:01:00");
        System.out.println("                             retries     a client that keeps getting 429: does it wait?");
        System.out.println("                             spoof       no API key, a made-up X-Forwarded-For on every request");
        System.out.println("                             plans       a free key and a pro key, 150 requests each");
        System.out.println("                             redis-down  the instance cannot reach Redis");
        System.out.println("  --strategy <name>        " + Strategy.names());
        System.out.println("                           (default: ratelimit.strategy for flood, token-bucket for retries,");
        System.out.println("                           fixed-window for the others; crash always uses fixed-window)");
        System.out.println("  --requests <n>           how many requests the main client sends (default depends on the scenario)");
        System.out.println("  --instances <n>          instances behind the load balancer, 1 to 5, for flood (default: 1)");
        System.out.println("  --on-redis-failure <x>   open | closed, for redis-down (default: open)");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --strategy in-memory --instances 3");
        System.out.println("  ./demo --scenario boundary --strategy token-bucket");
        System.out.println("  ./demo --scenario redis-down --on-redis-failure closed");
    }

    private Demo() {
    }
}
