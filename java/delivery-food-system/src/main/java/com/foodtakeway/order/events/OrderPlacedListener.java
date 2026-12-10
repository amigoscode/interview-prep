package com.foodtakeway.order.events;

import com.foodtakeway.order.service.OrderProcessor;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Slf4j
@Component
@RequiredArgsConstructor
class OrderPlacedListener {

    private final OrderProcessor orderProcessor;

    @KafkaListener(topics = OrderTopics.ORDER_PLACED, groupId = "order-processor")
    void onOrderPlaced(OrderPlacedEvent event) {
        log.info("Processing order {}", event.orderId());
        orderProcessor.process(event.orderId());
    }
}
