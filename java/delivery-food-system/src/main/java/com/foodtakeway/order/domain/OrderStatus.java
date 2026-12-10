package com.foodtakeway.order.domain;

public enum OrderStatus {
    /** Saved, waiting for the background processing. */
    PLACED,
    /** Discount applied and the long-running work done. */
    PROCESSED
}
