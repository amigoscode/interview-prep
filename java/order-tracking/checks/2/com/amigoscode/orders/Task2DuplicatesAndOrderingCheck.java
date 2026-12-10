package com.amigoscode.orders;

import com.amigoscode.orders.ApplyResult.Applied;
import com.amigoscode.orders.ApplyResult.Duplicate;
import com.amigoscode.orders.ApplyResult.Rejected;
import com.amigoscode.orders.ApplyResult.Stale;
import org.junit.jupiter.api.Test;

import static com.amigoscode.orders.OrderState.RECEIVED;
import static com.amigoscode.orders.OrderState.ACCEPTED;
import static com.amigoscode.orders.OrderState.PICKED_UP;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static org.assertj.core.api.Assertions.assertThat;

/** Task 2: Duplicates and Out-of-Order Messages. Run with: ./mvnw test -Dcheck=2 */
class Task2DuplicatesAndOrderingCheck extends CheckOrders {

    @Test
    void redeliveredEventIsIgnored() {
        OrderEvent accepted = event("o1", 2, ACCEPTED);
        tracker.apply(event("o1", 1, RECEIVED));
        assertThat(tracker.apply(accepted)).isEqualTo(new Applied(ACCEPTED));
        assertThat(tracker.apply(accepted)).isEqualTo(new Duplicate());
        assertThat(tracker.apply(accepted)).isEqualTo(new Duplicate());
        assertThat(tracker.stateOf("o1")).contains(ACCEPTED);
    }

    @Test
    void duplicateIsReportedAsDuplicateEvenAfterNewerEvents() {
        OrderEvent received = event("o1", 1, RECEIVED);
        tracker.apply(received);
        tracker.apply(event("o1", 2, ACCEPTED));
        assertThat(tracker.apply(received)).isEqualTo(new Duplicate());
    }

    @Test
    void redeliveredRejectedEventIsADuplicateToo() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 2, DELIVERED));
        OrderEvent illegal = event("o1", 3, ACCEPTED);
        assertThat(tracker.apply(illegal)).isEqualTo(new Rejected(DELIVERED, ACCEPTED));
        assertThat(tracker.apply(illegal)).isEqualTo(new Duplicate());
    }

    @Test
    void redeliveredStaleEventIsADuplicateToo() {
        OrderEvent lateAccepted = event("o1", 2, ACCEPTED);
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 3, PICKED_UP));
        assertThat(tracker.apply(lateAccepted)).isEqualTo(new Stale(3));
        assertThat(tracker.apply(lateAccepted)).isEqualTo(new Duplicate());
    }

    @Test
    void olderSequenceIsIgnoredAsStale() {
        OrderEvent lateAccepted = event("o1", 2, ACCEPTED);
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 3, PICKED_UP));
        assertThat(tracker.apply(lateAccepted)).isEqualTo(new Stale(3));
        assertThat(tracker.stateOf("o1")).contains(PICKED_UP);
    }

    @Test
    void sameSequenceWithADifferentEventIdIsStale() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 2, ACCEPTED));
        assertThat(tracker.apply(event("o1", 2, CANCELLED))).isEqualTo(new Stale(2));
        assertThat(tracker.stateOf("o1")).contains(ACCEPTED);
    }

    @Test
    void reachableMeansOneOrMoreLegalMovesAhead() {
        assertThat(moves(OrderState::canReach)).containsExactlyInAnyOrder(
                "RECEIVED->ACCEPTED", "RECEIVED->PICKED_UP", "RECEIVED->DELIVERED", "RECEIVED->CANCELLED",
                "ACCEPTED->PICKED_UP", "ACCEPTED->DELIVERED", "ACCEPTED->CANCELLED",
                "PICKED_UP->DELIVERED");
    }

    @Test
    void gapIsAcceptedWhenTheNewStateIsReachable() {
        tracker.apply(event("o1", 1, RECEIVED));
        // ACCEPTED (seq 2) is still in flight
        assertThat(tracker.apply(event("o1", 3, PICKED_UP))).isEqualTo(new Applied(PICKED_UP));
        assertThat(tracker.apply(event("o1", 2, ACCEPTED))).isEqualTo(new Stale(3));
        assertThat(tracker.stateOf("o1")).contains(PICKED_UP);
    }

    @Test
    void gapIsRejectedWhenTheNewStateIsNotReachable() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 2, ACCEPTED));
        tracker.apply(event("o1", 3, PICKED_UP));
        assertThat(tracker.apply(event("o1", 5, CANCELLED))).isEqualTo(new Rejected(PICKED_UP, CANCELLED));
    }

    @Test
    void firstEventSeenNeedNotBeReceived() {
        // Out of order across the whole order: DELIVERED arrives before anything else.
        assertThat(tracker.apply(event("o1", 4, DELIVERED))).isEqualTo(new Applied(DELIVERED));
        assertThat(tracker.apply(event("o1", 1, RECEIVED))).isEqualTo(new Stale(4));
        assertThat(tracker.stateOf("o1")).contains(DELIVERED);
    }

    @Test
    void fullyShuffledStreamWithDuplicatesEndsInTheLatestState() {
        OrderEvent r = event("o1", 1, RECEIVED), a = event("o1", 2, ACCEPTED),
                p = event("o1", 3, PICKED_UP), d = event("o1", 4, DELIVERED);
        for (OrderEvent e : new OrderEvent[]{a, r, a, d, p, r, d}) tracker.apply(e);
        assertThat(tracker.stateOf("o1")).contains(DELIVERED);
    }
}
