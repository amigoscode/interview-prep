package com.amigoscode.errors.order;

import java.math.BigDecimal;

/** The answer to GET /api/orders/average-total. */
public record AverageTotal(OrderStatus status, int orders, BigDecimal averageTotal) {
}
