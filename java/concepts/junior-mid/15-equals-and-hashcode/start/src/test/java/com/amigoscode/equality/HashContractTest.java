package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 3. These tests pass on purpose: they pin down the other half of the contract. Equal objects
 * must have the same hash. The same hash does NOT mean equal.
 */
@Tag("task3")
class HashContractTest {

    @Test
    @DisplayName("\"Aa\" and \"BB\" have the same hashCode and a HashSet keeps both: the same hash does not mean equal (this documents the contract)")
    void sameHashIsNotEqual() {
        assertThat("Aa".hashCode()).isEqualTo("BB".hashCode());

        Set<String> set = new HashSet<>(Set.of("Aa", "BB"));

        assertThat(set).containsExactlyInAnyOrder("Aa", "BB");
    }

    /** Legal, and slow: every object has the same hash. */
    record SameHash(int value) {
        @Override
        public int hashCode() {
            return 42;
        }
    }

    @Test
    @DisplayName("A hashCode that returns 42 for every object is legal: the HashSet is still correct, only slower (this documents the contract)")
    void constantHashIsLegal() {
        Set<SameHash> set = new HashSet<>();
        for (int i = 0; i < 100; i++) {
            set.add(new SameHash(i));
        }
        set.add(new SameHash(7));

        assertThat(set).hasSize(100);
        assertThat(set.contains(new SameHash(99))).isTrue();
        assertThat(set.contains(new SameHash(100))).isFalse();
    }
}
