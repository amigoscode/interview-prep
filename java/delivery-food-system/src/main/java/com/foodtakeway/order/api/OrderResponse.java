package com.foodtakeway.order.api;

import com.foodtakeway.order.domain.Order;
import com.foodtakeway.order.domain.OrderStatus;

import java.math.BigDecimal;

/** What the API returns for an order. Kept apart from Order so the stored shape can change freely. */
public record OrderResponse(String orderId, String userEmail, BigDecimal amount, OrderStatus status) {

    static OrderResponse from(Order order) {
        return new OrderResponse(order.getOrderId(), order.getUserEmail(), order.getAmount(), order.getStatus());
    }
}
