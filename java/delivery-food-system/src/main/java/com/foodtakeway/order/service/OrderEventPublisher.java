package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.Order;

/** Where order events go. The service depends on this, not on Kafka. */
public interface OrderEventPublisher {

    void orderPlaced(Order order);

    void orderProcessed(Order order);
}
