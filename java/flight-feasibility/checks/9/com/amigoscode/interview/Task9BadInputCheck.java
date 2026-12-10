package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 9: Separate Bad Requests from Infeasible Flights. Run with: ./mvnw test -Dcheck=9
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task9BadInputCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @Test
    void anImpossibleTimeIs400NotA500() {
        assertCleanBadRequest(api.assess(flight().set("takeOffTime", "25:99")));
    }

    @Test
    void aWronglyTypedNumberIs400() {
        assertCleanBadRequest(api.assess(flight().set("passengers", "many")));
        assertCleanBadRequest(api.assess(flight().raw("departureLatitude", "true")));
    }

    @Test
    void aTruncatedBodyIs400() {
        assertCleanBadRequest(api.post("{\"flightNumber\":\"IB2570\",\"takeOff"));
    }

    @Test
    void anEmptyBodyIs400() {
        assertCleanBadRequest(api.post(""));
    }

    @Test
    void aBodyThatIsNotAnObjectIs400() {
        assertCleanBadRequest(api.post("[]"));
        assertCleanBadRequest(api.post("\"IB2570\""));
    }

    /** Spring's own answer; a catch-all exception handler tends to turn it into something else. */
    @Test
    void aWrongContentTypeIs415() {
        assertThat(api.post("x", "Content-Type", "text/plain").status()).isEqualTo(415);
    }

    @Test
    void anInfeasibleFlightIsStill200() {
        assertInfeasible(api.assess(eastbound(KM_8_062).passengers(200)), 1);
    }

    /** A 400 with a JSON body and no stack trace in it. */
    static void assertCleanBadRequest(Response response) {
        assertThat(response.status()).as(response.body()).isEqualTo(400);
        assertThat(response.contentType()).contains("json");
        assertThat(response.body()).doesNotContain("\tat ", "\"trace\"");
    }
}
