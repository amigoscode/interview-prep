package com.amigoscode.orders;

import com.amigoscode.orders.ApplyResult.Applied;
import com.amigoscode.orders.ApplyResult.Rejected;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static com.amigoscode.orders.OrderState.RECEIVED;
import static com.amigoscode.orders.OrderState.ACCEPTED;
import static com.amigoscode.orders.OrderState.PICKED_UP;
import static com.amigoscode.orders.OrderState.DELIVERED;
import static com.amigoscode.orders.OrderState.CANCELLED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 1: Order State Machine. Run with: ./mvnw test -Dcheck=1 */
class Task1StateMachineCheck extends CheckOrders {

    @Test
    void happyPathMovesThroughEveryState() {
        assertThat(tracker.apply(event("o1", 1, RECEIVED))).isEqualTo(new Applied(RECEIVED));
        assertThat(tracker.apply(event("o1", 2, ACCEPTED))).isEqualTo(new Applied(ACCEPTED));
        assertThat(tracker.apply(event("o1", 3, PICKED_UP))).isEqualTo(new Applied(PICKED_UP));
        assertThat(tracker.apply(event("o1", 4, DELIVERED))).isEqualTo(new Applied(DELIVERED));
        assertThat(tracker.stateOf("o1")).contains(DELIVERED);
    }

    @Test
    void theLegalMovesAreExactlyTheFiveArrows() {
        assertThat(moves(OrderState::canTransitionTo)).containsExactlyInAnyOrder(
                "RECEIVED->ACCEPTED", "RECEIVED->CANCELLED",
                "ACCEPTED->PICKED_UP", "ACCEPTED->CANCELLED",
                "PICKED_UP->DELIVERED");
    }

    @Test
    void unknownOrderHasNoState() {
        assertThat(tracker.stateOf("nope")).isEmpty();
    }

    @Test
    void cancelFromReceivedOrAccepted() {
        tracker.apply(event("o1", 1, RECEIVED));
        assertThat(tracker.apply(event("o1", 2, CANCELLED))).isEqualTo(new Applied(CANCELLED));

        tracker.apply(event("o2", 1, RECEIVED));
        tracker.apply(event("o2", 2, ACCEPTED));
        assertThat(tracker.apply(event("o2", 3, CANCELLED))).isEqualTo(new Applied(CANCELLED));
    }

    @Test
    void cannotCancelOnceTheRiderHasTheFood() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 2, ACCEPTED));
        tracker.apply(event("o1", 3, PICKED_UP));
        assertThat(tracker.apply(event("o1", 4, CANCELLED))).isEqualTo(new Rejected(PICKED_UP, CANCELLED));
        assertThat(tracker.stateOf("o1")).contains(PICKED_UP);
    }

    @ParameterizedTest(name = "{0} -> {1} is rejected")
    @CsvSource({
            "DELIVERED, CANCELLED", "DELIVERED, RECEIVED", "CANCELLED, ACCEPTED",
            "CANCELLED, DELIVERED", "ACCEPTED, RECEIVED", "PICKED_UP, ACCEPTED", "ACCEPTED, ACCEPTED"})
    void illegalTransitionsAreRejectedAndChangeNothing(OrderState from, OrderState to) {
        tracker.apply(event("o1", 1, from));
        assertThat(tracker.apply(event("o1", 2, to))).isEqualTo(new Rejected(from, to));
        assertThat(tracker.stateOf("o1")).contains(from);
    }

    @Test
    void rejectedEventDoesNotConsumeTheSequence() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o1", 2, RECEIVED));                   // rejected
        assertThat(tracker.apply(event("o1", 2, ACCEPTED))).isEqualTo(new Applied(ACCEPTED));
    }

    @Test
    void ordersAreIndependent() {
        tracker.apply(event("o1", 1, RECEIVED));
        tracker.apply(event("o2", 1, RECEIVED));
        tracker.apply(event("o2", 2, CANCELLED));
        assertThat(tracker.stateOf("o1")).contains(RECEIVED);
        assertThat(tracker.stateOf("o2")).contains(CANCELLED);
    }

    @Test
    void malformedInputIsAProgrammingErrorNotAResult() {
        OrderDetails details = new OrderDetails("r1", "z1", T0, T0.plus(PROMISE));
        assertThatThrownBy(() -> tracker.apply(null)).isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OrderEvent(" ", "o1", 1, RECEIVED, T0, details))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderEvent("e1", "", 1, RECEIVED, T0, details))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderEvent("e1", "o1", 0, RECEIVED, T0, details))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderEvent("e1", "o1", 1, null, T0, details))
                .isInstanceOf(NullPointerException.class);
        assertThatThrownBy(() -> new OrderDetails(" ", "z1", T0, T0.plus(PROMISE)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderDetails("r1", "", T0, T0.plus(PROMISE)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderDetails("r1", "z1", T0, T0.minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new OrderTracker(null)).isInstanceOf(NullPointerException.class);
    }

    @Test
    void aPromiseAtThePlacementTimeIsAllowed() {
        assertThat(new OrderDetails("r1", "z1", T0, T0).promisedBy()).isEqualTo(T0);
    }
}
