package com.amigoscode.pool.checkout;

import com.amigoscode.pool.cart.CartNotFoundException;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * The SQL of a checkout. Each method is one or two quick statements. Whether they share a
 * transaction, and how long that transaction stays open, is decided by the caller. Nothing to
 * change here.
 */
@Repository
public class OrderBook {

    private final JdbcTemplate jdbc;

    public OrderBook(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** What the cart costs, in cents. */
    public long cartTotal(long cartId) {
        Long total = jdbc.queryForObject("""
                select sum(ci.quantity * p.price_cents)
                  from cart_item ci
                  join product p on p.id = ci.product_id
                 where ci.cart_id = ?
                """, Long.class, cartId);
        if (total == null) {
            throw new CartNotFoundException(cartId);
        }
        return total;
    }

    /**
     * Takes the cart's items out of stock, or throws if any of them is short. One conditional UPDATE
     * per product, always in product id order, so two checkouts never lock the same rows in opposite
     * order (which Postgres would end with a deadlock).
     */
    public void reserveStock(long cartId) {
        List<long[]> items = jdbc.query("select product_id, quantity from cart_item where cart_id = ? order by product_id",
                (row, n) -> new long[] {row.getLong(1), row.getLong(2)}, cartId);
        for (long[] item : items) {
            int reserved = jdbc.update("update product set stock = stock - ? where id = ? and stock >= ?", item[1], item[0], item[1]);
            if (reserved == 0) {
                throw new OutOfStockException(cartId);
            }
        }
    }

    public long createPending(long cartId, long totalCents, UUID idempotencyKey) {
        return jdbc.queryForObject("""
                insert into orders (cart_id, total_cents, status, idempotency_key)
                values (?, ?, 'PAYMENT_PENDING', ?)
                returning id
                """, Long.class, cartId, totalCents, idempotencyKey);
    }

    public long insertPaid(long cartId, long totalCents, UUID idempotencyKey, String paymentId) {
        return jdbc.queryForObject("""
                insert into orders (cart_id, total_cents, status, idempotency_key, payment_id)
                values (?, ?, 'PAID', ?, ?)
                returning id
                """, Long.class, cartId, totalCents, idempotencyKey, paymentId);
    }

    public void markPaid(long orderId, String paymentId) {
        jdbc.update("""
                update orders
                   set status = 'PAID', payment_id = ?, updated_at = now()
                 where id = ? and status = 'PAYMENT_PENDING'
                """, paymentId, orderId);
    }

    /** Orders still waiting for their payment to be confirmed, created more than {@code olderThan} ago. */
    public List<PendingOrder> pendingOlderThan(Duration olderThan) {
        return jdbc.query("""
                select id, cart_id, total_cents, idempotency_key
                  from orders
                 where status = 'PAYMENT_PENDING'
                   and created_at <= now() - make_interval(secs => ?)
                 order by id
                """, (row, n) -> new PendingOrder(row.getLong("id"), row.getLong("cart_id"), row.getLong("total_cents"),
                row.getObject("idempotency_key", UUID.class)), olderThan.toMillis() / 1000.0);
    }
}
