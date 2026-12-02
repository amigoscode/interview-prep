package com.amigoscode.equality;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 1. These tests pass on purpose: they pin down what Java does when a class does not write its
 * own equals and hashCode, and in which order a HashSet asks the two questions.
 */
@Tag("task1")
class ObjectIdentityTest {

    /** A class with no equals and no hashCode of its own, like Sku in start/. */
    static final class Code {
        final String value;

        Code(String value) {
            this.value = value;
        }
    }

    @Test
    @DisplayName("A class without its own equals inherits Object.equals: same values are not enough, an object is only equal to itself (this documents the cause)")
    void objectEqualsIsIdentity() {
        Code a = new Code("KEYBOARD-01");
        Code b = new Code("KEYBOARD-01");

        assertThat(a.equals(b)).as("a.equals(b)").isFalse();
        assertThat(a.equals(a)).as("a.equals(a)").isTrue();
        assertThat(new HashSet<>(Set.of(a, b))).as("a HashSet of a and b").hasSize(2);
    }

    /** Counts how often a HashSet calls equals, so you can see when it does. */
    static final class Counted {
        static int equalsCalls;
        final int hash;

        Counted(int hash) {
            this.hash = hash;
        }

        @Override
        public int hashCode() {
            return hash;
        }

        @Override
        public boolean equals(Object o) {
            equalsCalls++;
            return o instanceof Counted other && other.hash == hash;
        }
    }

    @Test
    @DisplayName("HashSet.add asks hashCode first, and only calls equals for an element with the same hash (this documents the order)")
    void hashCodeFirstThenEquals() {
        Set<Counted> set = new HashSet<>();
        set.add(new Counted(1));

        Counted.equalsCalls = 0;
        set.add(new Counted(2));
        assertThat(Counted.equalsCalls).as("equals calls when the hash is different").isZero();

        set.add(new Counted(1));
        assertThat(Counted.equalsCalls).as("equals calls when the hash is the same").isEqualTo(1);
        assertThat(set).hasSize(2);
    }
}
