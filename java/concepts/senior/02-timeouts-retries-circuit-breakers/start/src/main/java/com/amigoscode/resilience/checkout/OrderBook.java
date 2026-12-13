package com.amigoscode.resilience.checkout;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.stereotype.Component;

/** Every order this instance confirmed. In memory: the database is not what this project is about. */
@Component
public class OrderBook {

    private final AtomicLong ids = new AtomicLong();
    private final List<Order> orders = Collections.synchronizedList(new ArrayList<>());

    public Order paid(String sku, long amountCents, String paymentId) {
        Order order = new Order(ids.incrementAndGet(), sku, amountCents, "PAID", paymentId);
        orders.add(order);
        return order;
    }

    public List<Order> all() {
        synchronized (orders) {
            return List.copyOf(orders);
        }
    }

    public void clear() {
        orders.clear();
    }
}
