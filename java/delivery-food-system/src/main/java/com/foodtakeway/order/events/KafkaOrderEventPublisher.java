package com.foodtakeway.order.events;

import com.foodtakeway.order.domain.Order;
import com.foodtakeway.order.service.OrderEventPublisher;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;

/**
 * Sends order events as JSON, keyed by order id so every event of one order lands on the same
 * partition, in order. The send is asynchronous: the HTTP request does not wait for Kafka.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class KafkaOrderEventPublisher implements OrderEventPublisher {

    private final KafkaTemplate<String, Object> kafkaTemplate;

    @Override
    public void orderPlaced(Order order) {
        send(OrderTopics.ORDER_PLACED, order.getOrderId(), OrderPlacedEvent.from(order));
    }

    @Override
    public void orderProcessed(Order order) {
        send(OrderTopics.ORDER_PROCESSED, order.getOrderId(), OrderProcessedEvent.from(order));
    }

    private void send(String topic, String orderId, Object event) {
        kafkaTemplate.send(topic, orderId, event).whenComplete((result, failure) -> {
            if (failure != null) {
                log.error("Could not publish {} for order {}", event.getClass().getSimpleName(), orderId, failure);
            } else {
                log.info("Event dispatched: {} -> {}", event.getClass().getSimpleName(), orderId);
            }
        });
    }
}
