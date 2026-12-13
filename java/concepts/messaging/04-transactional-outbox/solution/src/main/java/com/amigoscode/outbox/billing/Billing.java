package com.amigoscode.outbox.billing;

import com.amigoscode.outbox.order.OrderEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Billing: an invoice for every placed order, cancelled when the order is cancelled.
 *
 * <p>Kafka and the outbox relay both deliver at least once, so the same event can arrive twice.
 * Billing remembers every event id it has handled, in the same transaction as the invoice, and
 * skips an event it has seen before.
 */
@Service
public class Billing {

    private final JdbcTemplate jdbc;

    public Billing(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void handle(String eventId, OrderEvent event) {
        if (eventId == null) {
            throw new IllegalArgumentException("No " + OrderEvent.EVENT_ID + " header on " + event.toValue());
        }
        // One statement records the event id, or counts a duplicate if it is already there.
        // A concurrent duplicate waits here until the first one commits or rolls back.
        Integer duplicates = jdbc.queryForObject("""
                insert into processed_event (event_id, order_id, type) values (?::uuid, ?, ?)
                on conflict (event_id) do update set duplicates = processed_event.duplicates + 1
                returning duplicates
                """, Integer.class, eventId, event.orderId(), event.type().label());
        if (duplicates != null && duplicates > 0) {
            return;
        }
        apply(event);
    }

    private void apply(OrderEvent event) {
        switch (event.type()) {
            case PLACED -> jdbc.update("insert into invoice (order_id) values (?)", event.orderId());
            case CANCELLED -> jdbc.update("update invoice set status = 'CANCELLED' where order_id = ? and status = 'OPEN'",
                    event.orderId());
        }
    }
}
