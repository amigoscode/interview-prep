package com.amigoscode.outbox.naive;

import com.amigoscode.outbox.order.Order;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.order.Orders;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The first obvious fix: send the event only after the transaction has committed, so an order that
 * rolls back never sends anything. The sending happens in AfterCommitSender.
 * Do not fix this one. ./demo --scenario after-commit uses it.
 */
@Service
public class AfterCommitOrderService {

    private final Orders orders;
    private final ApplicationEventPublisher events;

    public AfterCommitOrderService(Orders orders, ApplicationEventPublisher events) {
        this.orders = orders;
        this.events = events;
    }

    @Transactional
    public void placeOrder(Order order) {
        orders.insert(order);
        // Not sent yet: Spring holds the event until the transaction has committed.
        events.publishEvent(OrderEvent.placed(order.id()));
        orders.reserveStock(order.sku(), order.quantity());
    }
}
