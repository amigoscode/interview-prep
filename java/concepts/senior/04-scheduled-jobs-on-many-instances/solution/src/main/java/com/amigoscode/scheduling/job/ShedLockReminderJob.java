package com.amigoscode.scheduling.job;

import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 2. Only the instance that gets the ShedLock lock runs the job. The others return straight away.
 *
 * <ul>
 *   <li>lockAtMostFor = 50m: if the instance holding the lock dies, the lock expires after 50 minutes,
 *       before the next hourly tick. It must be longer than the job ever takes (Task 4 shows what
 *       happens when it is not), and shorter than the gap between ticks.</li>
 *   <li>lockAtLeastFor = 5m: the lock is kept for at least 5 minutes, even when the job finishes in a
 *       second. Ticks on different instances are a few seconds apart (clocks are never exactly in sync),
 *       and a late tick must not find the lock free and run the job again.</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "shedlock")
public class ShedLockReminderJob implements ReminderJob {

    private final DueReminders reminders;

    public ShedLockReminderJob(DueReminders reminders) {
        this.reminders = reminders;
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}", zone = "${app.reminders.zone}")
    @SchedulerLock(name = "invoice-reminders", lockAtMostFor = "50m", lockAtLeastFor = "5m")
    public void run() {
        reminders.sendAll();
    }
}
