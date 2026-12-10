package com.foodtakeway.order.events;

import com.foodtakeway.order.domain.Order;

import java.math.BigDecimal;
import java.time.Instant;

public record OrderPlacedEvent(String orderId, BigDecimal amount, Instant occurredAt) {

    static OrderPlacedEvent from(Order order) {
        return new OrderPlacedEvent(order.getOrderId(), order.getAmount(), Instant.now());
    }
}
