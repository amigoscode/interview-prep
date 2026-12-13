package com.amigoscode.observability;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.LoggerContext;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.slf4j.LoggerFactory;

/**
 * Runs the tests that belong to one task and prints one line per acceptance criterion.
 * ./check 2 checks task 2, ./check checks everything. On Windows: .\check 2
 * (./mvnw verify runs the same tests the usual Maven way.)
 */
public final class Check {

    /** Tasks that have tests. Task 7 is an inspection task with nothing to run: you answer questions. */
    private static final Map<String, String> TASKS = new LinkedHashMap<>();

    static {
        TASKS.put("baseline", "Baseline: the order API works (passes from the start, must stay green)");
        TASKS.put("1", "Task 1: See it break");
        TASKS.put("2", "Task 2: Give every request an id");
        TASKS.put("3", "Task 3: Keep the id across threads");
        TASKS.put("4", "Task 4: Follow the request into the payment service");
        TASKS.put("5", "Task 5: Log lines a machine can read");
        TASKS.put("6", "Task 6: Count failures without exploding the metrics");
    }

    public static void main(String[] args) {
        if (args.length > 1 || (args.length == 1 && !args[0].matches("[1-7]"))) {
            System.out.println("Usage: ./check [task]     task is a number from 1 to 7. No number checks everything.");
            System.exit(2);
        }
        if (args.length == 1 && !TASKS.containsKey(args[0])) {
            System.out.println();
            System.out.println("Task " + args[0] + " is an inspection task. There is no code to write and no test to pass:");
            System.out.println("follow its steps in INTERVIEW_TASKS.md and answer the questions.");
            System.out.println();
            return;
        }
        quietUntilSpringBootTakesOver();

        boolean allGreen = true;
        Launcher launcher = LauncherFactory.create();
        for (Map.Entry<String, String> task : TASKS.entrySet()) {
            if (args.length == 1 && !task.getKey().equals(args[0])) {
                continue;
            }
            String tag = task.getKey().equals("baseline") ? "baseline" : "task" + task.getKey();
            LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                    .selectors(selectPackage(Check.class.getPackageName()))
                    .filters(ClassNameFilter.includeClassNamePatterns(".*"), TagFilter.includeTags(tag))
                    .build();
            System.out.println();
            System.out.println(task.getValue());
            Results results = new Results();
            launcher.execute(request, results);
            System.out.println("  " + results.passed + " of " + results.total + " pass");
            allGreen &= results.passed == results.total && results.total > 0;
        }
        System.out.println();
        System.exit(allGreen ? 0 : 1);
    }

    /**
     * This project has no logback-test.xml on purpose: the tests check the application's real log
     * configuration (the pattern in Task 2, JSON in Task 5), which Boot only applies when there is
     * no logback-test.xml. Until the first Spring context starts, Logback's own default prints
     * everything at DEBUG; this keeps that quiet. The tests silence the console after that with
     * logging.threshold.console=off.
     */
    private static void quietUntilSpringBootTakesOver() {
        if (LoggerFactory.getILoggerFactory() instanceof LoggerContext logback) {
            logback.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME).setLevel(Level.WARN);
        }
    }

    private static final class Results implements TestExecutionListener {

        private int total;
        private int passed;

        @Override
        public void executionFinished(TestIdentifier test, TestExecutionResult result) {
            boolean ok = result.getStatus() == TestExecutionResult.Status.SUCCESSFUL;
            if (!test.isTest()) {
                // A container that fails (for example the Spring context cannot start) takes its tests with it.
                if (!ok) {
                    total++;
                    System.out.println("  [FAIL] " + test.getDisplayName() + " could not start");
                    result.getThrowable().ifPresent(Results::printReason);
                }
                return;
            }
            total++;
            if (ok) {
                passed++;
                System.out.println("  [PASS] " + test.getDisplayName());
            } else {
                System.out.println("  [FAIL] " + test.getDisplayName());
                result.getThrowable().ifPresent(Results::printReason);
            }
        }

        private static void printReason(Throwable throwable) {
            Throwable root = throwable;
            while (root.getCause() != null && root.getCause() != root && root.getMessage() == null) {
                root = root.getCause();
            }
            String message = root.getMessage() == null ? root.getClass().getSimpleName() : root.getMessage();
            message.strip().lines()
                    .map(String::strip)
                    .filter(line -> !line.isEmpty())
                    .limit(6)
                    .forEach(line -> System.out.println("           " + line));
        }
    }

    private Check() {
    }
}
