package com.amigoscode.scheduling.job;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 2. Only the instance that gets the ShedLock lock should run the job. The others should return
 * straight away.
 *
 * <p>THE BUG IS HERE: nothing takes a lock yet, so this is the same job as NoLockReminderJob.
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "shedlock")
public class ShedLockReminderJob implements ReminderJob {

    private final DueReminders reminders;

    public ShedLockReminderJob(DueReminders reminders) {
        this.reminders = reminders;
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}")
    public void run() {
        reminders.sendAll();
    }
}
