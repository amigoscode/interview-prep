package com.foodtakeway.order.persistence;

import com.foodtakeway.order.domain.Order;
import org.springframework.data.mongodb.repository.MongoRepository;

public interface OrderRepository extends MongoRepository<Order, String> {
}
