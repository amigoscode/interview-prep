package com.amigoscode.scheduling.job;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 3. A session-level Postgres advisory lock, taken the obvious way. Stays broken for ever, so you
 * can compare.
 *
 * <p>It looks right, and on a quiet day it works. The catch: a session-level advisory lock belongs to the
 * database connection that took it, not to this method. JdbcClient borrows a connection from the pool for
 * one statement and hands it straight back, so from the first line on the lock sits on an idle connection
 * in the pool. If the pool closes that connection (maxLifetime, idleTimeout, a network blip), Postgres
 * releases the lock while the job is still running. And the unlock at the end may run on a different
 * connection, which does not own the lock, so it returns false and the lock stays where it was.
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "advisory-session")
public class SessionAdvisoryLockReminderJob implements ReminderJob {

    private final JdbcClient jdbc;
    private final DueReminders reminders;
    private final String instance;
    private final JobListener listener;

    public SessionAdvisoryLockReminderJob(JdbcClient jdbc, DueReminders reminders,
                                          @Value("${app.instance}") String instance,
                                          ObjectProvider<JobListener> listener) {
        this.jdbc = jdbc;
        this.reminders = reminders;
        this.instance = instance;
        this.listener = listener.getIfAvailable(() -> JobListener.NONE);
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}", zone = "${app.reminders.zone}")
    public void run() {
        boolean locked = jdbc.sql("select pg_try_advisory_lock(:key)")
                .param("key", AdvisoryLockReminderJob.LOCK_KEY)
                .query(Boolean.class)
                .single();
        if (!locked) {
            return;
        }
        try {
            reminders.sendAll();
        } finally {
            boolean released = jdbc.sql("select pg_advisory_unlock(:key)")
                    .param("key", AdvisoryLockReminderJob.LOCK_KEY)
                    .query(Boolean.class)
                    .single();
            listener.lockReleased(instance, released);
        }
    }
}
