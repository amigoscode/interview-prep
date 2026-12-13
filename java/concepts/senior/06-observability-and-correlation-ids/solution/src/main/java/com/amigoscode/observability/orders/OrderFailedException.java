package com.amigoscode.observability.orders;

/** An order that was refused. OrderExceptionHandler turns it into a 422 problem detail. */
public class OrderFailedException extends RuntimeException {

    private final long orderId;
    private final FailureReason reason;

    public OrderFailedException(long orderId, FailureReason reason, String message, Throwable cause) {
        super(message, cause);
        this.orderId = orderId;
        this.reason = reason;
    }

    public long orderId() {
        return orderId;
    }

    public FailureReason reason() {
        return reason;
    }
}
