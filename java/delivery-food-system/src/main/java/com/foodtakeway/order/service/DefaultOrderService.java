package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.Order;
import com.foodtakeway.order.domain.OrderNotFoundException;
import com.foodtakeway.order.persistence.OrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

@Slf4j
@Service
@RequiredArgsConstructor
class DefaultOrderService implements OrderService {

    private final OrderRepository repository;
    private final OrderEventPublisher eventPublisher;

    @Override
    public Order placeOrder(BigDecimal amount, String userEmail) {
        Order order = repository.save(Order.place(userEmail, amount));
        log.info("Order placed: {} amount: {}", order.getOrderId(), order.getAmount());
        eventPublisher.orderPlaced(order);
        return order;
    }

    @Override
    public Order getOrder(String orderId) {
        return repository.findById(orderId).orElseThrow(() -> new OrderNotFoundException(orderId));
    }
}
