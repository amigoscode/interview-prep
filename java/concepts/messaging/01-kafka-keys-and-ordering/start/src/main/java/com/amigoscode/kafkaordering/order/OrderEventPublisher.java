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
     *
     * <p>TODO Task 2: the events of one order must reach the shipping service in the order they
     * were published. As shipped, this is the same as publishWithoutKey.
     */
    public CompletableFuture<SendResult<String, String>> publish(OrderEvent event) {
        return kafka.send(OrderTopic.NAME, event.toValue());
    }

    /**
     * The original code: no key. Do not fix this one, it stays broken so you can always compare.
     * ./demo --scenario no-key uses it.
     */
    public CompletableFuture<SendResult<String, String>> publishWithoutKey(OrderEvent event) {
        return kafka.send(OrderTopic.NAME, event.toValue());
    }
}
