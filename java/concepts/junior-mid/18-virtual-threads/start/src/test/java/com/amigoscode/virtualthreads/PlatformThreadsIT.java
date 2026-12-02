package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.virtualthreads.support.OnPlatformThreads;
import com.amigoscode.virtualthreads.support.Searches;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 1. These tests pass on purpose: they pin down the thread-per-request ceiling. The airline
 * stub holds every call at a gate, so the test decides when the slow call ends. Nothing is left to
 * timing: the test waits until every request is either being served or queued, then counts.
 */
@Tag("task1")
class PlatformThreadsIT extends OnPlatformThreads {

    @Test
    @DisplayName("Platform threads: 30 slow searches, Tomcat has 20 threads: 20 are in flight, the other 10 wait in Tomcat's queue")
    void twentyInFlightTenQueued() {
        airline.holdEveryCall();

        Searches searches = Searches.start(port, 30);
        waitUntilSteady(Duration.ofMillis(200), () -> inFlight.current() + server.queued() == 30);

        assertThat(inFlight.current()).as("searches in flight").isEqualTo(20);
        assertThat(server.queued()).as("searches waiting in Tomcat's queue").isEqualTo(10);

        airline.release();
        List<Searches.Reply> replies = searches.finish();
        assertThat(Searches.failures(replies)).as("failed searches").isEmpty();
        assertThat(inFlight.peak()).as("most searches in flight at the same moment").isEqualTo(20);
    }

    @Test
    @DisplayName("Platform threads: while all 20 threads wait for the airline, even a fast GET /api/routes waits in the same queue")
    void aFastRequestWaitsBehindTheSlowOnes() {
        airline.holdEveryCall();
        Searches searches = Searches.start(port, 30);
        waitUntil(() -> inFlight.current() == 20 && server.queued() == 10);

        CompletableFuture<Searches.Reply> routes = CompletableFuture.supplyAsync(
                () -> Searches.send(port, "/api/routes", Duration.ofSeconds(30)));
        waitUntil(() -> server.queued() == 11);

        assertThat(routes).as("GET /api/routes, while every Tomcat thread is waiting for the airline").isNotDone();

        airline.release();
        assertThat(routes.join().status()).as("GET /api/routes once the threads are free").isEqualTo(200);
        searches.finish();
    }
}
