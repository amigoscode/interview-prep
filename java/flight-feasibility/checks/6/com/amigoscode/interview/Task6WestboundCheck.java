package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;

/**
 * Task 6: Implement the Westbound Rule. Run with: ./mvnw test -Dcheck=6
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task6WestboundCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @Test
    void aShortWestboundFlightBefore1500IsFeasible() {
        assertFeasible(api.assess(westbound(KM_2_947).at("14:59")));
    }

    @Test
    void aWestboundFlightAfter1500IsNot() {
        assertInfeasible(api.assess(westbound(KM_2_947).at("15:01")), 1);
        assertInfeasible(api.assess(westbound(KM_2_947).at("20:00")), 1);
    }

    @Test
    void aWestboundFlightOver3000KmIsNot() {
        assertInfeasible(api.assess(westbound(KM_3_058).at("10:00")), 1);
    }

    @Test
    void aWestboundFlightBreakingBothConditionsGetsTwoMessages() {
        assertInfeasible(api.assess(westbound(KM_3_058).at("16:00")), 2);
    }

    @Test
    void barcelonaToLondonIsWestbound() {
        Flight barcelonaToLondon = flight().from(BARCELONA_LAT, BARCELONA_LON).to(LONDON_LAT, LONDON_LON);

        assertFeasible(api.assess(barcelonaToLondon.at("10:00")));
        assertInfeasible(api.assess(barcelonaToLondon.at("16:00")), 1);
    }

    @Test
    void eastboundFlightsAreNotAffected() {
        assertFeasible(api.assess(eastbound(KM_3_058).at("16:00")));
        assertFeasible(api.assess(eastbound(KM_7_950).at("20:00")));
        assertFeasible(api.assess(flight().from(LONDON_LAT, LONDON_LON).to(BARCELONA_LAT, BARCELONA_LON).at("16:00")));
    }

    @Test
    void aFlightBreakingEveryRuleGetsAMessagePerBrokenCondition() {
        // 9,062 km west with 200 passengers at 16:00: range, long-distance window, too late, too far.
        assertInfeasible(api.assess(westbound(KM_9_062).passengers(200).at("16:00")), 4);
    }
}
