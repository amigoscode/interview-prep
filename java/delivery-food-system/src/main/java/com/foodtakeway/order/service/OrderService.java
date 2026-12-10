package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.Order;
import com.foodtakeway.order.domain.OrderNotFoundException;

import java.math.BigDecimal;

public interface OrderService {

    /** Saves the order as PLACED and returns at once. Processing happens later, in the background. */
    Order placeOrder(BigDecimal amount, String userEmail);

    /** @throws OrderNotFoundException if there is no order with this id */
    Order getOrder(String orderId);
}
