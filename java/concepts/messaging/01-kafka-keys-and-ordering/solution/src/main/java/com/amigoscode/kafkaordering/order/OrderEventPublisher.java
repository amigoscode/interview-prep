package com.amigoscode.kafkaordering.order;

import java.util.concurrent.CompletableFuture;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.support.SendResult;
import org.springframework.stereotype.Component;

/** The order service's side: it publishes what happened to each order to the orders topic. */
@Component
public class OrderEventPublisher {

    private final KafkaTemplate<String, String> kafka;

    public OrderEventPublisher(KafkaTemplate<String, String> kafka) {
        this.kafka = kafka;
    }

    /**
     * Publishes one event. The SendResult says which partition it went to and at which offset.
     * The order id is the key: every event of one order goes to the same partition, and Kafka keeps
     * the events of one partition in the order they were written.
     */
    public CompletableFuture<SendResult<String, String>> publish(OrderEvent event) {
        return kafka.send(OrderTopic.NAME, event.orderId(), event.toValue());
    }

    /**
     * The original code, kept so you can always compare: no key. Do not fix this one.
     * ./demo --scenario no-key uses it.
     */
    public CompletableFuture<SendResult<String, String>> publishWithoutKey(OrderEvent event) {
        return kafka.send(OrderTopic.NAME, event.toValue());
    }
}
