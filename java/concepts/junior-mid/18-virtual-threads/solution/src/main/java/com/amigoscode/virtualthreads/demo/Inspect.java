package com.amigoscode.virtualthreads.demo;

import static com.amigoscode.virtualthreads.demo.Tool.line;

import com.amigoscode.virtualthreads.airline.FakeAirline;
import com.amigoscode.virtualthreads.demo.Tool.Reply;
import com.amigoscode.virtualthreads.money.RateTable;
import com.amigoscode.virtualthreads.threads.InFlightRequests;
import com.amigoscode.virtualthreads.threads.ServerThreads;
import com.zaxxer.hikari.HikariDataSource;
import com.zaxxer.hikari.HikariPoolMXBean;
import java.lang.management.ManagementFactory;
import java.net.http.HttpClient;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordingStream;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Async;
import org.springframework.scheduling.annotation.EnableAsync;

/**
 * Starts the application, sends slow searches at it, and while they are all waiting for the
 * airline, looks at the threads: which threads hold the requests, which carrier threads are under
 * them, what Tomcat, HikariCP and Postgres see. Then it reports every virtual thread that was
 * pinned, from JFR. Run it with ./inspect (or .\inspect on Windows). ./inspect --help lists the flags.
 */
public final class Inspect {

    private static final long AIRLINE_MILLIS = 3_000;

    public static void main(String[] args) throws Exception {
        int requests = 50;
        Boolean virtual = null;
        try {
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--requests" -> requests = Integer.parseInt(args[++i]);
                    case "--virtual" -> virtual = switch (args[++i]) {
                        case "on", "true" -> true;
                        case "off", "false" -> false;
                        default -> throw new IllegalArgumentException();
                    };
                    default -> throw new IllegalArgumentException();
                }
            }
            if (requests < 1 || requests > 1_000) {
                throw new IllegalArgumentException();
            }
        } catch (RuntimeException e) {
            System.out.println("Usage: ./inspect [--requests <n>] [--virtual on|off]     (Windows: .\\inspect ...)");
            System.out.println();
            System.out.println("  --requests <n>     how many slow searches to send at the same moment (default: 50)");
            System.out.println("  --virtual on|off   virtual threads for this run only (default: what application.properties says)");
            return;
        }
        if (!Db.isUp()) {
            return;
        }
        List<String> springArgs = new ArrayList<>(List.of("--airline.delay-ms=" + AIRLINE_MILLIS));
        if (virtual != null) {
            springArgs.add("--spring.threads.virtual.enabled=" + virtual);
        }
        try (ConfigurableApplicationContext context = Tool.startApplication(springArgs, AsyncProbe.class);
             ExecutorService senders = Executors.newVirtualThreadPerTaskExecutor()) {
            inspect(context, requests, senders);
        }
    }

    /** Only used by inspect: shows which thread runs an @Async method. Not part of the application. */
    @EnableAsync
    public static class AsyncProbe {

        @Async
        public CompletableFuture<String> whoRunsMe() {
            return CompletableFuture.completedFuture(Thread.currentThread().toString());
        }
    }

    private static void inspect(ConfigurableApplicationContext context, int requests, ExecutorService senders) throws Exception {
        InFlightRequests inFlight = context.getBean(InFlightRequests.class);
        ServerThreads server = context.getBean(ServerThreads.class);
        FakeAirline airline = context.getBean(FakeAirline.class);
        HikariDataSource dataSource = Tool.hikari(context);
        HikariPoolMXBean pool = dataSource.getHikariPoolMXBean();
        TaskExecutor taskExecutor = context.getBean("applicationTaskExecutor", TaskExecutor.class);
        boolean virtualOn = context.getEnvironment().getProperty("spring.threads.virtual.enabled", Boolean.class, false);
        String baseUrl = Tool.baseUrl(context);
        HttpClient http = Tool.httpClient();

        System.out.println();
        System.out.println("SETTINGS");
        line("  spring.threads.virtual.enabled", virtualOn);
        line("  Tomcat runs each request on", server.describe());
        line("  @Async and applicationTaskExecutor", describe(taskExecutor));
        line("  HikariCP pool", "at most " + dataSource.getMaximumPoolSize() + " connections, "
                + dataSource.getConnectionTimeout() + " ms connection timeout");
        line("  Postgres max_connections", postgres("show max_connections"));
        line("  CPU cores (= carrier threads by default)", Runtime.getRuntime().availableProcessors());
        line("  The airline", "answers in " + airline.delayMillis() + " ms (slowed down for inspect), allows "
                + airline.maxConcurrentCalls() + " calls at once");

        List<RecordedEvent> pinned = new CopyOnWriteArrayList<>();
        try (RecordingStream jfr = new RecordingStream()) {
            jfr.enable("jdk.VirtualThreadPinned").withThreshold(Duration.ZERO).withStackTrace();
            jfr.onEvent("jdk.VirtualThreadPinned", pinned::add);
            jfr.startAsync();

            // A few searches first, so the snapshot does not show startup work.
            for (int i = 0; i < 2; i++) {
                Tool.send(http, Tool.get(baseUrl + "/api/fares?route=MAN-BCN"));
            }
            inFlight.reset();
            int tablesBefore = RateTable.timesBuilt();
            List<Future<Reply>> futures = Tool.fire(http, requests, i -> Tool.get(baseUrl + "/api/fares?route=LHR-JFK"), senders);

            // Wait until every search is either being served or waiting in Tomcat's queue.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2);
            while (inFlight.current() + server.queued() < requests && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }
            Thread.sleep(300);
            snapshot(requests, inFlight, server, pool);

            List<Reply> replies = Tool.collect(futures);
            System.out.println();
            System.out.println("AFTER ALL " + requests + " SEARCHES WERE ANSWERED");
            line("  Answers", Tool.answers(replies));
            line("  Rate tables built for them", RateTable.timesBuilt() - tablesBefore);
            line("  An @Async method ran on", context.getBean(AsyncProbe.class).whoRunsMe().get());
            jfr.stop();
        }
        pinningReport(pinned);
        System.out.println();
    }

    private static void snapshot(int requests, InFlightRequests inFlight, ServerThreads server, HikariPoolMXBean pool) throws Exception {
        List<Thread> live = inFlight.liveThreads();
        long virtual = live.stream().filter(Thread::isVirtual).count();
        long mounted = live.stream().filter(thread -> InFlightRequests.carrierOf(thread) != null).count();
        System.out.println();
        System.out.println("WHILE " + requests + " SEARCHES WAIT (a snapshot)");
        line("  Requests in flight", inFlight.current());
        line("  Requests waiting in Tomcat's queue", server.queued());
        line("  Threads holding them", virtual + " virtual, " + (live.size() - virtual) + " platform");
        if (virtual > 0) {
            line("  Virtual threads mounted on a carrier now", mounted + " of " + virtual);
            line("  Carriers they started on", inFlight.carriers().size() + " (" + Tool.some(new ArrayList<>(inFlight.carriers()), 2) + ")");
        }
        line("  Platform threads in the whole JVM", ManagementFactory.getThreadMXBean().getThreadCount());
        line("  HikariCP connections", "active " + pool.getActiveConnections() + ", idle " + pool.getIdleConnections()
                + ", requests waiting for one " + pool.getThreadsAwaitingConnection());
        line("  Postgres sessions of this app, by state", postgres("""
                select coalesce(string_agg(state || ': ' || n, ', ' order by state), 'none')
                  from (select state, count(*) as n
                          from pg_stat_activity
                         where datname = current_database() and backend_type = 'client backend'
                           and application_name = 'PostgreSQL JDBC Driver' and pid <> pg_backend_pid()
                         group by state) s
                """));
        System.out.println();
        System.out.println("  Three of the request threads, as Thread.toString() prints them:");
        live.stream().limit(3).forEach(thread -> System.out.println("    " + thread));
        System.out.println("  Where the first one is waiting (top of its stack):");
        if (!live.isEmpty()) {
            StackTraceElement[] stack = live.getFirst().getStackTrace();
            List<String> frames = new ArrayList<>();
            for (StackTraceElement frame : stack) {
                String text = frame.getClassName() + "." + frame.getMethodName();
                if (frame.getClassName().startsWith("com.amigoscode") || frames.size() < 4) {
                    frames.add(text);
                }
                if (frame.getClassName().startsWith("com.amigoscode.virtualthreads.fares.FareController")) {
                    break;
                }
            }
            frames.forEach(frame -> System.out.println("    " + frame));
        }
    }

    private static void pinningReport(List<RecordedEvent> events) {
        System.out.println();
        System.out.println("PINNING (JFR event jdk.VirtualThreadPinned, recorded during this run)");
        if (events.isEmpty()) {
            System.out.println("  none. No virtual thread was pinned to its carrier while it blocked.");
            return;
        }
        Map<String, Integer> byReason = new LinkedHashMap<>();
        for (RecordedEvent event : events) {
            String reason = event.hasField("pinnedReason") ? event.getString("pinnedReason") : "(no reason given)";
            byReason.merge(reason + " | at " + firstApplicationFrame(event), 1, Integer::sum);
        }
        System.out.println("  " + events.size() + " pinned blocks:");
        byReason.forEach((reason, count) -> System.out.println("    " + count + " x " + reason));
    }

    private static String firstApplicationFrame(RecordedEvent event) {
        if (event.getStackTrace() == null) {
            return "(no stack trace)";
        }
        for (RecordedFrame frame : event.getStackTrace().getFrames()) {
            String type = frame.getMethod().getType().getName();
            if (!type.startsWith("java.") && !type.startsWith("jdk.") && !type.startsWith("sun.")) {
                return type + "." + frame.getMethod().getName();
            }
        }
        return "(JDK code only)";
    }

    private static String describe(TaskExecutor executor) {
        String type = executor.getClass().getSimpleName();
        if (executor instanceof org.springframework.core.task.SimpleAsyncTaskExecutor simple) {
            return type + ": a new " + (isVirtual(simple) ? "virtual" : "platform") + " thread for every task"
                    + (simple.getConcurrencyLimit() > 0 ? ", at most " + simple.getConcurrencyLimit() + " at once" : ", no limit");
        }
        if (executor instanceof org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor pool) {
            return type + ": a pool of " + pool.getCorePoolSize() + " platform threads"
                    + (pool.getQueueCapacity() == Integer.MAX_VALUE ? ", unbounded queue" : ", queue of " + pool.getQueueCapacity());
        }
        return type;
    }

    private static boolean isVirtual(org.springframework.core.task.SimpleAsyncTaskExecutor executor) {
        CompletableFuture<Boolean> virtual = new CompletableFuture<>();
        executor.execute(() -> virtual.complete(Thread.currentThread().isVirtual()));
        return virtual.join();
    }

    private static String postgres(String sql) {
        try (Connection connection = Db.connect(); Statement statement = connection.createStatement();
             ResultSet result = statement.executeQuery(sql)) {
            return result.next() ? result.getString(1) : "";
        } catch (Exception e) {
            return "(could not ask Postgres: " + e.getMessage() + ")";
        }
    }

    private Inspect() {
    }
}
