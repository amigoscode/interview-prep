package com.amigoscode.errors.order;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class OrderService {

    private final OrderRepository orders;

    public OrderService(OrderRepository orders) {
        this.orders = orders;
    }

    public List<Order> list(OrderStatus status) {
        return status == null ? orders.findAllByOrderById() : orders.findByStatusOrderById(status);
    }

    // TODO Task 2: what does orElseThrow() throw when there is no order 999? What should the client get?
    public Order get(long id) {
        return orders.findById(id).orElseThrow();
    }

    // TODO Task 5: reference is unique in the database. What does save() throw for a second PO-1001,
    // and what does the client see?
    public Order create(OrderRequest request) {
        Address address = request.address();
        Order order = new Order(request.reference(), request.customer(), address.street(), address.city(), address.postcode());
        for (OrderLine line : request.lines()) {
            order.addLine(line.product(), line.quantity());
        }
        return orders.save(order);
    }

    public Order cancel(long id) {
        Order order = get(id);
        order.cancel();
        return orders.save(order);
    }

    /**
     * The average total of the orders with this status, for the reporting screen.
     * It has a bug, left in on purpose: with no orders of that status it divides 0 by 0. That makes
     * GET /api/orders/average-total?status=CANCELLED a real server error, every time.
     */
    @Transactional(readOnly = true)
    public AverageTotal averageTotal(OrderStatus status) {
        List<Order> matching = orders.findByStatusOrderById(status);
        BigDecimal sum = matching.stream().map(Order::getTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal average = sum.divide(BigDecimal.valueOf(matching.size()), 2, RoundingMode.HALF_UP);
        return new AverageTotal(status, matching.size(), average);
    }
}
