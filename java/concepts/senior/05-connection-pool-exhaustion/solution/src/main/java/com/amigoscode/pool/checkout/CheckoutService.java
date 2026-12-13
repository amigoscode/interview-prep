package com.amigoscode.pool.checkout;

import com.amigoscode.pool.provider.PaymentClient;
import com.amigoscode.pool.provider.PaymentClient.PaymentResult;
import com.amigoscode.pool.provider.ProviderException;
import java.util.UUID;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * The checkout. Two short transactions with the slow payment call between them, outside any
 * transaction, so no database connection is held while the provider thinks.
 *
 * Not @Transactional on purpose. TransactionTemplate draws the transaction boundaries in code.
 * (A @Transactional method on this same class, called as this.reserve(...), would NOT start a
 * transaction: the call never goes through the Spring proxy. That is self-invocation.)
 */
@Service
public class CheckoutService {

    private final TransactionTemplate transaction;
    private final OrderBook orders;
    private final PaymentClient payments;

    public CheckoutService(TransactionTemplate transaction, OrderBook orders, PaymentClient payments) {
        this.transaction = transaction;
        this.orders = orders;
        this.payments = payments;
    }

    public CheckoutResult checkout(long cartId) {
        // Transaction 1: read the cart, reserve the stock, save the order as PAYMENT_PENDING. Milliseconds.
        PendingOrder order = transaction.execute(status -> {
            long total = orders.cartTotal(cartId);
            orders.reserveStock(cartId);
            UUID key = UUID.randomUUID();
            long orderId = orders.createPending(cartId, total, key);
            return new PendingOrder(orderId, cartId, total, key);
        });

        // No transaction, no connection: the slow call. The key makes asking again safe.
        PaymentResult payment;
        try {
            payment = payments.charge(order.idempotencyKey(), order.totalCents());
        } catch (ProviderException e) {
            throw new PaymentPendingException(order.id(), e);
        }

        // Transaction 2: record the answer. If this fails, the money has moved and the order says
        // PAYMENT_PENDING. PaymentReconciler asks the provider again, with the same key, and fixes it.
        try {
            transaction.executeWithoutResult(status -> orders.markPaid(order.id(), payment.paymentId()));
        } catch (DataAccessException | TransactionException e) {
            throw new PaymentPendingException(order.id(), e);
        }
        return new CheckoutResult(order.id(), "PAID", payment.paymentId(), order.totalCents());
    }
}
