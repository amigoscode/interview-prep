package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.observability.metrics.OrderMetrics;
import com.amigoscode.observability.orders.FailureReason;
import com.amigoscode.observability.orders.OrderService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 6. OrderMetrics against a SimpleMeterRegistry: the in-memory registry Micrometer uses when
 * nothing else is configured. Every distinct combination of tag values is one time series, and a
 * metrics backend stores, indexes and bills every one of them.
 */
@Tag("task6")
class OrderMetricsTest {

    @Test
    @DisplayName("Metrics: 1,000 failed orders from 1,000 users make at most 2 time series of orders.failed, not 1,000")
    void boundedSeries() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OrderMetrics metrics = new OrderMetrics(registry);

        for (int i = 1; i <= 1_000; i++) {
            FailureReason reason = i % 10 == 0 ? FailureReason.UNKNOWN_PRODUCT : FailureReason.PAYMENT_DECLINED;
            metrics.failed(OrderService.ENDPOINT, reason, "user-" + i, i);
        }

        int series = registry.find(OrderMetrics.FAILED).meters().size();
        assertThat(series).as("time series of orders.failed").isLessThanOrEqualTo(2);
    }

    @Test
    @DisplayName("Metrics: failed orders are still counted per endpoint and reason (3 declined, 1 unknown product)")
    void stillCountedPerEndpointAndReason() {
        SimpleMeterRegistry registry = new SimpleMeterRegistry();
        OrderMetrics metrics = new OrderMetrics(registry);

        metrics.failed(OrderService.ENDPOINT, FailureReason.PAYMENT_DECLINED, "user-1", 1);
        metrics.failed(OrderService.ENDPOINT, FailureReason.PAYMENT_DECLINED, "user-2", 2);
        metrics.failed(OrderService.ENDPOINT, FailureReason.UNKNOWN_PRODUCT, "user-2", 3);
        metrics.failed(OrderService.ENDPOINT, FailureReason.PAYMENT_DECLINED, "user-3", 4);

        assertThat(count(registry, "payment_declined")).isEqualTo(3.0);
        assertThat(count(registry, "unknown_product")).isEqualTo(1.0);
    }

    private static double count(SimpleMeterRegistry registry, String reason) {
        return registry.find(OrderMetrics.FAILED).tag("endpoint", OrderService.ENDPOINT).tag("reason", reason)
                .counters().stream().mapToDouble(Counter::count).sum();
    }
}
