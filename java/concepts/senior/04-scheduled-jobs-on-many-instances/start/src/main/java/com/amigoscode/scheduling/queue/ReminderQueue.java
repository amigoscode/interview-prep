package com.amigoscode.scheduling.queue;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Task 5. The reminder_task table as a work queue that every instance takes work from at the same time.
 * No instance is in charge. Each one claims a few tasks, does them, and comes back for more.
 */
@Repository
public class ReminderQueue {

    private final JdbcClient jdbc;
    private final Clock clock;
    private final String instance;
    private final Duration lease;
    private final QueueListener listener;

    public ReminderQueue(JdbcClient jdbc, Clock clock,
                         @Value("${app.instance}") String instance,
                         @Value("${app.queue.lease}") Duration lease,
                         ObjectProvider<QueueListener> listener) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.instance = instance;
        this.lease = lease;
        this.listener = listener.getIfAvailable(() -> QueueListener.NONE);
    }

    /**
     * One task per overdue, unpaid invoice. Every instance runs this on every tick, and that is fine:
     * the unique invoice_id and ON CONFLICT DO NOTHING make a second insert of the same invoice a no-op.
     * Returns how many tasks this call added.
     */
    public int enqueueOverdue(LocalDate today) {
        return jdbc.sql("""
                        insert into reminder_task (invoice_id)
                        select id from invoice
                         where due_date < :today
                           and paid_at is null
                         order by id
                        on conflict (invoice_id) do nothing
                        """)
                .param("today", today)
                .update();
    }

    /**
     * Claims up to {@code batchSize} tasks for this instance and returns them. Empty means nothing is left.
     *
     * <p>THE BUG IS HERE, twice. Three instances that claim at the same moment all pick the same READY
     * rows. And a task claimed by an instance that then crashed stays CLAIMED for ever.
     */
    @Transactional
    public List<ClaimedTask> claim(int batchSize) {
        Instant now = clock.instant();
        List<Long> ids = jdbc.sql("""
                        select id
                          from reminder_task
                         where state = 'READY'
                         order by id
                         limit :batchSize
                        """)
                .param("batchSize", batchSize)
                .query(Long.class)
                .list();
        listener.selected(instance, ids.size());
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        update reminder_task t
                           set state = 'CLAIMED',
                               claimed_by = :instance,
                               claimed_at = :now,
                               attempts = t.attempts + 1
                          from invoice i
                         where i.id = t.invoice_id
                           and t.id in (:ids)
                        returning t.id, t.invoice_id, i.customer_id, t.attempts
                        """)
                .param("instance", instance)
                .param("now", utc(now))
                .param("ids", ids)
                .query(ClaimedTask.class)
                .list();
    }

    /**
     * Sends the reminder for a claimed task and marks it DONE. Should return false, and send nothing, when
     * this instance no longer owns the task.
     *
     * <p>THE BUG IS HERE: it never checks. An instance that lost the task to someone else still sends.
     */
    @Transactional
    public boolean complete(ClaimedTask task) {
        jdbc.sql("update reminder_task set state = 'DONE' where id = :id")
                .param("id", task.id())
                .update();
        jdbc.sql("""
                        insert into email_outbox (invoice_id, customer_id, sent_by, created_at)
                        values (:invoiceId, :customerId, :sentBy, :now)
                        """)
                .param("invoiceId", task.invoiceId())
                .param("customerId", task.customerId())
                .param("sentBy", instance)
                .param("now", utc(clock.instant()))
                .update();
        return true;
    }

    private static OffsetDateTime utc(Instant instant) {
        return instant.atOffset(ZoneOffset.UTC);
    }
}
