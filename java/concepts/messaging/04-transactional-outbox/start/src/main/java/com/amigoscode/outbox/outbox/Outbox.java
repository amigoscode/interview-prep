package com.amigoscode.outbox.outbox;

import com.amigoscode.outbox.order.OrderEvent;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Writes events to the outbox table. The relay publishes them later. */
@Repository
public class Outbox {

    private final JdbcTemplate jdbc;

    public Outbox(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Adds one event to the outbox and returns the event id it gave it. The event id is created
     * here, once, and travels with the event for ever: the relay sends it in a header, and consumers
     * use it to recognise a duplicate.
     *
     * <p>MANDATORY: Spring throws if no transaction is running. An outbox row written in a
     * transaction of its own is just another dual write.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID add(OrderEvent event) {
        UUID eventId = UUID.randomUUID();
        jdbc.update("insert into outbox (event_id, aggregate_id, type, payload) values (?, ?, ?, ?)",
                eventId, event.orderId(), event.type().label(), event.toValue());
        return eventId;
    }
}
