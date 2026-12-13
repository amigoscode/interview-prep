package com.amigoscode.observability.metrics;

import io.micrometer.core.instrument.config.MeterFilter;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
class MetricsConfig {

    /**
     * A safety net. If a change ever tags orders.failed with something unbounded, the registry
     * accepts the first 10 values of "reason" and ignores every new one after that, instead of
     * creating a time series per value until the metrics backend falls over. Boot applies every
     * MeterFilter bean to the MeterRegistry it creates.
     */
    @Bean
    MeterFilter ordersFailedReasonGuard() {
        return MeterFilter.maximumAllowableTags(OrderMetrics.FAILED, "reason", 10, MeterFilter.deny());
    }
}
