package com.amigoscode.kafkaretries.order;

import java.util.concurrent.CompletableFuture;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

/** The order service's producer. The order id is the key, so every event of one order stays on one partition. */
@Component
public class OrderEventPublisher {

    private final KafkaTemplate<String, Object> kafka;

    public OrderEventPublisher(KafkaTemplate<String, Object> kafka) {
        this.kafka = kafka;
    }

    public CompletableFuture<SendResult<String, Object>> publish(OrderEvent event) {
        return kafka.send(OrderTopics.ORDERS, event.orderId(), event);
    }

    /**
     * Sends bytes that are not an order event, with an order id as key: what a producer does after
     * someone changed its format and forgot the consumers. Used by the demo and the tests.
     */
    public CompletableFuture<SendResult<String, Object>> publishRaw(String key, byte[] value) {
        return kafka.send(OrderTopics.ORDERS, key, value);
    }
}
