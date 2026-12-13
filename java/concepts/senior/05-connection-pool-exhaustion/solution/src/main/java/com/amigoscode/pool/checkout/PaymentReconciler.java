package com.amigoscode.pool.checkout;

import com.amigoscode.pool.provider.PaymentClient;
import com.amigoscode.pool.provider.PaymentClient.PaymentResult;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Finishes orders left PAYMENT_PENDING: the provider did not answer, or it answered and saving the
 * answer failed. It asks the provider again with the order's own idempotency key, so a payment that
 * already went through is returned, not taken twice. In production you would run it on a schedule
 * (@Scheduled, or a job), for orders older than the longest a checkout can take.
 */
@Component
public class PaymentReconciler {

    private final OrderBook orders;
    private final PaymentClient payments;

    public PaymentReconciler(OrderBook orders, PaymentClient payments) {
        this.orders = orders;
        this.payments = payments;
    }

    /** Returns how many orders it marked PAID. */
    public int reconcile(Duration olderThan) {
        int paid = 0;
        for (PendingOrder order : orders.pendingOlderThan(olderThan)) {
            try {
                PaymentResult payment = payments.charge(order.idempotencyKey(), order.totalCents());
                orders.markPaid(order.id(), payment.paymentId());
                paid++;
            } catch (RuntimeException e) {
                // Still unknown. It stays PAYMENT_PENDING and the next run tries again.
            }
        }
        return paid;
    }
}
