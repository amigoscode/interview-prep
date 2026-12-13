package com.amigoscode.observability.payment;

/** The payment service said no. */
public class PaymentDeclinedException extends RuntimeException {

    private final String reason;

    public PaymentDeclinedException(long orderId, String reason) {
        super("The payment service declined the charge for order " + orderId + ": " + reason);
        this.reason = reason;
    }

    public String reason() {
        return reason;
    }
}
