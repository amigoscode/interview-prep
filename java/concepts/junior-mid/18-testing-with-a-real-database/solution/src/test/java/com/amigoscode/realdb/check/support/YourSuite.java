package com.amigoscode.realdb.check.support;

import static org.assertj.core.api.Assertions.fail;

import com.amigoscode.realdb.check.probe.Recording;
import com.amigoscode.realdb.check.probe.StudentSuite;
import com.amigoscode.realdb.check.probe.StudentSuite.Run;
import com.amigoscode.realdb.check.probe.StudentSuite.TestResult;
import com.amigoscode.realdb.check.probe.StudentSuite.Variant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/** The questions the checks ask about YOUR test suite, with failure messages that say what to do. */
public final class YourSuite {

    private YourSuite() {
    }

    /**
     * Passes if at least one test that is green on the current code turns red with the bug put back.
     * That is what "your tests catch the bug" means. A test only counts if it is also green when the
     * suite runs a second time without the bug: then the bug, and nothing else, turned it red.
     */
    public static void catches(Variant bug, String hint) {
        Run asIs = StudentSuite.run(Variant.AS_IS);
        Run again = StudentSuite.run(Variant.AGAIN);
        Run withBug = StudentSuite.run(bug);
        List<String> caughtBy = new ArrayList<>();
        List<String> unstable = new ArrayList<>();
        for (TestResult test : asIs.tests()) {
            boolean greenAgain = again.find(test.name()).map(TestResult::passed).orElse(false);
            if (test.passed() && !greenAgain) {
                unstable.add(test.name() + ": " + again.find(test.name()).map(TestResult::failure).orElse("did not run"));
            } else if (test.passed() && withBug.find(test.name()).map(result -> !result.passed()).orElse(false)) {
                caughtBy.add(test.name());
            }
        }
        if (caughtBy.isEmpty()) {
            fail("Your suite ran " + bug.description() + ", and no test that passes now failed."
                    + "\nSo it would not catch this bug. " + hint
                    + (unstable.isEmpty() ? "" : "\nThese tests do not count: they fail when the suite runs a second time,"
                            + " even without the bug:\n" + String.join("\n", unstable)));
        }
    }

    /** Which database each of your Spring test classes talked to, as "Class: database". */
    public static String databases() {
        Map<Class<?>, Recording.ContextInfo> classes = Recording.classes();
        if (classes.isEmpty()) {
            return "(none of your test classes started Spring)";
        }
        return classes.entrySet().stream()
                .map(entry -> entry.getKey().getSimpleName() + ": " + entry.getValue().database.describe())
                .collect(Collectors.joining("\n"));
    }

    public static Recording.DatabaseInfo databaseOf(String simpleClassName) {
        StudentSuite.run(Variant.AS_IS);
        return Recording.classes().entrySet().stream()
                .filter(entry -> entry.getKey().getSimpleName().equals(simpleClassName))
                .map(entry -> entry.getValue().database)
                .findFirst()
                .orElseGet(() -> fail(simpleClassName + " did not start a Spring context, or does not exist."
                        + "\nIt should be a @DataJpaTest in src/test/java/com/amigoscode/realdb/."));
    }

    /** Tests that passed in the normal run and failed in the other one. */
    public static List<String> brokenBy(Map<String, TestResult> other) {
        List<String> broken = new ArrayList<>();
        for (TestResult test : StudentSuite.run(Variant.AS_IS).tests()) {
            TestResult result = other.get(test.name());
            if (test.passed() && result != null && !result.passed()) {
                broken.add(test.name() + ": " + result.failure());
            }
        }
        return broken;
    }

    public static Map<String, TestResult> byName(Run run) {
        return run.tests().stream().collect(Collectors.toMap(TestResult::name, test -> test, (a, b) -> a));
    }
}
