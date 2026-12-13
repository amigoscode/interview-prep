package com.amigoscode.kafkaretries.email;

import com.amigoscode.kafkaretries.order.OrderEvent;

/** Sends the customer an email about their order. */
public interface EmailGateway {

    /** @throws EmailTimeoutException when the mail provider does not answer in time */
    void send(OrderEvent event);
}
