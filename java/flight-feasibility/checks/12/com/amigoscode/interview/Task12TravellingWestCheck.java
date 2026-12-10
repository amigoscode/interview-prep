package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;

/**
 * Task 12: Define "Travelling West" Correctly. Run with: ./mvnw test -Dcheck=12
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task12TravellingWestCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @Test
    void tokyoToLosAngelesFliesEastAcrossThePacific() {
        // 8,819 km: far too long for a westbound flight, and 16:00 is too late for one.
        assertFeasible(api.assess(flight().from(TOKYO_LAT, TOKYO_LON).to(LOS_ANGELES_LAT, LOS_ANGELES_LON).at("16:00")));
    }

    @Test
    void losAngelesToTokyoFliesWestAcrossThePacific() {
        assertInfeasible(api.assess(flight().from(LOS_ANGELES_LAT, LOS_ANGELES_LON).to(TOKYO_LAT, TOKYO_LON).at("10:00")), 1);
    }

    @Test
    void barcelonaToLondonIsStillWestbound() {
        assertInfeasible(api.assess(flight().from(BARCELONA_LAT, BARCELONA_LON).to(LONDON_LAT, LONDON_LON).at("16:00")), 1);
    }

    @Test
    void dueSouthOnTheSameMeridianIsNotWestbound() {
        // 3,490 km due south at 16:00: too far and too late if it counted as westbound.
        assertFeasible(api.assess(flight().from(BARCELONA_LAT, BARCELONA_LON).to(10.0, BARCELONA_LON).at("16:00")));
    }
}
