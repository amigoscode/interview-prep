package com.amigoscode.kafkaordering;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.kafkaordering.order.EventType;
import com.amigoscode.kafkaordering.order.OrderEvent;
import com.amigoscode.kafkaordering.shipping.OrderTracker;
import com.amigoscode.kafkaordering.shipping.OrderTracker.OrderView;
import com.amigoscode.kafkaordering.shipping.OrderTracker.Status;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Unit tests: no Spring, no Kafka. The shipping state machine on its own. */
@Tag("baseline")
class OrderTrackerTest {

    private final OrderTracker tracker = new OrderTracker();

    @Test
    @DisplayName("Tracker: CREATED, PAID, SHIPPED in that order is in order and ends as SHIPPED")
    void shippedOrderInOrder() {
        receive("order-1", EventType.CREATED, EventType.PAID, EventType.SHIPPED);

        OrderView order = tracker.order("order-1").orElseThrow();
        assertThat(order.inOrder()).as("in order").isTrue();
        assertThat(order.status()).isEqualTo(Status.SHIPPED);
    }

    @Test
    @DisplayName("Tracker: CREATED then CANCELLED is in order and ends as CANCELLED")
    void cancelledOrderInOrder() {
        receive("order-2", EventType.CREATED, EventType.CANCELLED);

        OrderView order = tracker.order("order-2").orElseThrow();
        assertThat(order.inOrder()).as("in order").isTrue();
        assertThat(order.status()).isEqualTo(Status.CANCELLED);
    }

    @Test
    @DisplayName("Tracker: SHIPPED before PAID is recorded as out of order, and the last event to arrive wins")
    void shippedBeforePaid() {
        receive("order-3", EventType.CREATED, EventType.SHIPPED, EventType.PAID);

        OrderView order = tracker.order("order-3").orElseThrow();
        assertThat(order.inOrder()).as("in order").isFalse();
        assertThat(order.firstViolation().label()).isEqualTo("SHIPPED before PAID");
        assertThat(order.status()).as("status after the last event, PAID").isEqualTo(Status.PAID);
    }

    private void receive(String orderId, EventType... types) {
        long offset = 0;
        for (EventType type : types) {
            tracker.apply(new OrderEvent(orderId, type), 0, offset++, orderId);
        }
    }
}
