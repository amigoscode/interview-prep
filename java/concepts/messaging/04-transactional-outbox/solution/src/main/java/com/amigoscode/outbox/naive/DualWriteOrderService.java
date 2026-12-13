package com.amigoscode.outbox.naive;

import com.amigoscode.outbox.order.Order;
import com.amigoscode.outbox.order.OrderEvent;
import com.amigoscode.outbox.order.Orders;
import java.util.UUID;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The original code, kept so you can always compare: a dual write. It writes to Postgres and to
 * Kafka, two systems, and nothing makes the two writes succeed or fail together.
 * Do not fix this one. ./demo --scenario lost and --scenario ghost use it.
 */
@Service
public class DualWriteOrderService {

    private final Orders orders;
    private final KafkaTemplate<String, String> kafka;

    public DualWriteOrderService(Orders orders, KafkaTemplate<String, String> kafka) {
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
}
