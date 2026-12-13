package com.amigoscode.scheduling.job;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 1. The job as it was written for one instance. Stays as it is for ever, so you can compare.
 *
 * <p>Spring runs a {@code @Scheduled} method on every instance that has the bean. Nothing in Spring knows
 * or cares that there are three of them.
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "no-lock")
public class NoLockReminderJob implements ReminderJob {

    private final DueReminders reminders;

    public NoLockReminderJob(DueReminders reminders) {
        this.reminders = reminders;
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}", zone = "${app.reminders.zone}")
    public void run() {
        reminders.sendAll();
    }
}
