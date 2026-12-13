package com.amigoscode.observability.metrics;

import com.amigoscode.observability.orders.FailureReason;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Counts failed orders: one counter, orders.failed, with a time series per combination of tag
 * values. A dashboard shows "failed orders per minute, per endpoint and reason", and an alert fires
 * when it climbs.
 */
@Component
public class OrderMetrics {

    public static final String FAILED = "orders.failed";

    private final MeterRegistry registry;

    public OrderMetrics(MeterRegistry registry) {
        this.registry = registry;
    }

    /**
     * Someone added the user and the order as tags, "so we can see who is affected on the dashboard".
     *
     * TODO Task 6: count the failures without creating a time series per user and per order.
     */
    public void failed(String endpoint, FailureReason reason, String userId, long orderId) {
        Counter.builder(FAILED)
                .description("Orders that were refused")
                .tag("endpoint", endpoint)
                .tag("reason", reason.tag())
                .tag("userId", userId)
                .tag("orderId", String.valueOf(orderId))
                .register(registry)
                .increment();
    }
}
