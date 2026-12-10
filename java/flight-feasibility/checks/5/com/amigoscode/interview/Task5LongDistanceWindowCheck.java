package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;

/**
 * Task 5: Implement the Long-Distance Take-Off Window Rule. Run with: ./mvnw test -Dcheck=5
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task5LongDistanceWindowCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @ParameterizedTest
    @ValueSource(strings = {"06:01", "10:00", "13:59"})
    void aFlightOver9000KmMayTakeOffInsideTheWindow(String time) {
        assertFeasible(api.assess(eastbound(KM_9_062).at(time)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"05:59", "14:01", "20:00"})
    void aFlightOver9000KmMayNotTakeOffOutsideTheWindow(String time) {
        assertInfeasible(api.assess(eastbound(KM_9_062).at(time)), 1);
    }

    @Test
    void aFlightUnder9000KmMayTakeOffAnyTime() {
        assertFeasible(api.assess(eastbound(KM_8_951).at("05:59")));
        assertFeasible(api.assess(eastbound(KM_8_951).at("20:00")));
    }

    /** Task 3's "a flight breaking two rules produces two messages": it needs a second rule. */
    @Test
    void aFlightBreakingTheRangeAndTheWindowGetsTwoMessages() {
        assertInfeasible(api.assess(eastbound(KM_9_062).passengers(200).at("20:00")), 2);
    }
}
