package com.foodtakeway;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.net.http.HttpResponse;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * Task 8: the discount rule, seen from outside. Above 100 EUR: 10% off once processed.
 * Exactly 100 or less: full price. The four orders are placed together, then each test waits for its own.
 *
 * Run with: ./mvnw test -Dcheck=8
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class Task8DiscountCheck extends CheckApplication {

    private Map<String, String> orderIdByAmount;

    @BeforeAll
    void placeOrders() {
        Map<String, CompletableFuture<HttpResponse<String>>> calls = Stream.of("40", "100", "100.5", "150")
                .collect(Collectors.toMap(amount -> amount,
                        amount -> postAsync("/order", orderJson("task8@example.com", amount))));
        orderIdByAmount = calls.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getKey, entry -> orderIdOf(await(entry.getValue()))));
    }

    @Test
    void above100Gets10PercentOff() {
        assertFinalAmount("150", 135.0);
    }

    @Test
    void justAbove100Gets10PercentOff() {
        assertFinalAmount("100.5", 90.45);
    }

    @Test
    void exactly100PaysFullPrice() {
        assertFinalAmount("100", 100.0);
    }

    @Test
    void below100PaysFullPrice() {
        assertFinalAmount("40", 40.0);
    }

    private void assertFinalAmount(String placedAmount, double expected) {
        double finalAmount = awaitProcessed(orderIdByAmount.get(placedAmount)).path("amount").asDouble();
        assertThat(finalAmount).as("final amount of an order of %s", placedAmount).isCloseTo(expected, within(0.001));
    }
}
