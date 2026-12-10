package com.amigoscode.orders;

import com.amigoscode.orders.ApplyResult.Rejected;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static com.amigoscode.orders.OrderState.RECEIVED;
import static com.amigoscode.orders.OrderState.ACCEPTED;
import static com.amigoscode.orders.OrderState.PICKED_UP;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 4: Top Restaurants and Average Delivery Time. Run with: ./mvnw test -Dcheck=4 */
class Task4TopRestaurantsAndAverageCheck extends CheckOrders {

    void place(String orderId, String restaurant) {
        tracker.apply(event(orderId, 1, RECEIVED, restaurant, "z1", clock.instant()));
    }

    @Test
    void topKByOrdersInTheLastHourBusiestFirst() {
        place("o1", "pizza"); place("o2", "pizza"); place("o3", "pizza");
        place("o4", "sushi"); place("o5", "sushi");
        place("o6", "doner");
        assertThat(tracker.topRestaurants(2)).containsExactly(
                new RestaurantCount("pizza", 3), new RestaurantCount("sushi", 2));
        assertThat(tracker.topRestaurants(10)).hasSize(3);
    }

    @Test
    void tiesAreBrokenByRestaurantIdSoTheAnswerIsStable() {
        place("o1", "b"); place("o2", "a"); place("o3", "c");
        assertThat(tracker.topRestaurants(2)).containsExactly(
                new RestaurantCount("a", 1), new RestaurantCount("b", 1));
    }

    @Test
    void ordersOlderThanAnHourAreEvicted() {
        place("o1", "pizza"); place("o2", "pizza");
        clock.advance(Duration.ofMinutes(30));
        place("o3", "sushi");
        clock.advance(Duration.ofMinutes(30));               // pizza orders are exactly 1h old
        assertThat(tracker.topRestaurants(5)).containsExactly(new RestaurantCount("sushi", 1));
        clock.advance(Duration.ofMinutes(31));
        assertThat(tracker.topRestaurants(5)).isEmpty();
    }

    @Test
    void evictsByPlacedAtEvenWhenOrdersArriveOutOfOrder() {
        clock.advance(Duration.ofMinutes(30));
        place("newer", "sushi");                                                       // placed T0+30, arrives first
        tracker.apply(event("older", 1, RECEIVED, "pizza", "z1", T0));                 // placed T0, arrives second
        assertThat(tracker.topRestaurants(5)).hasSize(2);
        clock.advance(Duration.ofMinutes(30));                                         // now T0+60: older is 1h old
        assertThat(tracker.topRestaurants(5)).containsExactly(new RestaurantCount("sushi", 1));
    }

    @Test
    void countsEachOrderOnceHoweverManyEventsItHas() {
        place("o1", "pizza");
        tracker.apply(event("o1", 2, ACCEPTED, "pizza", "z1", T0));
        tracker.apply(event("o1", 3, PICKED_UP, "pizza", "z1", T0));
        assertThat(tracker.topRestaurants(1)).containsExactly(new RestaurantCount("pizza", 1));
    }

    @Test
    void countsByPlacedAtEvenWhenTheEventArrivesLate() {
        clock.advance(Duration.ofMinutes(90));
        tracker.apply(event("old", 1, RECEIVED, "pizza", "z1", T0));                          // placed 90 min ago
        tracker.apply(event("recent", 1, RECEIVED, "sushi", "z1", T0.plus(Duration.ofMinutes(60))));
        assertThat(tracker.topRestaurants(5)).containsExactly(new RestaurantCount("sushi", 1));
    }

    /** Moved here from Task 1's malformed-input check: the two-argument constructor is Task 4's. */
    @Test
    void rejectsANonPositiveAverageWindow() {
        assertThatThrownBy(() -> new OrderTracker(clock, 0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsNonPositiveK() {
        assertThatThrownBy(() -> tracker.topRestaurants(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void noDeliveriesMeansNoAverage() {
        assertThat(tracker.averageDeliveryTime()).isEmpty();
    }

    @Test
    void movingAverageOverTheLastNDeliveries() {
        tracker = new OrderTracker(clock, 3);
        deliverAfter("o1", Duration.ofMinutes(10));
        assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(10));
        deliverAfter("o2", Duration.ofMinutes(20));
        deliverAfter("o3", Duration.ofMinutes(30));
        assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(20));
        deliverAfter("o4", Duration.ofMinutes(40));         // o1 drops out: (20+30+40)/3
        assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(30));
    }

    @Test
    void cancelledAndDuplicateDeliveriesDoNotSkewTheAverage() {
        deliverAfter("o1", Duration.ofMinutes(20));
        OrderEvent delivered = event("o2", 4, DELIVERED, "r1", "z1", clock.instant().minus(Duration.ofMinutes(40)));
        tracker.apply(delivered);
        tracker.apply(delivered);                            // redelivery
        place("o3", "r1");
        tracker.apply(event("o3", 2, CANCELLED, "r1", "z1", clock.instant()));
        assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(30));
    }

    @Test
    void aDeliveredEventAfterACancelIsRejectedAndNotAveraged() {
        deliverAfter("o1", Duration.ofMinutes(20));
        Instant placedAt = clock.instant();
        tracker.apply(event("o2", 1, RECEIVED, "r1", "z1", placedAt));
        tracker.apply(event("o2", 2, CANCELLED, "r1", "z1", placedAt));
        clock.advance(Duration.ofMinutes(60));
        assertThat(tracker.apply(event("o2", 3, DELIVERED, "r1", "z1", placedAt)))
                .isEqualTo(new Rejected(CANCELLED, DELIVERED));
        assertThat(tracker.averageDeliveryTime()).contains(Duration.ofMinutes(20));
    }

    void deliverAfter(String orderId, Duration took) {
        Instant placedAt = clock.instant();
        tracker.apply(event(orderId, 1, RECEIVED, "r1", "z1", placedAt));
        clock.advance(took);
        tracker.apply(event(orderId, 4, DELIVERED, "r1", "z1", placedAt));
    }
}
