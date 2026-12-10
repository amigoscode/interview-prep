package com.foodtakeway.order.events;

import com.foodtakeway.order.domain.Order;

import java.math.BigDecimal;
import java.time.Instant;

public record OrderProcessedEvent(String orderId, BigDecimal finalAmount, Instant occurredAt) {

    static OrderProcessedEvent from(Order order) {
        return new OrderProcessedEvent(order.getOrderId(), order.getAmount(), Instant.now());
    }
}
