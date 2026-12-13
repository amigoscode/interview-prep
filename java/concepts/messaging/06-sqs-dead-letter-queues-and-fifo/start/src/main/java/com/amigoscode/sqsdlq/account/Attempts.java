package com.amigoscode.sqsdlq.account;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Writes the event_attempt table: one row every time a worker starts on a message. Every write commits
 * at once in its own transaction, so ./inspect can see a worker that is busy, and a failure does not
 * roll its row back.
 */
@Component
public class Attempts {

    private final JdbcTemplate jdbc;
    private final TransactionTemplate ownTransaction;

    public Attempts(JdbcTemplate jdbc, PlatformTransactionManager transactions) {
        this.jdbc = jdbc;
        this.ownTransaction = new TransactionTemplate(transactions);
        this.ownTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Records that a worker has started on a message, and returns the attempt's id. */
    public long started(Delivery delivery) {
        Long id = ownTransaction.execute(status -> jdbc.queryForObject(
                "insert into event_attempt (message_id, label, worker, receive_count) values (?, ?, ?, ?) returning id",
                Long.class, delivery.messageId(), EventJson.label(delivery.body()), delivery.worker(), delivery.receiveCount()));
        return id == null ? -1 : id;
    }

    /** Records how the attempt ended. {@code event} is null when the body could not be read. */
    public void finished(long attemptId, AccountEvent event, Outcome outcome, String error) {
        ownTransaction.executeWithoutResult(status -> jdbc.update("""
                update event_attempt
                   set finished_at = clock_timestamp(), outcome = ?, error = ?,
                       account_id = ?, event_type = ?
                 where id = ?
                """, outcome.name(), error,
                event == null ? null : event.accountId(),
                event == null ? null : event.type().name(),
                attemptId));
    }
}
