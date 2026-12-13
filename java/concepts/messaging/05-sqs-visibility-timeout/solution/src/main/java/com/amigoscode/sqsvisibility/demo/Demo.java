package com.amigoscode.sqsvisibility.demo;

import com.amigoscode.sqsvisibility.SqsVisibilityApplication;
import com.amigoscode.sqsvisibility.job.FakeInvoiceRenderer;
import com.amigoscode.sqsvisibility.sqs.JobQueue;
import com.amigoscode.sqsvisibility.sqs.QueueStats;
import com.amigoscode.sqsvisibility.sqs.Queues;
import com.amigoscode.sqsvisibility.sqs.SqsCallCounter;
import com.amigoscode.sqsvisibility.worker.InvoiceWorker;
import com.amigoscode.sqsvisibility.worker.WorkerFactory;
import com.amigoscode.sqsvisibility.worker.WorkerGroup;
import com.amigoscode.sqsvisibility.worker.WorkerSettings;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.ToIntFunction;
import org.springframework.boot.Banner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.WebApplicationType;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Starts the application, puts invoice e-mail jobs on the queue, runs several workers against it
 * and prints what happened to every job. Run it with ./demo (or .\demo on Windows).
 * ./demo --help lists the flags.
 */
public final class Demo {

    private enum Scenario {
        CRASH("every 6th job crashes half way on its first attempt"),
        SLOW("every 10th job is slow on its first attempt: it takes longer than the visibility timeout"),
        DUPLICATES("every 5th job is sent twice, as a producer does when it retries a send"),
        POLLING("jobs arrive one per second while the worker polls"),
        BATCH("one worker, every 6th job crashes on its first attempt; count the SQS calls");

        private final String description;

        Scenario(String description) {
            this.description = description;
        }

        static String names() {
            return String.join(" | ", java.util.Arrays.stream(values()).map(s -> s.name().toLowerCase(Locale.ROOT)).toList());
        }
    }

    private record Options(Scenario scenario, int jobs, int workers, int visibilityTimeout, Integer waitTime,
                           long slowMillis, boolean verbose) {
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
        if (!Services.areUp()) {
            return;
        }

        SpringApplication app = new SpringApplication(SqsVisibilityApplication.class);
        app.setBannerMode(Banner.Mode.OFF);
        app.setLogStartupInfo(false);
        app.setWebApplicationType(WebApplicationType.NONE);
        String[] springArgs = {
                "--logging.level.root=WARN",
                "--logging.level.com.amigoscode.sqsvisibility.worker=" + (options.verbose() ? "DEBUG" : "INFO"),
                "--logging.pattern.console=  %d{HH:mm:ss.SSS}  %msg%n"};
        try (ConfigurableApplicationContext context = app.run(springArgs)) {
            new Run(options, context).execute();
        }
    }

    /** One run of the demo. */
    private static final class Run {

        private final Options options;
        private final Queues queues;
        private final WorkerFactory workerFactory;
        private final FakeInvoiceRenderer renderer;
        private final SqsCallCounter calls;
        private final JdbcTemplate jdbc;
        private long startedAt;

        Run(Options options, ConfigurableApplicationContext context) {
            this.options = options;
            this.queues = context.getBean(Queues.class);
            this.workerFactory = context.getBean(WorkerFactory.class);
            this.renderer = context.getBean(FakeInvoiceRenderer.class);
            this.calls = context.getBean(SqsCallCounter.class);
            this.jdbc = context.getBean(JdbcTemplate.class);
        }

        void execute() throws InterruptedException {
            JobQueue queue = queues.newDemoQueue(options.visibilityTimeout());
            WorkerSettings settings = WorkerSettings.defaults();
            if (options.waitTime() != null) {
                settings = settings.withWaitTimeSeconds(options.waitTime());
            }
            List<String> jobIds = new ArrayList<>();
            for (int i = 1; i <= options.jobs(); i++) {
                jobIds.add(String.format("INV-%04d", i));
            }

            System.out.println();
            System.out.println("Scenario: " + options.scenario().name().toLowerCase(Locale.ROOT)
                    + " | jobs: " + options.jobs()
                    + " | workers: " + options.workers()
                    + " | visibility timeout: " + options.visibilityTimeout() + " s");
            System.out.println(options.scenario().description + ".");
            System.out.println("Workers ask for up to " + settings.maxMessages() + " message(s) per receive, and wait up to "
                    + settings.waitTimeSeconds() + " s on an empty queue (WorkerSettings).");
            System.out.println();

            calls.reset();
            startedAt = System.nanoTime();
            if (options.scenario() == Scenario.POLLING) {
                polling(queue, settings, jobIds);
            } else {
                jobs(queue, settings, jobIds);
            }
        }

        private void jobs(JobQueue queue, WorkerSettings settings, List<String> jobIds) throws InterruptedException {
            Set<String> special = new LinkedHashSet<>();
            int messagesSent = 0;
            switch (options.scenario()) {
                case CRASH, BATCH -> special.addAll(every(jobIds, 6));
                case SLOW -> special.addAll(every(jobIds, 10));
                case DUPLICATES -> special.addAll(every(jobIds, 5));
                default -> {
                }
            }
            if (options.scenario() == Scenario.CRASH || options.scenario() == Scenario.BATCH) {
                renderer.crashOnFirstAttempt(special);
                System.out.println("Will crash on their first attempt: " + String.join(", ", special));
            }
            if (options.scenario() == Scenario.SLOW) {
                renderer.slowOnFirstAttempt(special, options.slowMillis());
                System.out.println("Will take " + options.slowMillis() + " ms on their first attempt: " + String.join(", ", special));
            }
            for (String jobId : jobIds) {
                queues.send(queue, jobId);
                messagesSent++;
                if (options.scenario() == Scenario.DUPLICATES && special.contains(jobId)) {
                    queues.send(queue, jobId);
                    messagesSent++;
                }
            }
            if (options.scenario() == Scenario.DUPLICATES) {
                System.out.println("Sent twice: " + String.join(", ", special));
            }
            System.out.println("Sent " + messagesSent + " messages to the queue \"" + queue.name() + "\". Starting the workers.");
            System.out.println();

            List<InvoiceWorker> workers = new ArrayList<>();
            for (int i = 1; i <= options.workers(); i++) {
                workers.add(workerFactory.create("worker-" + i, queue, settings));
            }
            boolean finished;
            long elapsedMillis;
            try (WorkerGroup group = WorkerGroup.start(workers)) {
                finished = waitUntilEveryMessageIsGone(queue);
                elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;
            }

            printHistory();
            QueueStats stats = queues.stats(queue);
            Map<String, Object> runs = jdbc.queryForMap("""
                    select count(distinct job_id) filter (where outcome = 'SENT') as done,
                           count(*) filter (where outcome = 'SENT')              as emails,
                           count(*) filter (where outcome = 'CRASHED')           as crashed,
                           count(*) filter (where outcome = 'SKIPPED_DUPLICATE') as skipped,
                           count(*) filter (where outcome = 'SENT') - count(distinct job_id) filter (where outcome = 'SENT') as extra
                      from job_run
                    """);
            int done = ((Number) runs.get("done")).intValue();
            int emails = ((Number) runs.get("emails")).intValue();
            int extra = ((Number) runs.get("extra")).intValue();
            int twice = jdbc.queryForObject("""
                    select count(*) from (select job_id from job_run where outcome = 'SENT'
                                           group by job_id having count(*) > 1) t
                    """, Integer.class);

            System.out.println();
            System.out.println("Jobs:                       " + jobIds.size() + " (" + messagesSent + " messages sent)");
            System.out.println("Messages received:          " + sum(workers, w -> w.stats().messagesReceived()));
            System.out.println("Messages deleted:           " + sum(workers, w -> w.stats().deleted())
                    + deleteFailures(workers));
            System.out.println("Runs that crashed:          " + runs.get("crashed"));
            System.out.println("Runs skipped (already done):" + " " + runs.get("skipped"));
            System.out.println("Runs that sent an e-mail:   " + emails);
            System.out.println("Jobs done:                  " + done);
            System.out.println("Queue now:                  " + stats.visible() + " visible, " + stats.notVisible()
                    + " in flight, " + stats.delayed() + " delayed");
            System.out.println("SQS calls:                  " + callSummary());
            System.out.println("Time taken:                 " + elapsedMillis + " ms");
            System.out.println();

            int lost = jobIds.size() - done;
            if (!finished) {
                System.out.println("RESULT: STUCK. After " + elapsedMillis / 1000 + " s the queue still holds "
                        + (stats.visible() + stats.notVisible()) + " messages. " + done + " of " + jobIds.size() + " jobs done.");
            } else if (lost > 0) {
                System.out.println("RESULT: LOST. " + jobIds.size() + " jobs sent, " + done + " done, " + lost
                        + " gone from the queue.");
            }
            if (extra > 0) {
                System.out.println("RESULT: DUPLICATE. " + jobIds.size() + " jobs, " + emails + " runs. " + twice
                        + (twice == 1 ? " customer" : " customers") + " got the same invoice more than once.");
            }
            if (finished && lost == 0 && extra == 0) {
                System.out.println("RESULT: OK. " + jobIds.size() + " jobs, " + emails + " runs. Every customer got exactly one e-mail.");
            }
            System.out.println();
        }

        private void polling(JobQueue queue, WorkerSettings settings, List<String> jobIds) throws InterruptedException {
            System.out.println("A producer sends " + jobIds.size() + " jobs, one per second. Every receive the worker makes is counted.");
            System.out.println();
            List<InvoiceWorker> workers = new ArrayList<>();
            for (int i = 1; i <= options.workers(); i++) {
                workers.add(workerFactory.create("worker-" + i, queue, settings));
            }
            try (WorkerGroup group = WorkerGroup.start(workers)) {
                for (String jobId : jobIds) {
                    Thread.sleep(1000);
                    queues.send(queue, jobId);
                    log("producer sent " + jobId);
                }
                long deadline = System.nanoTime() + 30_000_000_000L;
                while (sum(workers, w -> w.stats().sent()) < jobIds.size() && System.nanoTime() < deadline) {
                    Thread.sleep(20);
                }
                long elapsedMillis = (System.nanoTime() - startedAt) / 1_000_000;
                int receives = sum(workers, w -> w.stats().receiveCalls());
                int empty = sum(workers, w -> w.stats().emptyReceives());

                System.out.println();
                System.out.println("Jobs sent:                  " + jobIds.size());
                System.out.println("Jobs done:                  " + sum(workers, w -> w.stats().sent()));
                System.out.println("ReceiveMessage calls:       " + receives);
                System.out.println("  that returned a job:      " + (receives - empty));
                System.out.println("  that came back empty:     " + empty);
                System.out.println("Receive calls per second:   " + String.format(Locale.ROOT, "%.1f", receives * 1000.0 / Math.max(1, elapsedMillis)));
                System.out.println("Time taken:                 " + elapsedMillis + " ms");
                System.out.println();
                if (empty > jobIds.size()) {
                    System.out.println("RESULT: WASTEFUL. " + jobIds.size() + " jobs, " + receives + " receive calls, "
                            + empty + " of them empty. On real SQS every one is a billed request.");
                } else {
                    System.out.println("RESULT: OK. " + jobIds.size() + " jobs, " + receives + " receive calls, " + empty + " empty.");
                }
                System.out.println();
            }
        }

        /** Waits until the queue is empty and no job is running, for half a second in a row. */
        private boolean waitUntilEveryMessageIsGone(JobQueue queue) throws InterruptedException {
            long deadline = System.nanoTime() + Math.max(120, options.visibilityTimeout() * 8L) * 1_000_000_000L;
            int quietChecks = 0;
            while (System.nanoTime() < deadline) {
                boolean quiet = queues.stats(queue).isEmpty()
                        && jdbc.queryForObject("select count(*) from job_run where outcome is null", Integer.class) == 0;
                quietChecks = quiet ? quietChecks + 1 : 0;
                if (quietChecks >= 5) {
                    return true;
                }
                Thread.sleep(100);
            }
            return false;
        }

        /** Prints every run of every job that did not simply run once and succeed. */
        private void printHistory() {
            List<Map<String, Object>> rows = jdbc.queryForList("""
                    select job_id, worker, receive_count, coalesce(outcome, 'RUNNING') as outcome,
                           round(extract(epoch from (started_at - (select min(started_at) from job_run))) * 1000) as started_ms,
                           round(extract(epoch from (coalesce(finished_at, clock_timestamp()) - started_at)) * 1000) as took_ms
                      from job_run
                     where job_id in (select job_id from job_run group by job_id
                                       having count(*) > 1 or bool_or(outcome is distinct from 'SENT'))
                     order by job_id, started_at
                    """);
            System.out.println();
            if (rows.isEmpty()) {
                System.out.println("Every job ran once and sent its e-mail.");
                return;
            }
            System.out.println("Jobs that did not simply run once (from the job_run table):");
            System.out.println("  job       worker    receive count  outcome            started    took");
            for (Map<String, Object> row : rows) {
                System.out.printf(Locale.ROOT, "  %-9s %-9s %13s  %-17s  +%6s ms  %5s ms%n",
                        row.get("job_id"), row.get("worker"), row.get("receive_count"), row.get("outcome"),
                        row.get("started_ms"), row.get("took_ms"));
            }
        }

        private String callSummary() {
            List<String> parts = new ArrayList<>();
            calls.snapshot().forEach((operation, count) -> {
                if (!operation.startsWith("GetQueue")) {
                    String text = operation + " " + count;
                    if (operation.equals("ReceiveMessage")) {
                        text += " (" + calls.emptyReceives() + " empty)";
                    }
                    parts.add(text);
                }
            });
            return String.join(", ", parts);
        }

        private String deleteFailures(List<InvoiceWorker> workers) {
            int failures = sum(workers, w -> w.stats().deleteFailures());
            return failures == 0 ? "" : " (" + failures + " more refused: receipt handle no longer valid)";
        }

        private void log(String message) {
            long millis = (System.nanoTime() - startedAt) / 1_000_000;
            System.out.printf(Locale.ROOT, "  +%5d ms  %s%n", millis, message);
        }
    }

    private static List<String> every(List<String> jobIds, int n) {
        List<String> picked = new ArrayList<>();
        for (int i = n; i <= jobIds.size(); i += n) {
            picked.add(jobIds.get(i - 1));
        }
        return picked;
    }

    private static int sum(List<InvoiceWorker> workers, ToIntFunction<InvoiceWorker> value) {
        return workers.stream().mapToInt(value).sum();
    }

    private static Options parse(String[] args) {
        Scenario scenario = Scenario.CRASH;
        Integer jobs = null;
        Integer workers = null;
        Integer visibilityTimeout = null;
        Integer waitTime = null;
        boolean pause = false;
        boolean verbose = false;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "--help", "-h" -> {
                    return null;
                }
                case "--scenario" -> scenario = scenario(value(args, ++i, arg));
                case "--jobs" -> jobs = number(value(args, ++i, arg), arg, 1, 200);
                case "--workers" -> workers = number(value(args, ++i, arg), arg, 1, 8);
                case "--visibility-timeout" -> visibilityTimeout = number(value(args, ++i, arg), arg, 1, 120);
                case "--wait" -> waitTime = number(value(args, ++i, arg), arg, 0, 20);
                case "--pause" -> pause = true;
                case "--verbose" -> verbose = true;
                default -> throw new IllegalArgumentException("Unknown option: " + arg);
            }
        }
        boolean oneWorker = scenario == Scenario.POLLING || scenario == Scenario.BATCH;
        return new Options(scenario,
                jobs != null ? jobs : scenario == Scenario.POLLING ? 5 : 20,
                workers != null ? workers : oneWorker ? 1 : 3,
                visibilityTimeout != null ? visibilityTimeout : pause ? 15 : 2,
                waitTime,
                pause ? 20_000 : 3_500,
                verbose);
    }

    private static Scenario scenario(String value) {
        try {
            return Scenario.valueOf(value.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("Unknown scenario: " + value + ". Choose one of: " + Scenario.names());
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
        System.out.println("  --scenario <name>         " + Scenario.names() + " (default: crash)");
        System.out.println("      crash       every 6th job crashes half way on its first attempt");
        System.out.println("      slow        every 10th job takes 3.5 s on its first attempt, longer than the visibility timeout");
        System.out.println("      duplicates  every 5th job is sent to the queue twice");
        System.out.println("      polling     5 jobs arrive one per second; counts the receive calls, empty ones included");
        System.out.println("      batch       one worker, 20 jobs, every 6th crashes; counts receive and delete calls");
        System.out.println("  --jobs <n>                how many jobs to send (default: 20, polling: 5)");
        System.out.println("  --workers <n>             how many workers poll the queue (default: 3, polling and batch: 1)");
        System.out.println("  --visibility-timeout <s>  the queue's visibility timeout in seconds (default: 2)");
        System.out.println("  --wait <s>                WaitTimeSeconds for every receive, 0 to 20 (default: WorkerSettings.defaults())");
        System.out.println("  --pause                   visibility timeout 15 s and slow jobs 20 s: time to run ./inspect");
        System.out.println("  --verbose                 log every receive and delete");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  ./demo");
        System.out.println("  ./demo --scenario slow --visibility-timeout 10");
        System.out.println("  ./demo --scenario polling --wait 20");
    }

    private Demo() {
    }
}
