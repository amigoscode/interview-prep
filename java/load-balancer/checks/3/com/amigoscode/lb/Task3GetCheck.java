package com.amigoscode.lb;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Task 3: Get. Run with: ./mvnw test -Dcheck=3 */
class Task3GetCheck {

    @Test
    void throwsWhenNothingIsRegistered() {
        assertThatThrownBy(() -> new LoadBalancer(10).get()).isInstanceOf(NoInstancesException.class);
    }

    @Test
    void returnsOnlyRegisteredAddresses() {
        LoadBalancer lb = new LoadBalancer(10);
        List<String> registered = List.of("a", "b", "c");
        registered.forEach(lb::register);
        for (int i = 0; i < 100; i++) assertThat(lb.get()).isIn(registered);
    }

    /** The one-argument constructor picks at random. */
    @Test
    void randomEventuallyReturnsEveryAddress() {
        LoadBalancer lb = new LoadBalancer(10);
        lb.register("a"); lb.register("b"); lb.register("c");
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < 1_000; i++) seen.add(lb.get());
        assertThat(seen).containsExactlyInAnyOrder("a", "b", "c");
    }

    /** "Equal probability?" Each of 3 addresses should get about 10,000 of 30,000 calls. */
    @Test
    void randomPicksEachAddressAboutEqually() {
        LoadBalancer lb = new LoadBalancer(10);
        lb.register("a"); lb.register("b"); lb.register("c");
        Map<String, Integer> counts = new HashMap<>();
        for (int i = 0; i < 30_000; i++) counts.merge(lb.get(), 1, Integer::sum);
        assertThat(counts.values()).allSatisfy(n -> assertThat(n).isBetween(9_000, 11_000));
    }
}
