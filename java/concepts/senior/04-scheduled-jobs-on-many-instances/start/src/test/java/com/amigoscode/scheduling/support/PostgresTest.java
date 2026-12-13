package com.amigoscode.scheduling.support;

import com.amigoscode.scheduling.deploy.Cluster;
import com.amigoscode.scheduling.deploy.Db;
import com.amigoscode.scheduling.deploy.Report;
import com.amigoscode.scheduling.queue.QueueListener;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.TimeZone;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Base class for every check. One real Postgres, started by Testcontainers (Docker must be running) and
 * shared by every test class. Locks, SKIP LOCKED and pg_locks are what Postgres does, so none of this can
 * be tested without one.
 *
 * <p>There is no Spring context here. A check starts the instances it needs as a {@link Cluster}, the same
 * way ./demo does: real Spring Boot apps, sharing one frozen clock and one gate.
 */
public abstract class PostgresTest {

    static {
        // Like most servers and containers, the instances run in UTC, whatever the machine running the
        // checks is set to. Only the job's own settings say London.
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneOffset.UTC));
    }

    private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

    static {
        POSTGRES.start();
    }

    protected static final Db DB = new Db(POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword());
    protected static final Report REPORT = new Report(DB);

    /** Monday 6 July 2026. London is on summer time: 09:00 London is 08:00 UTC. */
    protected static final LocalDate MONDAY = LocalDate.of(2026, 7, 6);
    protected static final LocalDate SUNDAY = MONDAY.minusDays(1);

    private Cluster cluster;

    @BeforeEach
    void emptyDatabase() throws SQLException {
        DB.reset();
    }

    @AfterEach
    void stopInstances() {
        if (cluster != null) {
            cluster.close();
            cluster = null;
        }
    }

    /** Starts the instances. The clock says Monday 06:00 in London: well before the first tick. */
    protected Cluster start(int instances, String strategy, Map<String, String> properties) {
        return start(instances, strategy, properties, null);
    }

    protected Cluster start(int instances, String strategy, Map<String, String> properties, QueueListener queueListener) {
        return startAt(instances, strategy, properties, queueListener, MONDAY.atTime(6, 0));
    }

    protected Cluster startAt(int instances, String strategy, Map<String, String> properties,
                              QueueListener queueListener, LocalDateTime londonTime) {
        stopInstances();
        cluster = Cluster.start(DB, instances, strategy, properties, londonTime, queueListener);
        return cluster;
    }

    /** {@code count} customers, each with one unpaid invoice that fell due on {@code dueDate}. */
    protected static void overdueInvoices(int count, LocalDate dueDate) throws SQLException {
        DB.addInvoices(count, dueDate);
    }
}
