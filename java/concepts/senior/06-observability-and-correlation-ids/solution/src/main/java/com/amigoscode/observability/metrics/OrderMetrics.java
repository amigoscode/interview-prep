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
     * Only tags with a small, fixed set of values: a few endpoints, a few reasons. The user and the
     * order are not tags. They are already in the log line (orderId in the MDC) and on the span of
     * the request (OrderService.tagTheRequestSpan), where one value per request costs nothing.
     */
    public void failed(String endpoint, FailureReason reason, String userId, long orderId) {
        Counter.builder(FAILED)
                .description("Orders that were refused")
                .tag("endpoint", endpoint)
                .tag("reason", reason.tag())
                .register(registry)
                .increment();
    }
}
