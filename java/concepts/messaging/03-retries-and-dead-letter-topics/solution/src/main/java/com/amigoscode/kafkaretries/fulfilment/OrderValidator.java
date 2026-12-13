package com.amigoscode.kafkaretries.fulfilment;

import com.amigoscode.kafkaretries.order.EventType;
import com.amigoscode.kafkaretries.order.OrderEvent;
import org.springframework.stereotype.Component;

/** The business rules an order must meet before the warehouse reserves stock for it. */
@Component
public class OrderValidator {

    public void validate(OrderEvent event) {
        if (event.type() != EventType.PLACED) {
            return;
        }
        if (event.quantity() < 1) {
            throw new InvalidOrderException(event.orderId() + ": quantity must be at least 1, was " + event.quantity());
        }
        if (!event.sku().startsWith("SKU-")) {
            throw new InvalidOrderException(event.orderId() + ": unknown SKU " + event.sku());
        }
    }
}
