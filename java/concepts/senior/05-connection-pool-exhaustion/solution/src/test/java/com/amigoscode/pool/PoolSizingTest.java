package com.amigoscode.pool;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.pool.sizing.PoolSizing;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 4. Plain arithmetic, no database. */
@Tag("task4")
class PoolSizingTest {

    @Test
    @DisplayName("Little's law: 200 checkouts a second holding a connection for 2 s need 400 connections; for 20 ms, 4")
    void littlesLaw() {
        assertThat(PoolSizing.connectionsInUse(200, Duration.ofSeconds(2))).isEqualTo(400);
        assertThat(PoolSizing.connectionsInUse(200, Duration.ofMillis(20))).isEqualTo(4);
        assertThat(PoolSizing.connectionsInUse(50, Duration.ofMillis(30))).as("1.5 rounds up").isEqualTo(2);
    }

    @Test
    @DisplayName("Budget: max_connections 100 with 3 reserved leaves 97; 4 instances may have 24 each, so 3 instances of 200 cannot fit")
    void connectionBudget() {
        int available = PoolSizing.availableToApplication(100, 3, 0);

        assertThat(available).isEqualTo(97);
        assertThat(PoolSizing.maxPoolSizePerInstance(available, 4)).isEqualTo(24);
        assertThat(PoolSizing.maxPoolSizePerInstance(available, 3)).as("per instance, with 3 instances").isEqualTo(32).isLessThan(200);
        assertThat(PoolSizing.availableToApplication(20, 3, 2)).as("Postgres 16+ reserved_connections count too").isEqualTo(15);
    }
}
