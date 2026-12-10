package com.foodtakeway.order.domain;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The Order's own rules (Tasks 1, 8, 10): starts PLACED, processed once, never discounted twice. */
class OrderTest {

    private final DiscountPolicy tenPercentOverHundred =
            new ThresholdDiscountPolicy(new BigDecimal("100"), new BigDecimal("10"));

    @Test
    void newOrderIsPlacedNotProcessed() {
        Order order = Order.place("a@example.com", new BigDecimal("150"));
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PLACED);
        assertThat(order.isProcessed()).isFalse();
        assertThat(order.getAmount()).isEqualByComparingTo("150");
        assertThat(order.getUserEmail()).isEqualTo("a@example.com");
    }

    @Test
    void amountMustBePositive() {
        assertThatThrownBy(() -> Order.place("a@example.com", BigDecimal.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> Order.place("a@example.com", new BigDecimal("-1"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void discountThenMarkProcessed() {
        Order order = Order.place("a@example.com", new BigDecimal("150"));
        order.applyDiscount(tenPercentOverHundred);
        order.markProcessed();
        assertThat(order.getAmount()).isEqualByComparingTo("135");
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PROCESSED);
    }

    @Test
    void processedOrderCannotBeDiscountedOrProcessedAgain() {
        Order order = Order.place("a@example.com", new BigDecimal("150"));
        order.applyDiscount(tenPercentOverHundred);
        order.markProcessed();

        assertThatThrownBy(() -> order.applyDiscount(tenPercentOverHundred)).isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(order::markProcessed).isInstanceOf(IllegalStateException.class);
        assertThat(order.getAmount()).isEqualByComparingTo("135");
    }
}
