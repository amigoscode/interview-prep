package com.amigoscode.pool.checkout;

import com.amigoscode.pool.provider.PaymentClient;
import java.time.Duration;
import org.springframework.stereotype.Component;

/**
 * Finishes orders left PAYMENT_PENDING: the provider did not answer, or it answered and saving the
 * answer failed. In production you would run it on a schedule (@Scheduled, or a job).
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
        // TODO Task 2: every order still PAYMENT_PENDING after olderThan: ask the provider again, safely, and mark it PAID.
        return 0;
    }
}
