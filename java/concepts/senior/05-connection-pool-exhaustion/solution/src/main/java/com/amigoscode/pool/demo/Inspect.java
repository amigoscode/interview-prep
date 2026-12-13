package com.amigoscode.pool.demo;

import com.amigoscode.pool.demo.Tool.Reply;
import com.amigoscode.pool.provider.FakeProvider;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.IntFunction;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the application, runs one scenario, and shows what you cannot see from outside: the
 * connection pool's numbers over the whole run, and what Postgres sees while the requests are stuck
 * (pg_stat_activity, max_connections, connections per application). Run it with ./inspect
 * (or .\inspect on Windows).
 */
public final class Inspect {

    private static final String SESSIONS = """
            select pid,
                   coalesce(application_name, '') as application_name,
                   coalesce(state, '') as state,
                   coalesce(round(extract(epoch from (now() - xact_start)) * 1000)::text, '') as xact_age_ms,
                   left(regexp_replace(query, '\\s+', ' ', 'g'), 62) as last_statement
              from pg_stat_activity
             where backend_type = 'client backend'
               and pid <> pg_backend_pid()
             order by application_name, state, pid
            """;

    private static final String BY_STATE = """
            select coalesce(application_name, '') as application_name,
                   coalesce(state, '') as state,
                   count(*) as sessions,
                   coalesce(max(round(extract(epoch from (now() - xact_start)) * 1000))::text, '') as oldest_xact_ms
              from pg_stat_activity
             where backend_type = 'client backend'
               and pid <> pg_backend_pid()
             group by 1, 2
             order by 1, 2
            """;

    private static final String SETTINGS = """
            select current_setting('max_connections') as max_connections,
                   current_setting('superuser_reserved_connections') as superuser_reserved_connections,
                   current_setting('reserved_connections') as reserved_connections,
                   (select count(*) from pg_stat_activity where backend_type = 'client backend') as in_use_now
            """;

    private static final String PER_APPLICATION = """
            select coalesce(nullif(application_name, ''), '(none)') as application_name, count(*) as connections
              from pg_stat_activity
             where backend_type = 'client backend'
             group by 1
             order by 2 desc, 1
            """;

    private record Row(long millis, String phase, int active, int idle, int waiting, int total) {
    }

    public static void main(String[] args) throws Exception {
        Scenario scenario = Scenario.CHECKOUT;
        int slow = 10;
        int requests = 20;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--scenario" -> scenario = Scenario.from(next(args, ++i));
                    case "--checkouts" -> slow = Integer.parseInt(next(args, ++i));
                    case "--requests" -> requests = Integer.parseInt(next(args, ++i));
                    default -> throw new IllegalArgumentException("Unknown option: " + args[i]);
                }
            }
            if (scenario == Scenario.BIG_POOL) {
                throw new IllegalArgumentException("big-pool has no inspect view: ./demo --scenario big-pool prints the Postgres side itself");
            }
        } catch (RuntimeException e) {
            System.out.println(e.getMessage());
            System.out.println();
            System.out.println("Usage: ./inspect [--scenario checkout|one-transaction|osiv|leak] [--checkouts n] [--requests n]");
            System.out.println("       (Windows: .\\inspect ...)  Default: --scenario checkout --checkouts 10 --requests 20");
            return;
        }
        if (!Db.isUp()) {
            return;
        }
        run(scenario, slow, requests);
        System.exit(0);
    }

    private static void run(Scenario scenario, int slow, int requests) throws Exception {
        IntFunction<String> path = switch (scenario) {
            case OSIV -> i -> "/api/carts/" + cart(i) + "/shipping";
            case ONE_TRANSACTION -> i -> "/api/carts/" + cart(i) + "/checkout?flow=one-transaction";
            case LEAK -> i -> "/api/reports/low-stock?below=100&limit=-1";
            default -> i -> "/api/carts/" + cart(i) + "/checkout";
        };
        String method = scenario == Scenario.CHECKOUT || scenario == Scenario.ONE_TRANSACTION ? "POST" : "GET";
        String what = switch (scenario) {
            case OSIV -> "shipping quotes";
            case LEAK -> "rejected reports";
            default -> "checkouts";
        };

        try (ConfigurableApplicationContext context = Tool.startApplication(List.of());
             Connection monitor = Db.connect("inspect");
             ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            FakeProvider provider = context.getBean(FakeProvider.class);
            FakeProvider.Endpoint endpoint = scenario == Scenario.OSIV ? provider.shipping() : provider.payments();
            HikariPoolMXBean pool = Tool.hikari(context).getHikariPoolMXBean();
            String base = Tool.baseUrl(context);
            HttpClient http = Tool.httpClient();
            Tool.resetShop(context.getBean(JdbcTemplate.class));
            Tool.send(http, Tool.request("GET", base + "/api/products"));

            System.out.println();
            System.out.println("Scenario: " + scenario.flag() + " | " + slow + " " + what + ", then " + requests + " x GET /api/products");
            System.out.println(Tool.settings(context));

            List<Row> rows = Collections.synchronizedList(new ArrayList<>());
            String[] phase = {"idle application"};
            boolean[] running = {true};
            long start = System.nanoTime();
            CompletableFuture<Void> sampler = CompletableFuture.runAsync(() -> {
                Row last = null;
                while (running[0]) {
                    Row row = new Row((System.nanoTime() - start) / 1_000_000, phase[0], pool.getActiveConnections(),
                            pool.getIdleConnections(), pool.getThreadsAwaitingConnection(), pool.getTotalConnections());
                    if (last == null || row.active() != last.active() || row.idle() != last.idle() || row.waiting() != last.waiting()
                            || row.total() != last.total() || !row.phase().equals(last.phase())) {
                        rows.add(row);
                        last = row;
                    }
                    try {
                        Thread.sleep(10);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, Executors.newVirtualThreadPerTaskExecutor());

            List<String[]> byState;
            List<String[]> sessions;
            List<String[]> settings;
            List<String[]> perApplication;
            List<Future<Reply>> stuck;
            if (scenario != Scenario.LEAK) {
                provider.hang();
            }
            try {
                Thread.sleep(50);
                phase[0] = slow + " " + what + " sent";
                stuck = Tool.fire(http, slow, method, i -> base + path.apply(i), senders);
                if (scenario == Scenario.LEAK) {
                    Tool.collect(stuck);
                    phase[0] = "reports answered";
                } else {
                    Tool.waitUntil(Duration.ofSeconds(30), () -> endpoint.inProgress() + Tool.done(stuck) >= slow);
                    phase[0] = "all " + what + " at the provider";
                }
                Thread.sleep(300);
                byState = Db.query(monitor, BY_STATE);
                sessions = Db.query(monitor, SESSIONS);
                settings = Db.query(monitor, SETTINGS);
                perApplication = Db.query(monitor, PER_APPLICATION);

                phase[0] = requests + " x /api/products sent";
                Tool.collect(Tool.fire(http, requests, "GET", i -> base + "/api/products", senders));
                phase[0] = "/api/products answered";
                Thread.sleep(100);
            } finally {
                provider.releaseAll();
            }
            if (scenario != Scenario.LEAK) {
                phase[0] = "provider answers";
                Tool.collect(stuck);
                Tool.waitUntil(Duration.ofSeconds(5), () -> pool.getActiveConnections() == 0);
                phase[0] = "all " + what + " answered";
                Thread.sleep(100);
            }
            running[0] = false;
            sampler.join();

            System.out.println();
            System.out.println("POOL OVER THE RUN (HikariPoolMXBean, sampled every 10 ms, a row each time a number changes)");
            List<String[]> table = new ArrayList<>();
            table.add(new String[] {"ms", "phase", "active", "idle", "waiting", "total"});
            synchronized (rows) {
                for (Row row : rows) {
                    table.add(new String[] {String.valueOf(row.millis()), row.phase(), String.valueOf(row.active()),
                            String.valueOf(row.idle()), String.valueOf(row.waiting()), String.valueOf(row.total())});
                }
            }
            Db.printTable(table);
            System.out.println();
            String when = scenario == Scenario.LEAK ? "AFTER THE REPORTS" : "WHILE THE PROVIDER HANGS";
            System.out.println("POSTGRES " + when + ": SESSIONS BY STATE (pg_stat_activity)");
            Db.printTable(byState);
            System.out.println();
            System.out.println("POSTGRES " + when + ": EVERY SESSION (xact_age_ms = how long its transaction has been open)");
            Db.printTable(sessions);
            System.out.println();
            System.out.println("CONNECTIONS: THE LIMIT AND WHO USES THEM");
            Db.printTable(settings);
            System.out.println();
            Db.printTable(perApplication);
            System.out.println();
        }
    }

    private static int cart(int index) {
        return (index - 1) % 50 + 1;
    }

    private static String next(String[] args, int index) {
        if (index >= args.length) {
            throw new IllegalArgumentException(args[index - 1] + " needs a value");
        }
        return args[index];
    }

    private Inspect() {
    }
}
