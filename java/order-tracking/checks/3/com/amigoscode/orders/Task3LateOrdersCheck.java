package com.amigoscode.orders;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;

import static com.amigoscode.orders.OrderState.RECEIVED;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 3: Late Orders per Zone. Run with: ./mvnw test -Dcheck=3 */
class Task3LateOrdersCheck extends CheckOrders {

    @Test
    void countsOpenOrdersPastTheirPromisePerZone() {
        tracker.apply(event("o1", 1, RECEIVED, "r1", "mitte", T0));
        tracker.apply(event("o2", 1, RECEIVED, "r1", "mitte", T0));
        tracker.apply(event("o3", 1, RECEIVED, "r2", "kreuzberg", T0));
        tracker.apply(event("o4", 1, RECEIVED, "r2", "kreuzberg", T0.plus(Duration.ofMinutes(20))));
        assertThat(tracker.lateOrdersPerZone()).isEmpty();

        clock.advance(Duration.ofMinutes(31));
        assertThat(tracker.lateOrdersPerZone()).isEqualTo(Map.of("mitte", 2L, "kreuzberg", 1L));

        clock.advance(Duration.ofMinutes(20));
        assertThat(tracker.lateOrdersPerZone()).isEqualTo(Map.of("mitte", 2L, "kreuzberg", 2L));
    }

    @Test
    void exactlyAtThePromisedTimeIsNotLate() {
        tracker.apply(event("o1", 1, RECEIVED));
        clock.advance(PROMISE);
        assertThat(tracker.lateOrdersPerZone()).isEmpty();
        clock.advance(Duration.ofMillis(1));
        assertThat(tracker.lateOrdersPerZone()).containsEntry("berlin-mitte", 1L);
    }

    @Test
    void deliveredAndCancelledOrdersAreNeverLate() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o2", 1, RECEIVED));
        tracker.apply(event("o3", 1, RECEIVED));
        clock.advance(Duration.ofMinutes(40));
        tracker.apply(event("o1", 4, DELIVERED));
        tracker.apply(event("o2", 2, CANCELLED));
        assertThat(tracker.lateOrdersPerZone()).isEqualTo(Map.of("berlin-mitte", 1L));
    }

    @Test
    void countsLateDeliveriesInASlidingWindow() {
        tracker.apply(event("onTime", 1, RECEIVED));
        tracker.apply(event("late1", 1, RECEIVED));
        tracker.apply(event("late2", 1, RECEIVED));

        clock.advance(Duration.ofMinutes(25));
        tracker.apply(event("onTime", 4, DELIVERED));        // 25 min: on time
        clock.advance(Duration.ofMinutes(10));
        tracker.apply(event("late1", 4, DELIVERED));         // 35 min: late
        clock.advance(Duration.ofMinutes(10));
        tracker.apply(event("late2", 4, DELIVERED));         // 45 min: late

        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(15))).isEqualTo(2);
        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(5))).isEqualTo(1);

        clock.advance(Duration.ofMinutes(10));               // now T0+55: late1 at 35 is 20 min ago
        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(20))).isEqualTo(1); // boundary excluded
        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(21))).isEqualTo(2);
        clock.advance(Duration.ofHours(1));
        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(30))).isZero();
    }

    @Test
    void deliveredExactlyAtThePromisedTimeIsNotALateDelivery() {
        tracker.apply(event("onTheDot", 1, RECEIVED));
        tracker.apply(event("oneMsLate", 1, RECEIVED));
        clock.advance(PROMISE);
        tracker.apply(event("onTheDot", 4, DELIVERED));      // at T0+30, the promised time
        clock.advance(Duration.ofMillis(1));
        tracker.apply(event("oneMsLate", 4, DELIVERED));
        assertThat(tracker.lateDeliveriesInLast(Duration.ofHours(1))).isEqualTo(1);
    }

    @Test
    void aDeliveryStampedAfterNowIsNotInTheWindowYet() {
        tracker.apply(event("o1", 1, RECEIVED));
        OrderDetails details = new OrderDetails("r1", "berlin-mitte", T0, T0.plus(PROMISE));
        Instant deliveredAt = T0.plus(Duration.ofMinutes(40));   // the producer's clock is ahead of ours
        tracker.apply(new OrderEvent("ahead", "o1", 4, DELIVERED, deliveredAt, details));
        clock.advance(Duration.ofMinutes(39));
        assertThat(tracker.lateDeliveriesInLast(Duration.ofHours(1))).isZero();
        clock.advance(Duration.ofMinutes(1));
        assertThat(tracker.lateDeliveriesInLast(Duration.ofHours(1))).isEqualTo(1);
    }

    @Test
    void windowUsesTheEventTimeOfTheDelivery() {
        tracker.apply(event("o1", 1, RECEIVED));
        clock.advance(Duration.ofMinutes(40));
        tracker.apply(event("o1", 4, DELIVERED));            // delivered at T0+40, late
        clock.advance(Duration.ofMinutes(30));               // the consumer is 30 min behind
        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(10))).isZero();
        assertThat(tracker.lateDeliveriesInLast(Duration.ofMinutes(31))).isEqualTo(1);
    }

    @Test
    void rejectsAnEmptyWindow() {
        assertThatThrownBy(() -> tracker.lateDeliveriesInLast(Duration.ZERO)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tracker.lateDeliveriesInLast(Duration.ofMinutes(-1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> tracker.lateDeliveriesInLast(null)).isInstanceOf(NullPointerException.class);
    }
}
