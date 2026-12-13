package com.amigoscode.scheduling.job;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 3. Only the instance that gets the Postgres advisory lock runs the job.
 *
 * <p>THE BUG IS HERE: this is the same code as SessionAdvisoryLockReminderJob. A session-level lock taken
 * through JdbcClient lives on whatever pooled connection ran the statement, and that connection goes back
 * to the pool straight away. Make the lock belong to this run, and to nothing else.
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "advisory")
public class AdvisoryLockReminderJob implements ReminderJob {

    /** Any number works, as long as every instance uses the same one for this job. */
    public static final long LOCK_KEY = 7001;

    private final JdbcClient jdbc;
    private final DueReminders reminders;
    private final String instance;
    private final JobListener listener;

    public AdvisoryLockReminderJob(JdbcClient jdbc, DueReminders reminders,
                                   @Value("${app.instance}") String instance,
                                   ObjectProvider<JobListener> listener) {
        this.jdbc = jdbc;
        this.reminders = reminders;
        this.instance = instance;
        this.listener = listener.getIfAvailable(() -> JobListener.NONE);
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}")
    public void run() {
        boolean locked = jdbc.sql("select pg_try_advisory_lock(:key)")
                .param("key", LOCK_KEY)
                .query(Boolean.class)
                .single();
        if (!locked) {
            return;
        }
        try {
            reminders.sendAll();
        } finally {
            boolean released = jdbc.sql("select pg_advisory_unlock(:key)")
                    .param("key", LOCK_KEY)
                    .query(Boolean.class)
                    .single();
            listener.lockReleased(instance, released);
        }
    }
}
