package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.Order;
import org.springframework.stereotype.Component;

@Component
class LongRunningOrderFulfilment implements OrderFulfilment {

    @Override
    public void fulfil(Order order) {
        order.longRunningOrderProcess();
    }
}
