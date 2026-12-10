package com.amigoscode.lb;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 4: Strategy. Run with: ./mvnw test -Dcheck=4 */
class Task4StrategyCheck {

    @Test
    void roundRobinCyclesInRegistrationOrderAndWraps() {
        LoadBalancer lb = new LoadBalancer(10, new RoundRobinSelection());
        lb.register("a"); lb.register("b"); lb.register("c");
        assertThat(List.of(lb.get(), lb.get(), lb.get(), lb.get(), lb.get()))
            .containsExactly("a", "b", "c", "a", "b");
    }

    @Test
    void roundRobinAdaptsWhenAnAddressLeaves() {
        LoadBalancer lb = new LoadBalancer(10, new RoundRobinSelection());
        lb.register("a"); lb.register("b"); lb.register("c");
        lb.get(); // a
        lb.unregister("b");
        assertThat(List.of(lb.get(), lb.get(), lb.get())).containsExactly("c", "a", "c");
    }

    /** a, b, c also come out of a HashSet in that order. These do not: only a LinkedHashSet passes. */
    @Test
    void roundRobinFollowsRegistrationOrderNotHashOrder() {
        LoadBalancer lb = new LoadBalancer(10, new RoundRobinSelection());
        lb.register("10.0.0.3"); lb.register("10.0.0.1"); lb.register("10.0.0.2");
        assertThat(List.of(lb.get(), lb.get(), lb.get()))
            .containsExactly("10.0.0.3", "10.0.0.1", "10.0.0.2");
    }

    @Test
    void strategyIsRequired() {
        assertThatThrownBy(() -> new LoadBalancer(10, null)).isInstanceOf(NullPointerException.class);
    }
}
