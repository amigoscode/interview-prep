package com.foodtakeway.order.service;

import com.foodtakeway.order.domain.Order;

/** The slow part of processing (invoicing, notifications, stock...). A seam so tests need not wait. */
public interface OrderFulfilment {

    void fulfil(Order order);
}
