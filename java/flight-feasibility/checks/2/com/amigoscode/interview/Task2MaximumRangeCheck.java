package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;

/**
 * Task 2: Implement the Maximum Flight Range Rule. Run with: ./mvnw test -Dcheck=2
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task2MaximumRangeCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @Test
    void upTo150PassengersMayFlyJustUnder12000Km() {
        assertFeasible(api.assess(eastbound(KM_11_953).passengers(150).at("08:00")));
    }

    @Test
    void upTo150PassengersMayNotFlyOver12000Km() {
        assertInfeasible(api.assess(eastbound(KM_12_065).passengers(150).at("08:00")), 1);
    }

    @Test
    void exactly150PassengersIsInThe12000KmBandNotThe8000KmBand() {
        assertFeasible(api.assess(eastbound(KM_8_062).passengers(150)));
    }

    @Test
    void onePassengerIsInThe12000KmBand() {
        assertFeasible(api.assess(eastbound(KM_11_953).passengers(1).at("08:00")));
    }

    @Test
    void over150PassengersMayFlyJustUnder8000Km() {
        assertFeasible(api.assess(eastbound(KM_7_950).passengers(151)));
    }

    @Test
    void over150PassengersMayNotFlyOver8000Km() {
        assertInfeasible(api.assess(eastbound(KM_8_062).passengers(151)), 1);
        assertInfeasible(api.assess(eastbound(KM_8_062).passengers(300)), 1);
    }
}
