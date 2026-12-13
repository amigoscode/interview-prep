package com.amigoscode.resilience.checkout;

/**
 * We could not get an answer from the payment provider. The honest thing to tell the customer is
 * that the payment is NOT confirmed, and how to try again safely: with the same Idempotency-Key, so
 * that a payment that did go through is not taken twice.
 */
public class PaymentNotConfirmedException extends RuntimeException {

    private final String idempotencyKey;

    public PaymentNotConfirmedException(String idempotencyKey, Throwable cause) {
        super("The payment could not be confirmed: " + cause.getMessage()
                + ". Try again with the same Idempotency-Key; it will not be charged twice.", cause);
        this.idempotencyKey = idempotencyKey;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }
}
