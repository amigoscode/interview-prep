package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.virtualthreads.support.IntegrationTest;
import com.amigoscode.virtualthreads.support.Searches;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * Task 5. Virtual threads on. The airline allows 5 calls at once (the stub refuses the 6th, like the
 * real one answers 429), and the application is configured with fares.max-airline-calls=5.
 */
@Tag("task5")
@TestPropertySource(properties = {"spring.threads.virtual.enabled=true", "fares.max-airline-calls=5"})
class AirlineLimitIT extends IntegrationTest {

    private static final int LIMIT = 5;
    private static final int SEARCHES = 15;

    @BeforeEach
    void theAirlineAllowsFive() {
        airline.refuseAbove(LIMIT);
    }

    @Test
    @DisplayName("Airline limit: 15 searches at once, the airline allows 5: it never has more than 5 calls in progress")
    void neverMoreThanFiveAtTheAirline() {
        sendFifteenAndRelease();

        assertThat(airline.peak())
                .withFailMessage("The airline had %d calls in progress at the same moment. It allows %d.", airline.peak(), LIMIT)
                .isLessThanOrEqualTo(LIMIT);
    }

    @Test
    @DisplayName("Airline limit: all 15 get a fare. A search over the limit waits for a free slot instead of failing")
    void everySearchGetsAFare() {
        List<Searches.Reply> replies = sendFifteenAndRelease();

        assertThat(Searches.failures(replies)).as("failed searches").isEmpty();
    }

    @Test
    @DisplayName("Airline limit: the airline is called on the request's own virtual thread, not handed to a thread pool")
    void calledOnTheRequestThread() {
        for (int i = 0; i < 3; i++) {
            assertThat(Searches.send(port, Searches.SEARCH, Duration.ofSeconds(30)).status()).isEqualTo(200);
        }

        assertThat(airline.fromOtherThreads()).as("airline calls made by a thread that is not the request's thread").isZero();
        assertThat(airline.fromVirtualThreads()).as("airline calls made from a virtual thread").isEqualTo(3);
    }

    @Test
    @DisplayName("Airline limit: a failed airline call gives its slot back. After 5 failures in a row, the next 5 searches still get a fare")
    void aFailedCallGivesItsSlotBack() {
        airline.failNext(LIMIT);
        for (int i = 0; i < LIMIT; i++) {
            assertThat(Searches.send(port, Searches.SEARCH, Duration.ofSeconds(10)).status()).as("a search while the airline is down").isEqualTo(502);
        }

        List<Searches.Reply> replies = Searches.start(port, LIMIT, Searches.SEARCH, Duration.ofSeconds(10)).finish();

        assertThat(Searches.failures(replies)).as("searches after the airline came back").isEmpty();
    }

    /**
     * Sends 15 searches and holds the airline until either all 15 got there (nothing limits them), or
     * exactly 5 got there and the other 10 are in flight and stay where they are: waiting for a slot.
     */
    private List<Searches.Reply> sendFifteenAndRelease() {
        airline.holdEveryCall();
        Searches searches = Searches.start(port, SEARCHES);
        waitUntilSteady(Duration.ofMillis(300), () -> airline.arrivals() == SEARCHES
                || (airline.arrivals() == LIMIT && inFlight.current() == SEARCHES));
        airline.release();
        return searches.finish();
    }
}
