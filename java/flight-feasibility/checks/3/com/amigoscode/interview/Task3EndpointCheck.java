package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 3: Wire Up the Endpoint. Run with: ./mvnw test -Dcheck=3
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task3EndpointCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @Test
    void theReadmeExampleIsFeasible() {
        Response response = api.assess(flight().set("takeOffTime", "10:30").passengers(180)
                .from(BARCELONA_LAT, BARCELONA_LON).to(LONDON_LAT, LONDON_LON));

        assertFeasible(response);
        assertThat(response.contentType()).startsWith("application/json");
    }

    @Test
    void anInfeasibleFlightIsStill200WithOneMessage() {
        assertInfeasible(api.assess(eastbound(KM_8_062).passengers(200)), 1);
    }
}
