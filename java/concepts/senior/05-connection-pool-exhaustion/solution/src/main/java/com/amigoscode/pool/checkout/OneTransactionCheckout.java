package com.amigoscode.pool.checkout;

import com.amigoscode.pool.provider.PaymentClient;
import com.amigoscode.pool.provider.PaymentClient.PaymentResult;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The checkout as it was first written: one @Transactional method around everything, including the
 * call to the payment provider. Kept on purpose, so you can always compare against it
 * (POST /api/carts/{id}/checkout?flow=one-transaction, or ./demo --scenario one-transaction).
 * Do not fix it. Fix CheckoutService instead.
 */
@Service
public class OneTransactionCheckout {

    private final OrderBook orders;
    private final PaymentClient payments;

    public OneTransactionCheckout(OrderBook orders, PaymentClient payments) {
        this.orders = orders;
        this.payments = payments;
    }

    @Transactional
    public CheckoutResult checkout(long cartId) {
        long total = orders.cartTotal(cartId);                    // the transaction takes a connection here...
        UUID key = UUID.randomUUID();
        PaymentResult payment = payments.charge(key, total);      // ...and holds it while the provider thinks
        orders.reserveStock(cartId);
        long orderId = orders.insertPaid(cartId, total, key, payment.paymentId());
        return new CheckoutResult(orderId, "PAID", payment.paymentId(), total);
    }                                                             // ...until here
}
