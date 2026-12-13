package com.amigoscode.observability.orders;

import java.math.BigDecimal;

/** What POST /api/orders answers with when the order went through. */
public record Order(long orderId, String status, BigDecimal total, String paymentId) {
}
