package com.amigoscode.money.payment;

public class RefundExceedsCapturedException extends RuntimeException {

    public RefundExceedsCapturedException(long paymentId, Object refund, Object refundedAfter, Object captured) {
        super("Refunding " + refund + " on payment " + paymentId + " would make the total refunded "
                + refundedAfter + ", more than the " + captured + " captured");
    }
}
