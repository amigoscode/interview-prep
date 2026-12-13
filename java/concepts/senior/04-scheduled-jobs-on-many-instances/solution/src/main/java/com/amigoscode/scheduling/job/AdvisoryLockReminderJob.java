package com.amigoscode.scheduling.job;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import javax.sql.DataSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 3. Only the instance that gets the Postgres advisory lock runs the job.
 *
 * <p>The lock is a transaction-level advisory lock, taken on one connection that this method holds for the
 * whole run. Postgres releases it when that transaction ends: at the commit below, or when the connection
 * dies because the instance crashed. Nothing else can release it, and the pool cannot hand the connection
 * to anyone else or close it while it is in use.
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "advisory")
public class AdvisoryLockReminderJob implements ReminderJob {

    /** Any number works, as long as every instance uses the same one for this job. */
    public static final long LOCK_KEY = 7001;

    private final DataSource dataSource;
    private final DueReminders reminders;
    private final String instance;
    private final JobListener listener;

    public AdvisoryLockReminderJob(DataSource dataSource, DueReminders reminders,
                                   @Value("${app.instance}") String instance,
                                   ObjectProvider<JobListener> listener) {
        this.dataSource = dataSource;
        this.reminders = reminders;
        this.instance = instance;
        this.listener = listener.getIfAvailable(() -> JobListener.NONE);
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}", zone = "${app.reminders.zone}")
    public void run() {
        try (Connection lockConnection = dataSource.getConnection()) {
            lockConnection.setAutoCommit(false);
            if (!tryTransactionLock(lockConnection)) {
                lockConnection.commit();
                return;
            }
            try {
                // The work runs on other connections from the pool and commits as it goes.
                // lockConnection just sits there, inside its transaction, holding the lock.
                reminders.sendAll();
            } finally {
                lockConnection.commit(); // ends the transaction, and that releases the lock
                listener.lockReleased(instance, true);
            }
        } catch (SQLException e) {
            throw new IllegalStateException("could not take the advisory lock", e);
        }
    }

    private static boolean tryTransactionLock(Connection connection) throws SQLException {
        try (PreparedStatement statement = connection.prepareStatement("select pg_try_advisory_xact_lock(?)")) {
            statement.setLong(1, LOCK_KEY);
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getBoolean(1);
            }
        }
    }
}
