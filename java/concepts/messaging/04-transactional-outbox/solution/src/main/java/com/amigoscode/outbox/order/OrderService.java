package com.amigoscode.outbox.order;

import com.amigoscode.outbox.outbox.Outbox;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order service. Placing an order saves it, tells billing (with an OrderPlaced event) and takes
 * the quantity out of stock. Cancelling it tells billing too.
 *
 * <p>The events go into the outbox table, in the same transaction as the order: either the order
 * and its event are both saved, or neither is. The relay publishes them to Kafka afterwards.
 */
@Service
public class OrderService {

    private final Orders orders;
    private final Outbox outbox;

    public OrderService(Orders orders, Outbox outbox) {
        this.orders = orders;
        this.outbox = outbox;
    }

    @Transactional
    public void placeOrder(Order order) {
        orders.insert(order);
        outbox.add(OrderEvent.placed(order.id()));
        orders.reserveStock(order.sku(), order.quantity());
    }

    @Transactional
    public void cancelOrder(String orderId) {
        if (orders.cancel(orderId)) {
            outbox.add(OrderEvent.cancelled(orderId));
        }
    }
}
