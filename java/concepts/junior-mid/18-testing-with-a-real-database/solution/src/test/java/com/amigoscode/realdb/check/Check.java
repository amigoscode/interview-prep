package com.amigoscode.realdb.check;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;

import com.amigoscode.realdb.check.probe.StudentSuite;
import java.io.OutputStream;
import java.io.PrintStream;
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
 * Runs the acceptance checks that belong to one task and prints one line per criterion.
 * ./check 2 checks task 2, ./check checks everything. On Windows: .\check 2
 * (./mvnw verify runs the same checks the usual Maven way.)
 *
 * <p>Two kinds of check live in this package. "Production: ..." runs the code in src/main against the
 * checks' own Postgres. "Your suite: ..." runs YOUR tests (everything under src/test/java outside this
 * package) through the JUnit launcher, sometimes with a bug put back in, and looks at what they did.
 */
public final class Check {

    /** Tasks that have checks. Task 8 is an inspection task with nothing to run: you answer questions. */
    private static final Map<String, String> TASKS = new LinkedHashMap<>();

    static {
        TASKS.put("baseline", "Baseline: your test suite is green (passes from the start, must end green)");
        TASKS.put("1", "Task 1: See it break: H2 and Postgres disagree");
        TASKS.put("2", "Task 2: Run the repository tests on Postgres, fix what they find");
        TASKS.put("3", "Task 3: Inspect what @DataJpaTest does with your database");
        TASKS.put("4", "Task 4: Replace the fake where it hides the SQL");
        TASKS.put("5", "Task 5: One container, one context per kind of test");
        TASKS.put("6", "Task 6: Tests that own their data");
        TASKS.put("7", "Task 7: Order you can rely on");
    }

    /** The terminal. While the checks run, System.out goes nowhere: Spring and Hibernate print too much. */
    private static final PrintStream OUT = System.out;

    public static void main(String[] args) {
        if (args.length > 1 || (args.length == 1 && !args[0].matches("[1-8]"))) {
            OUT.println("Usage: ./check [task]     task is a number from 1 to 8. No number checks everything.");
            System.exit(2);
        }
        if (args.length == 1 && !TASKS.containsKey(args[0])) {
            OUT.println();
            OUT.println("Task " + args[0] + " is an inspection task. There is no code to write and no test to pass:");
            OUT.println("follow its steps in INTERVIEW_TASKS.md and answer the questions.");
            OUT.println();
            return;
        }

        boolean allGreen = true;
        PrintStream nowhere = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(nowhere);
        System.setErr(nowhere);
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
            OUT.println();
            OUT.println(task.getValue());
            Results results = new Results();
            launcher.execute(request, results);
            OUT.println("  " + results.passed + " of " + results.total + " pass");
            allGreen &= results.passed == results.total && results.total > 0;
        }
        OUT.println();
        OUT.flush();
        StudentSuite.shutDown();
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
                    OUT.println("  [FAIL] " + test.getDisplayName() + " could not start");
                    result.getThrowable().ifPresent(Results::printReason);
                }
                return;
            }
            total++;
            if (ok) {
                passed++;
                OUT.println("  [PASS] " + test.getDisplayName());
            } else {
                OUT.println("  [FAIL] " + test.getDisplayName());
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
                    .forEach(line -> OUT.println("           " + line));
        }
    }

    private Check() {
    }
}
