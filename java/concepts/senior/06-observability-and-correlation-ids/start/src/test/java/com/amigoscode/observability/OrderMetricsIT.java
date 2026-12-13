package com.amigoscode.observability;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.observability.metrics.OrderMetrics;
import com.amigoscode.observability.payment.PaymentServiceStub;
import com.amigoscode.observability.support.IntegrationTest;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.Meter;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 6, in the running application, through HTTP. */
@Tag("task6")
class OrderMetricsIT extends IntegrationTest {

    @Test
    @DisplayName("Metrics: after 20 refused orders from 20 users, the application has 1 time series of orders.failed, counting 20")
    void oneSeriesInTheApplication() throws Exception {
        meters.find(OrderMetrics.FAILED).meters().forEach(meters::remove);     // what earlier tests left behind

        for (int i = 1; i <= 20; i++) {
            order("user-6" + i, "mouse", 1, PaymentServiceStub.EXPIRED_CARD, null);
        }

        List<Meter> series = List.copyOf(meters.find(OrderMetrics.FAILED).meters());
        assertThat(series).as("time series of orders.failed: %s", series.stream().map(Meter::getId).toList()).hasSize(1);
        assertThat(((Counter) series.get(0)).count()).isEqualTo(20.0);
    }
}
