package com.amigoscode.realdb.check.probe;

import java.sql.Connection;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.TestExecutionListener;

/**
 * A Spring TestExecutionListener, registered in META-INF/spring.factories, so Spring runs it for every
 * Spring test, yours included. It does nothing unless a check, ./demo or ./inspect is running your
 * suite. Then it records which context each test class used and which database that context talks
 * to, and it can put a bug back in ({@link Mutant}) or move the id sequences on.
 */
public class SuiteProbe implements TestExecutionListener, Ordered {

    static final String CHECK_PACKAGE = "com.amigoscode.realdb.check";

    private static volatile boolean shiftIds;
    private static final AtomicLong H2_RESTART = new AtomicLong(1_000_000);

    static boolean isYourTest(Class<?> testClass) {
        return !testClass.getName().startsWith(CHECK_PACKAGE + ".");
    }

    static void shiftIds(boolean on) {
        shiftIds = on;
    }

    @Override
    public int getOrder() {
        return Ordered.HIGHEST_PRECEDENCE;
    }

    @Override
    public void prepareTestInstance(TestContext testContext) {
        Class<?> testClass = testContext.getTestClass();
        if (!isYourTest(testClass) || !StudentSuite.isRunning()) {
            return;
        }
        long started = System.nanoTime();
        ApplicationContext context = testContext.getApplicationContext();
        long loadMillis = (System.nanoTime() - started) / 1_000_000;
        Recording.DatabaseInfo database;
        if (Recording.isActive()) {
            database = Recording.seen(testClass, kind(testClass), context, loadMillis).database;
        } else {
            database = Recording.describeOnce(context);
        }
        Mutant.prepareDatabase(context.getBeanProvider(DataSource.class).getIfUnique(), database);
    }

    @Override
    public void beforeTestExecution(TestContext testContext) {
        if (!shiftIds || !isYourTest(testContext.getTestClass())) {
            return;
        }
        DataSource dataSource = testContext.getApplicationContext().getBeanProvider(DataSource.class).getIfUnique();
        if (dataSource == null) {
            return;
        }
        try (Connection connection = dataSource.getConnection(); Statement statement = connection.createStatement()) {
            connection.setAutoCommit(true);
            String product = connection.getMetaData().getDatabaseProductName();
            for (String table : new String[] {"book", "subscriber"}) {
                try {
                    if (product.equalsIgnoreCase("PostgreSQL")) {
                        statement.execute("select setval(pg_get_serial_sequence('" + table + "', 'id'), "
                                + "nextval(pg_get_serial_sequence('" + table + "', 'id')) + 1000)");
                    } else {
                        statement.execute("alter table " + table + " alter column id restart with " + H2_RESTART.addAndGet(1000));
                    }
                } catch (Exception e) {
                    // No such table in this context: nothing to move on.
                }
            }
        } catch (Exception e) {
            // The database is not reachable: the test will say so itself.
        }
    }

    static String kind(Class<?> testClass) {
        MergedAnnotations annotations = MergedAnnotations.from(testClass, MergedAnnotations.SearchStrategy.TYPE_HIERARCHY);
        if (annotations.isPresent(DataJpaTest.class)) {
            return "@DataJpaTest";
        }
        if (annotations.isPresent(JdbcTest.class)) {
            return "@JdbcTest";
        }
        if (annotations.isPresent(SpringBootTest.class)) {
            return "@SpringBootTest";
        }
        return "Spring test";
    }
}
