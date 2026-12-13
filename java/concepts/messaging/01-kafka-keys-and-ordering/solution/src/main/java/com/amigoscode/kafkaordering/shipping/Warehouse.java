package com.amigoscode.kafkaordering.shipping;

import com.amigoscode.kafkaordering.order.OrderEvent;

/**
 * The slow part of handling an event: reserving stock, booking a courier, printing a label.
 * The partition is passed in only so that a test can slow down one partition on purpose.
 */
public interface Warehouse {

    void handle(OrderEvent event, int partition);
}
