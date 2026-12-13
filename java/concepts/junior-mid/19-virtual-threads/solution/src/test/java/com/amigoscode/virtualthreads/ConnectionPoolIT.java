package com.amigoscode.virtualthreads;

import static org.assertj.core.api.Assertions.assertThat;

import com.amigoscode.virtualthreads.support.OnVirtualThreads;
import com.amigoscode.virtualthreads.support.Searches;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Task 4. Virtual threads on, a pool of 10 connections that gives up after 500 ms. The airline stub
 * holds every call at a gate. The test waits until every search has either reached the airline or
 * already failed, then looks.
 */
@Tag("task4")
class ConnectionPoolIT extends OnVirtualThreads {

    private static final int SEARCHES = 30;

    @Test
    @DisplayName("Pool: while 30 searches wait for the airline, none of them is holding a database connection")
    void noConnectionHeldWhileWaitingForTheAirline() {
        airline.holdEveryCall();

        Searches searches = Searches.start(port, SEARCHES);
        waitUntil(() -> airline.arrivals() + searches.failed() == SEARCHES);
        int held = pool().getActiveConnections();
        int atTheAirline = airline.arrivals();

        airline.release();
        searches.finish();
        assertThat(held)
                .withFailMessage("%d of the pool's 10 connections were held by the %d searches that were waiting for the airline.",
                        held, atTheAirline)
                .isZero();
    }

    @Test
    @DisplayName("Pool: 30 searches at the same moment, a pool of 10 connections: every search gets a fare, none times out waiting for a connection")
    void nobodyTimesOutWaitingForAConnection() {
        airline.holdEveryCall();

        Searches searches = Searches.start(port, SEARCHES);
        waitUntil(() -> airline.arrivals() + searches.failed() == SEARCHES);

        airline.release();
        List<Searches.Reply> replies = searches.finish();
        assertThat(Searches.failures(replies)).as("failed searches").isEmpty();
    }

    @Test
    @DisplayName("Pool: every search is still saved, with its price and the thread that served it")
    void everySearchIsSaved() {
        Searches.Reply reply = Searches.send(port, Searches.SEARCH, Duration.ofSeconds(30));

        assertThat(reply.status()).as("answer to the search: " + reply.body()).isEqualTo(200);
        List<Map<String, Object>> rows = jdbc.queryForList("select route, airline, price, currency, served_by, virtual from fare_search");
        assertThat(rows).as("rows in fare_search").hasSize(1);
        assertThat(rows.getFirst().get("route")).isEqualTo("LHR-JFK");
        assertThat(rows.getFirst().get("price").toString()).as("price of 412.50 US dollars in pounds").isEqualTo("325.88");
        assertThat(rows.getFirst().get("currency")).isEqualTo("GBP");
        assertThat(reply.body()).contains("\"servedBy\":\"" + rows.getFirst().get("served_by") + "\"");
        assertThat(rows.getFirst().get("virtual")).isEqualTo(true);
    }
}
