package com.amigoscode.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.ratelimit.ratelimit.InMemoryFixedWindow;
import com.amigoscode.ratelimit.support.Calls;
import com.amigoscode.ratelimit.support.TestClock;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Task 2. Unit tests: no Spring, no Redis. The clock is a test clock, so no test waits a minute. */
@Tag("task2")
class InMemoryLimiterTest {

    private final TestClock clock = new TestClock();

    @Test
    @DisplayName("In memory: 150 requests at once from one key on one instance: exactly 100 served, 50 rejected")
    void oneInstanceKeepsTheLimit() {
        InMemoryFixedWindow limiter = new InMemoryFixedWindow(clock);

        Calls.Tally tally = Calls.atOnce(limiter, "key-a", Calls.FREE, 150);

        assertThat(tally.allowed()).as("served").isEqualTo(100);
        assertThat(tally.rejected()).as("rejected").isEqualTo(50);
    }

    @Test
    @DisplayName("In memory: when the clock reaches the next minute, the key gets a fresh 100")
    void nextWindowStartsAgain() {
        InMemoryFixedWindow limiter = new InMemoryFixedWindow(clock);
        clock.at(10);
        Calls.inTurn(limiter, "key-a", Calls.FREE, 120);

        clock.at(60);
        Calls.Tally nextMinute = Calls.inTurn(limiter, "key-a", Calls.FREE, 120);

        assertThat(nextMinute.allowed()).as("served in the next minute").isEqualTo(100);
    }

    @Test
    @DisplayName("In memory: keys are counted separately: key B is served while key A is over its limit")
    void keysAreSeparate() {
        InMemoryFixedWindow limiter = new InMemoryFixedWindow(clock);
        Calls.Tally keyA = Calls.inTurn(limiter, "key-a", Calls.FREE, 150);

        Calls.Tally keyB = Calls.inTurn(limiter, "key-b", Calls.FREE, 10);

        assertThat(keyA.rejected()).as("key A rejected").isEqualTo(50);
        assertThat(keyB.allowed()).as("key B served").isEqualTo(10);
    }

    @Test
    @DisplayName("In memory, 3 instances behind a load balancer: a limit of 100 becomes 300 (this documents why it is not enough)")
    void threeInstancesHandOutThreeTimesTheLimit() {
        // Three instances of the application: three JVMs, three maps, one clock.
        List<InMemoryFixedWindow> instances = List.of(
                new InMemoryFixedWindow(clock), new InMemoryFixedWindow(clock), new InMemoryFixedWindow(clock));

        Calls.Tally tally = Calls.atOnce(instances, "key-a", Calls.FREE, 450);

        assertThat(tally.allowed()).as("served by 3 instances with a limit of 100").isEqualTo(300);
    }
}
