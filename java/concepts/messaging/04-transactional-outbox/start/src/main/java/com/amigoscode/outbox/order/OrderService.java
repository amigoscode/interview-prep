package com.amigoscode.outbox.order;

import java.util.UUID;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The order service. Placing an order saves it, tells billing (with an OrderPlaced event) and takes
 * the quantity out of stock. Cancelling it tells billing too.
 */
@Service
public class OrderService {

    private final Orders orders;
    private final KafkaTemplate<String, String> kafka;

    public OrderService(Orders orders, KafkaTemplate<String, String> kafka) {
        this.orders = orders;
        this.kafka = kafka;
    }

    @Transactional
    public void placeOrder(Order order) {
        orders.insert(order);
        // Tell billing. KafkaTemplate.send returns at once; the record goes out in the background.
        kafka.send(OrderEvent.placed(order.id()).toRecord(UUID.randomUUID().toString()));
        orders.reserveStock(order.sku(), order.quantity());
    }

    @Transactional
    public void cancelOrder(String orderId) {
        if (orders.cancel(orderId)) {
            kafka.send(OrderEvent.cancelled(orderId).toRecord(UUID.randomUUID().toString()));
        }
    }
}
