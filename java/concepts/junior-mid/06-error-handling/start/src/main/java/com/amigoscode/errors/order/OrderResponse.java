package com.amigoscode.errors.order;

import java.math.BigDecimal;
import java.util.List;

/** What a client sees of an order. */
public record OrderResponse(
        long id,
        String reference,
        String customer,
        Address address,
        List<OrderLine> lines,
        BigDecimal total,
        OrderStatus status) {

    public static OrderResponse from(Order order) {
        return new OrderResponse(
                order.getId(),
                order.getReference(),
                order.getCustomer(),
                new Address(order.getStreet(), order.getCity(), order.getPostcode()),
                order.getLines().stream().map(line -> new OrderLine(line.getProduct(), line.getQuantity())).toList(),
                order.getTotal(),
                order.getStatus());
    }
}
