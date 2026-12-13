package com.amigoscode.realdb.check.probe;

import static org.junit.platform.engine.discovery.DiscoverySelectors.selectPackage;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectUniqueId;

import java.io.OutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.ClassOrdererContext;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.MethodOrdererContext;
import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * Runs YOUR test suite: every test class under src/test/java/com/amigoscode/realdb, except the
 * checks themselves in check/. Each way of running it happens at most once per JVM and is remembered,
 * so ./check runs the suite a handful of times, not once per check.
 */
public final class StudentSuite {

    /** The ways the checks run your suite. */
    public enum Variant {
        AS_IS("as it is, classes and methods from A to Z"),
        AGAIN("as it is, a second time in the same JVM"),
        REVERSED("classes and methods from Z to A"),
        SHIFTED_IDS("with every id sequence moved on by 1000 just before each test"),
        TOP_RATED_BUG("with the start/ version of findTopRated put back"),
        MISSING_MIGRATION_BUG("with V2__allow_audiobooks.sql taken out of the database"),
        ON_CONFLICT_BUG("with the start/ version of subscribe put back"),
        SHELF_ORDER_BUG("with the start/ version of findByShelf put back");

        private final String description;

        Variant(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }
    }

    /** The outcome of one of your tests. */
    public record TestResult(String uniqueId, String className, String methodName, String displayName,
                             boolean passed, String failure) {

        public String simpleClassName() {
            return className.substring(className.lastIndexOf('.') + 1);
        }

        public String name() {
            return simpleClassName() + (methodName == null ? "" : "." + methodName);
        }
    }

    /** All your tests, as one run reported them. */
    public record Run(List<TestResult> tests, long millis) {

        public boolean allPassed() {
            return !tests.isEmpty() && tests.stream().allMatch(TestResult::passed);
        }

        public List<TestResult> failed() {
            return tests.stream().filter(test -> !test.passed()).toList();
        }

        public Optional<TestResult> find(String name) {
            return tests.stream().filter(test -> test.name().equals(name)).findFirst();
        }

        public long passedCount() {
            return tests.stream().filter(TestResult::passed).count();
        }
    }

    private static final String ROOT_PACKAGE = "com.amigoscode.realdb";
    private static final Map<Variant, Run> RUNS = new EnumMap<>(Variant.class);
    private static Map<String, TestResult> alone;
    private static volatile boolean running;

    private StudentSuite() {
    }

    /** Your suite, run one way. The first call of all is always AS_IS, and that is the run the probe records. */
    public static synchronized Run run(Variant variant) {
        if (!RUNS.containsKey(Variant.AS_IS)) {
            Recording.start();
            try {
                RUNS.put(Variant.AS_IS, execute(List.of(selectPackage(ROOT_PACKAGE)), false));
            } finally {
                Recording.stop();
            }
        }
        if (!RUNS.containsKey(variant)) {
            RUNS.put(variant, runVariant(variant));
        }
        return RUNS.get(variant);
    }

    /**
     * Call just before System.exit. Closes the Spring contexts your tests left in Spring's cache, with
     * the output switched off: otherwise they close in a shutdown hook, and Hibernate prints its
     * DROP TABLE statements after the last line of the report.
     */
    public static void shutDown() {
        System.out.flush();
        PrintStream nowhere = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(nowhere);
        System.setErr(nowhere);
        Recording.closeAll();
    }

    static boolean isRunning() {
        return running;
    }

    /** Every test that passed in the AS_IS run, run again on its own, one at a time. */
    public static synchronized Map<String, TestResult> eachAlone() {
        if (alone == null) {
            alone = new LinkedHashMap<>();
            for (TestResult test : run(Variant.AS_IS).tests()) {
                if (test.passed() && test.methodName() != null) {
                    Run single = execute(List.of(selectUniqueId(test.uniqueId())), false);
                    single.tests().stream().findFirst().ifPresent(result -> alone.put(test.name(), result));
                }
            }
        }
        return Collections.unmodifiableMap(alone);
    }

    private static Run runVariant(Variant variant) {
        List<DiscoverySelector> everything = List.of(selectPackage(ROOT_PACKAGE));
        switch (variant) {
            case AGAIN -> {
                return execute(everything, false);
            }
            case REVERSED -> {
                return execute(everything, true);
            }
            case SHIFTED_IDS -> {
                SuiteProbe.shiftIds(true);
                try {
                    return execute(everything, false);
                } finally {
                    SuiteProbe.shiftIds(false);
                }
            }
            default -> {
                Mutant.activate(switch (variant) {
                    case TOP_RATED_BUG -> Mutant.TOP_RATED;
                    case MISSING_MIGRATION_BUG -> Mutant.MISSING_MIGRATION;
                    case ON_CONFLICT_BUG -> Mutant.ON_CONFLICT;
                    case SHELF_ORDER_BUG -> Mutant.SHELF_ORDER;
                    default -> throw new IllegalArgumentException(variant.name());
                });
                try {
                    return execute(everything, false);
                } finally {
                    Mutant.deactivate();
                }
            }
        }
    }

    private static Run execute(List<DiscoverySelector> selectors, boolean reversed) {
        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectors)
                .filters(ClassNameFilter.includeClassNamePatterns(".*"),
                        ClassNameFilter.excludeClassNamePatterns(SuiteProbe.CHECK_PACKAGE.replace(".", "\\.") + "\\..*"))
                .configurationParameter("junit.jupiter.testclass.order.default",
                        reversed ? ZToAClasses.class.getName() : ClassOrderer.ClassName.class.getName())
                .configurationParameter("junit.jupiter.testmethod.order.default",
                        reversed ? ZToAMethods.class.getName() : MethodOrderer.MethodName.class.getName())
                .build();
        Collector collector = new Collector();
        long started = System.nanoTime();
        Launcher launcher = LauncherFactory.create();
        // Your tests may print (Hibernate's SQL, Spring's banner). The checks print their own summary.
        PrintStream out = System.out;
        PrintStream err = System.err;
        PrintStream nowhere = new PrintStream(OutputStream.nullOutputStream());
        System.setOut(nowhere);
        System.setErr(nowhere);
        running = true;
        try {
            launcher.execute(request, collector);
        } finally {
            running = false;
            System.setOut(out);
            System.setErr(err);
        }
        return new Run(List.copyOf(collector.results), (System.nanoTime() - started) / 1_000_000);
    }

    private static final class Collector implements TestExecutionListener {

        private final List<TestResult> results = new ArrayList<>();

        @Override
        public void executionFinished(TestIdentifier test, TestExecutionResult result) {
            boolean passed = result.getStatus() == TestExecutionResult.Status.SUCCESSFUL;
            String failure = result.getThrowable().map(StudentSuite::reason).orElse(null);
            if (test.isTest()) {
                if (test.getSource().orElse(null) instanceof MethodSource method) {
                    results.add(new TestResult(test.getUniqueId(), method.getClassName(), method.getMethodName(),
                            test.getDisplayName(), passed, failure));
                }
            } else if (!passed && test.getSource().orElse(null) instanceof ClassSource source) {
                // The class itself failed, for example its container or its Spring context did not start.
                results.add(new TestResult(test.getUniqueId(), source.getClassName(), null,
                        test.getDisplayName() + " could not start", false, failure));
            }
        }
    }

    /** For an assertion, its message. Otherwise the deepest cause with a message: usually the database's own words. */
    static String reason(Throwable throwable) {
        String message = throwable.getMessage();
        if (!(throwable instanceof AssertionError)) {
            for (Throwable cause = throwable; cause != null; cause = cause.getCause() == cause ? null : cause.getCause()) {
                if (cause.getMessage() != null && !cause.getMessage().isBlank()) {
                    message = cause.getMessage();
                }
            }
        }
        if (message == null) {
            return throwable.getClass().getSimpleName();
        }
        return String.join(" ", message.strip().lines().map(String::strip).filter(line -> !line.isEmpty()).limit(4).toList());
    }

    /** Classes from Z to A. */
    public static final class ZToAClasses implements ClassOrderer {

        @Override
        public void orderClasses(ClassOrdererContext context) {
            context.getClassDescriptors().sort((a, b) -> b.getTestClass().getName().compareTo(a.getTestClass().getName()));
        }
    }

    /** Methods from Z to A. A class with its own @TestMethodOrder keeps its own order. */
    public static final class ZToAMethods implements MethodOrderer {

        @Override
        public void orderMethods(MethodOrdererContext context) {
            context.getMethodDescriptors().sort((a, b) -> b.getMethod().getName().compareTo(a.getMethod().getName()));
        }
    }
}
