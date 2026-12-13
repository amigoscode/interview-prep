package com.amigoscode.pool.checkout;

import com.amigoscode.pool.provider.PaymentClient;
import com.amigoscode.pool.provider.PaymentClient.PaymentResult;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The checkout: read the cart, take the payment, save the order. All or nothing, so it is one
 * transaction.
 *
 * TODO Task 2: no database connection may be held while the payment provider thinks.
 */
@Service
public class CheckoutService {

    private final OrderBook orders;
    private final PaymentClient payments;

    public CheckoutService(OrderBook orders, PaymentClient payments) {
        this.orders = orders;
        this.payments = payments;
    }

    @Transactional
    public CheckoutResult checkout(long cartId) {
        long total = orders.cartTotal(cartId);
        UUID key = UUID.randomUUID();
        PaymentResult payment = payments.charge(key, total);
        orders.reserveStock(cartId);
        long orderId = orders.insertPaid(cartId, total, key, payment.paymentId());
        return new CheckoutResult(orderId, "PAID", payment.paymentId(), total);
    }
}
