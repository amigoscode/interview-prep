package com.foodtakeway;

import com.foodtakeway.order.service.OrderFulfilment;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 8: threshold and percentage come from configuration (orders.discount.*), not from code.
 * The slow fulfilment step is mocked out here, so orders are processed in milliseconds.
 */
@TestPropertySource(properties = {"orders.discount.threshold=50", "orders.discount.percentage=20"})
class Task8DiscountConfigurationTest extends IntegrationTest {

    @MockitoBean
    OrderFulfilment fulfilment;

    @Test
    void configuredThresholdAndPercentageAreUsed() {
        String discounted = placeOrderAndGetId("task8-config@example.com", "60");
        String fullPrice = placeOrderAndGetId("task8-config@example.com", "50");

        assertThat(awaitProcessed(discounted).path("amount").asDouble()).isCloseTo(48.0, within(0.001));
        assertThat(awaitProcessed(fullPrice).path("amount").asDouble()).isCloseTo(50.0, within(0.001));
    }
}
