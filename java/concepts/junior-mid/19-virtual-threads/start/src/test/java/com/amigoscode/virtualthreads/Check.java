package com.amigoscode.virtualthreads;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;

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

/**
 * Runs the tests that belong to one task and prints one line per acceptance criterion.
 * ./check 2 checks task 2, ./check checks everything. On Windows: .\check 2
 * (./mvnw verify runs the same tests the usual Maven way.)
 */
public final class Check {

    /**
     * Tasks that have tests. Task 6 is an inspection task: you answer questions, no code. Tasks 1, 3
     * and 8 are inspection tasks too, and their tests pass from the start: they document what you see.
     */
    private static final Map<String, String> TASKS = new LinkedHashMap<>();

    static {
        TASKS.put("baseline", "Baseline: the HTTP contract (passes from the start, must stay green)");
        TASKS.put("1", "Task 1: See the thread-per-request ceiling");
        TASKS.put("2", "Task 2: Turn on virtual threads");
        TASKS.put("3", "Task 3: Inspect virtual threads: carriers, mount and unmount");
        TASKS.put("4", "Task 4: Fix the new bottleneck: the connection pool");
        TASKS.put("5", "Task 5: Limit the airline calls with a Semaphore, not a thread pool");
        TASKS.put("7", "Task 7: Fix the ThreadLocal cache");
        TASKS.put("8", "Task 8: Inspect pinning on Java 25");
    }

    public static void main(String[] args) {
        if (args.length > 1 || (args.length == 1 && !args[0].matches("[1-8]"))) {
            System.out.println("Usage: ./check [task]     task is a number from 1 to 8. No number checks everything.");
            System.exit(2);
        }
        if (args.length == 1 && !TASKS.containsKey(args[0])) {
            System.out.println();
            System.out.println("Task " + args[0] + " is an inspection task. There is no code to write and no test to pass:");
            System.out.println("follow its steps in INTERVIEW_TASKS.md and answer the questions.");
            System.out.println();
            return;
        }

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
