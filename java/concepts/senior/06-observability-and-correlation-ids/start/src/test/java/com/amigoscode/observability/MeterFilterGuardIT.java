package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.observability.metrics.OrderMetrics;
import com.amigoscode.observability.orders.OrderService;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Task 6. The safety net, in a Spring context of its own (no web server): this test fills the
 * filter's memory with junk tag values, and the other tests must not share that registry.
 */
@Tag("task6")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE,
        properties = {"spring.main.banner-mode=off", "logging.threshold.console=off"})
class MeterFilterGuardIT {

    @Autowired
    private MeterRegistry meters;

    @Test
    @DisplayName("Metrics: the application's registry keeps at most 10 values of the reason tag on orders.failed (a MeterFilter)")
    void aGuardAgainstUnboundedTags() {
        for (int i = 1; i <= 1_000; i++) {
            // A bug: the reason tag gets the exception message, which contains the order number.
            Counter.builder(OrderMetrics.FAILED)
                    .tag("endpoint", OrderService.ENDPOINT)
                    .tag("reason", "Payment for order " + i + " was declined")
                    .register(meters)
                    .increment();
        }

        assertThat(meters.find(OrderMetrics.FAILED).meters().size()).as("time series of orders.failed")
                .isLessThanOrEqualTo(10);
    }
}
