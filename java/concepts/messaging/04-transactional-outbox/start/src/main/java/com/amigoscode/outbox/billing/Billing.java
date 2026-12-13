package com.amigoscode.outbox.billing;

import com.amigoscode.outbox.order.OrderEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Billing: an invoice for every placed order, cancelled when the order is cancelled. */
@Service
public class Billing {

    private final JdbcTemplate jdbc;

    public Billing(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void handle(String eventId, OrderEvent event) {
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
