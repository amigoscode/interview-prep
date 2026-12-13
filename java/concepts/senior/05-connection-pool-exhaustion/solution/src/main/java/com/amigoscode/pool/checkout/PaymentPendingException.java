package com.amigoscode.pool.checkout;

/**
 * We do not know yet whether the customer paid: the provider did not answer, or it answered and we
 * could not save the answer. The order stays PAYMENT_PENDING and PaymentReconciler finishes it.
 * Never tell the customer it failed: the money may have moved.
 */
public class PaymentPendingException extends RuntimeException {

    private final long orderId;

    public PaymentPendingException(long orderId, Throwable cause) {
        super("Order " + orderId + " is waiting for the payment to be confirmed: " + cause.getMessage(), cause);
        this.orderId = orderId;
    }

    public long orderId() {
        return orderId;
    }
}
