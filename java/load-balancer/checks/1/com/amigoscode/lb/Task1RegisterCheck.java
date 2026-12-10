package com.amigoscode.lb;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 1: Register. Run with: ./mvnw test -Dcheck=1 */
class Task1RegisterCheck {

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void capacityMustBePositive(int capacity) {
        assertThatThrownBy(() -> new LoadBalancer(capacity)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void registersUpToCapacity() {
        LoadBalancer lb = new LoadBalancer(2);
        assertThat(lb.register("10.0.0.1")).isTrue();
        assertThat(lb.register("10.0.0.2")).isTrue();
        assertThat(lb.register("10.0.0.3")).isFalse();
        assertThat(lb.size()).isEqualTo(2);
    }

    @Test
    void rejectsDuplicates() {
        LoadBalancer lb = new LoadBalancer(10);
        assertThat(lb.register("10.0.0.1")).isTrue();
        assertThat(lb.register("10.0.0.1")).isFalse();
        assertThat(lb.size()).isEqualTo(1);
    }

    @Test
    void rejectsNull() {
        assertThatThrownBy(() -> new LoadBalancer(10).register(null)).isInstanceOf(NullPointerException.class);
    }
}
