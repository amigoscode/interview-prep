package com.amigoscode.outbox.order;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** The orders and stock tables. Plain SQL, so you can see every statement. */
@Repository
public class Orders {

    private final JdbcTemplate jdbc;

    public Orders(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(Order order) {
        jdbc.update("insert into orders (id, sku, quantity) values (?, ?, ?)", order.id(), order.sku(), order.quantity());
    }

    /**
     * Takes the quantity out of stock. When there is not enough, the check constraint
     * {@code available >= 0} fails, Spring throws a DataIntegrityViolationException, and the
     * transaction this runs in rolls back.
     */
    public void reserveStock(String sku, int quantity) {
        jdbc.update("update stock set available = available - ? where sku = ?", quantity, sku);
    }

    /** Returns false if there is no such order, or it is already cancelled. */
    public boolean cancel(String orderId) {
        return jdbc.update("update orders set status = 'CANCELLED' where id = ? and status = 'PLACED'", orderId) == 1;
    }
}
