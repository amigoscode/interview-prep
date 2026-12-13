package com.amigoscode.outbox.outbox;

import com.amigoscode.outbox.fault.CrashSwitch;
import com.amigoscode.outbox.order.OrderEvent;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Publishes the outbox to Kafka. Each call to {@link #publishBatch()} takes up to batch-size unsent
 * rows, publishes them, waits until Kafka has every one of them, and marks them as sent.
 *
 * <p>Delivery is at least once: if the relay dies after Kafka has the records and before the rows
 * are marked, the next poll publishes them again. Consumers dedupe on the event id header.
 */
public class OutboxRelay {

    /**
     * The batch, claimed in one statement:
     * <ul>
     * <li>FOR UPDATE locks the rows until this transaction ends, and SKIP LOCKED makes a second
     * relay skip rows that are locked instead of waiting for them: it takes the next rows.</li>
     * <li>NOT EXISTS keeps the order per order id: a row is only taken when no earlier row of the
     * same order is still unsent, so a later event can never overtake an earlier one that another
     * relay is still publishing.</li>
     * </ul>
     */
    static final String CLAIM = """
            select o.id, o.event_id, o.aggregate_id, o.type, o.payload
            from outbox o
            where o.sent_at is null
              and not exists (select 1
                              from outbox earlier
                              where earlier.aggregate_id = o.aggregate_id
                                and earlier.id < o.id
                                and earlier.sent_at is null)
            order by o.id
            limit ?
            for update skip locked
            """;

    private static final RowMapper<OutboxMessage> ROW = (rs, n) -> new OutboxMessage(rs.getLong("id"),
            rs.getObject("event_id", java.util.UUID.class), rs.getString("aggregate_id"), rs.getString("type"), rs.getString("payload"));

    private final String name;
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final KafkaTemplate<String, String> kafka;
    private final CrashSwitch crashes;
    private final RelayHooks hooks;
    private final int batchSize;

    OutboxRelay(String name, JdbcTemplate jdbc, TransactionTemplate tx, KafkaTemplate<String, String> kafka,
                CrashSwitch crashes, RelayHooks hooks, int batchSize) {
        this.name = name;
        this.jdbc = jdbc;
        this.tx = tx;
        this.kafka = kafka;
        this.crashes = crashes;
        this.hooks = hooks;
        this.batchSize = batchSize;
    }

    public String name() {
        return name;
    }

    /**
     * Claims, publishes and marks one batch in one short transaction, and returns how many rows it
     * published. If anything fails, the transaction rolls back: the rows stay unsent, their locks
     * are released, and the next poll (of this relay or another) takes them again.
     */
    public int publishBatch() {
        Integer published = tx.execute(status -> {
            List<OutboxMessage> batch = jdbc.query(CLAIM, ROW, batchSize);
            if (batch.isEmpty()) {
                return 0;
            }
            hooks.claimed(name, batch);
            publish(batch);
            crashes.check(CrashSwitch.Point.AFTER_PUBLISH_BEFORE_MARK);
            jdbc.batchUpdate("update outbox set sent_at = now(), sent_by = ? where id = ?", batch, batch.size(),
                    (statement, row) -> {
                        statement.setString(1, name);
                        statement.setLong(2, row.id());
                    });
            return batch.size();
        });
        return published == null ? 0 : published;
    }

    /** Sends every row, then waits until Kafka has confirmed every one (acks=all). */
    private void publish(List<OutboxMessage> batch) {
        List<CompletableFuture<SendResult<String, String>>> sends = new ArrayList<>();
        for (OutboxMessage row : batch) {
            // The event id of the row, given when the row was written. A row published twice is
            // published twice with the same id, and that is how consumers recognise the copy.
            sends.add(kafka.send(OrderEvent.parse(row.payload()).toRecord(row.eventId().toString())));
        }
        try {
            CompletableFuture.allOf(sends.toArray(CompletableFuture[]::new)).join();
        } catch (CompletionException e) {
            throw new IllegalStateException(name + " could not publish its batch: " + e.getCause().getMessage(), e.getCause());
        }
    }
}
