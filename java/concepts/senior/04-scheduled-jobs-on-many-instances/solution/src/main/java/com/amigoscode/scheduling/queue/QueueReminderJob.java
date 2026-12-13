package com.amigoscode.scheduling.queue;

import com.amigoscode.scheduling.job.ReminderJob;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Task 5. No lock, no leader: every instance runs this on every tick, and they share the work. Each one
 * makes sure every overdue invoice has a task, then claims and completes tasks until none are left.
 */
@Component
@ConditionalOnProperty(name = "app.reminders.strategy", havingValue = "queue")
public class QueueReminderJob implements ReminderJob {

    private final ReminderQueue queue;
    private final Clock clock;
    private final ZoneId zone;
    private final int batchSize;

    public QueueReminderJob(ReminderQueue queue, Clock clock,
                            @Value("${app.reminders.zone}") ZoneId zone,
                            @Value("${app.queue.batch-size}") int batchSize) {
        this.queue = queue;
        this.clock = clock;
        this.zone = zone;
        this.batchSize = batchSize;
    }

    @Override
    @Scheduled(cron = "${app.reminders.cron}", zone = "${app.reminders.zone}")
    public void run() {
        queue.enqueueOverdue(LocalDate.now(clock.withZone(zone)));
        List<ClaimedTask> claimed;
        while (!(claimed = queue.claim(batchSize)).isEmpty()) {
            for (ClaimedTask task : claimed) {
                queue.complete(task);
            }
        }
    }
}
