package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.virtualthreads.support.IntegrationTest;
import com.amigoscode.virtualthreads.support.Searches;
import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 2. The application exactly as application.properties configures it. The airline stub holds
 * every call at a gate; the test waits until every request is either being served or queued in
 * Tomcat, then counts.
 */
@Tag("task2")
class VirtualThreadsIT extends IntegrationTest {

    private static final int SEARCHES = 50;

    @Test
    @DisplayName("Virtual threads: 50 slow searches are all in flight at the same moment. Tomcat's limit of 20 threads no longer applies")
    void allFiftyInFlight() {
        airline.holdEveryCall();

        Searches searches = Searches.start(port, SEARCHES);
        waitUntilSteady(Duration.ofMillis(200), () -> inFlight.current() + server.queued() == SEARCHES);
        int inFlightNow = inFlight.current();
        int queuedNow = server.queued();

        airline.release();
        searches.finish();
        assertThat(inFlightNow)
                .withFailMessage("Only %d of %d searches were in flight; %d waited in Tomcat's queue for a free thread.",
                        inFlightNow, SEARCHES, queuedNow)
                .isEqualTo(SEARCHES);
    }

    @Test
    @DisplayName("Virtual threads: every request is served by a virtual thread")
    void servedByVirtualThreads() {
        for (int i = 0; i < 5; i++) {
            assertThat(Searches.send(port, Searches.SEARCH, Duration.ofSeconds(30)).status()).isEqualTo(200);
        }

        assertThat(inFlight.servedByPlatformThreads())
                .withFailMessage("%d of 5 requests were served by platform threads: %s",
                        inFlight.servedByPlatformThreads(), inFlight.threadNames())
                .isZero();
        assertThat(inFlight.servedByVirtualThreads()).as("requests served by virtual threads").isEqualTo(5);
    }

    @Test
    @DisplayName("Virtual threads: the 50 request threads run on a few carrier threads, platform threads of a ForkJoinPool, fewer than 50")
    void aFewCarrierThreads() {
        airline.holdEveryCall();

        Searches searches = Searches.start(port, SEARCHES);
        waitUntilSteady(Duration.ofMillis(200), () -> inFlight.current() + server.queued() == SEARCHES);
        airline.release();
        searches.finish();

        Set<String> carriers = inFlight.carriers();
        assertThat(carriers)
                .withFailMessage("No carrier threads: the requests were served by platform threads, which run on their own OS thread.")
                .isNotEmpty();
        assertThat(carriers).as("carrier threads").allSatisfy(carrier -> assertThat(carrier).startsWith("ForkJoinPool"));
        assertThat(carriers.size()).as("carrier threads under %d virtual threads", SEARCHES).isLessThan(SEARCHES);
    }
}
