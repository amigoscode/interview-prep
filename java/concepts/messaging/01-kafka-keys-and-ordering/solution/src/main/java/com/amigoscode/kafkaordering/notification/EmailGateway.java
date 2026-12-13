package com.amigoscode.kafkaordering.notification;

import com.amigoscode.kafkaordering.order.OrderEvent;

/** Sends an email. Slow, like every call to another system. */
public interface EmailGateway {

    void send(OrderEvent event, String subject);
}
