package com.amigoscode.errors.support;

import com.amigoscode.errors.order.Order;
import com.amigoscode.errors.order.OrderRepository;
import com.amigoscode.errors.order.OrderStatus;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * A hand-written stand-in for the database, so the unit tests need no Spring and no Postgres.
 * Like the real table, it refuses a second order with the same reference, and it does it the way
 * Spring Data does: with a DataIntegrityViolationException whose message is full of SQL.
 */
public final class InMemoryOrders implements OrderRepository {

    private final Map<Long, Order> rows = new TreeMap<>();
    private long nextId = 1;

    @Override
    public List<Order> findAllByOrderById() {
        return new ArrayList<>(rows.values());
    }

    @Override
    public List<Order> findByStatusOrderById(OrderStatus status) {
        return rows.values().stream().filter(order -> order.getStatus() == status).toList();
    }

    @Override
    public Optional<Order> findById(Long id) {
        return Optional.ofNullable(rows.get(id));
    }

    @Override
    public Order save(Order order) {
        boolean taken = rows.values().stream()
                .anyMatch(other -> other != order && Objects.equals(other.getReference(), order.getReference()));
        if (taken) {
            throw new DataIntegrityViolationException("could not execute statement [ERROR: duplicate key value violates"
                    + " unique constraint \"orders_reference_key\"] [insert into orders (city,customer,postcode,reference,"
                    + "status,street,total) values (?,?,?,?,?,?,?)]");
        }
        if (order.getId() == null) {
            order.setId(nextId++);
        }
        rows.put(order.getId(), order);
        return order;
    }

    public int size() {
        return rows.size();
    }
}
