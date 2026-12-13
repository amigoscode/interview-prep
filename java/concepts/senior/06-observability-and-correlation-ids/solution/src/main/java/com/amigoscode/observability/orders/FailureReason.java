package com.amigoscode.observability.orders;

/** Why an order failed. A short, fixed list: that is what makes it a good metric tag. */
public enum FailureReason {
    PAYMENT_DECLINED,
    UNKNOWN_PRODUCT;

    public String tag() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
