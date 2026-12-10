package com.amigoscode.lb;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

/** Task 2: Unregister. Run with: ./mvnw test -Dcheck=2 */
class Task2UnregisterCheck {

    @Test
    void unregisterReportsWhetherItWasPresent() {
        LoadBalancer lb = new LoadBalancer(10);
        assertThat(lb.unregister("10.0.0.1")).isFalse();
        lb.register("10.0.0.1");
        assertThat(lb.unregister("10.0.0.1")).isTrue();
        assertThat(lb.unregister("10.0.0.1")).isFalse();
    }

    @Test
    void unregisterFreesCapacity() {
        LoadBalancer lb = new LoadBalancer(1);
        lb.register("10.0.0.1");
        lb.unregister("10.0.0.1");
        assertThat(lb.register("10.0.0.2")).isTrue();
    }
}
