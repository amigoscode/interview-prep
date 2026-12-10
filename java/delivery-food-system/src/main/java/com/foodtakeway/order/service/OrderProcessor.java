package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.DiscountPolicy;
import com.foodtakeway.order.domain.Order;
import com.foodtakeway.order.domain.OrderNotFoundException;
import com.foodtakeway.order.persistence.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Processes one placed order: discount, the long-running work, then PROCESSED.
 * Called from the Kafka listener, so it may see the same order twice (at-least-once delivery):
 * an order that is already processed is skipped, so the discount is never applied twice.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class OrderProcessor {

    private final OrderRepository repository;
    private final DiscountPolicy discountPolicy;
    private final OrderFulfilment fulfilment;
    private final OrderEventPublisher eventPublisher;

    public void process(String orderId) {
        Order order = repository.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
        if (order.isProcessed()) {
            log.warn("Order {} is already processed, skipping the duplicate", orderId);
            return;
        }
        order.applyDiscount(discountPolicy);
        fulfilment.fulfil(order);
        order.markProcessed();
        // @Version on Order: if two consumers raced on the same order, the second save fails
        // and the retry sees PROCESSED and skips.
        Order saved = repository.save(order);
        log.info("Order processed: {} final amount: {}", saved.getOrderId(), saved.getAmount());
        eventPublisher.orderProcessed(saved);
    }
}
