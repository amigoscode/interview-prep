package com.amigoscode.scheduling.job;

/**
 * The hourly reminder job. Each instance has exactly one, picked by app.reminders.strategy. Each
 * implementation puts {@code @Scheduled} on {@link #run()}, so Spring calls it on every tick of the cron,
 * on every instance.
 *
 * <p>./demo and the tests call {@link #run()} themselves, at the moment the cron would, instead of waiting
 * for the real clock to reach 09:00 (see deploy/Instance.java).
 */
public interface ReminderJob {

    void run();
}
