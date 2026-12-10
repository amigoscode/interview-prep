package com.amigoscode.interview;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import static com.amigoscode.interview.CheckFlightApi.*;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Task 8: Add Input Validation. Run with: ./mvnw test -Dcheck=8
 *
 * <p>Calls POST /api/flights/feasibility over HTTP, so it needs the endpoint from Task 3.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class Task8ValidationCheck {

    @Value("${local.server.port}")
    int port;

    CheckFlightApi api;

    @BeforeEach
    void setUp() {
        api = new CheckFlightApi(port);
    }

    @ParameterizedTest
    @ValueSource(strings = {"flightNumber", "takeOffTime", "passengers", "departureLatitude",
            "departureLongitude", "arrivalLatitude", "arrivalLongitude"})
    void everyFieldIsRequired(String field) {
        assertBadRequestNaming(api.assess(flight().without(field)), field);
        assertBadRequestNaming(api.assess(flight().raw(field, "null")), field);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void aBlankFlightNumberIsRejected(String flightNumber) {
        assertBadRequestNaming(api.assess(flight().set("flightNumber", flightNumber)), "flightNumber");
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void passengersMustBePositive(int passengers) {
        assertBadRequestNaming(api.assess(flight().passengers(passengers)), "passengers");
    }

    @Test
    void onePassengerIsEnough() {
        assertFeasible(api.assess(flight().passengers(1)));
    }

    @Test
    void latitudesOutsidePlusOrMinus90AreRejected() {
        assertBadRequestNaming(api.assess(flight().set("departureLatitude", 90.5)), "departureLatitude");
        assertBadRequestNaming(api.assess(flight().set("departureLatitude", 500)), "departureLatitude");
        assertBadRequestNaming(api.assess(flight().set("arrivalLatitude", -90.5)), "arrivalLatitude");
    }

    @Test
    void longitudesOutsidePlusOrMinus180AreRejected() {
        assertBadRequestNaming(api.assess(flight().set("departureLongitude", 180.5)), "departureLongitude");
        assertBadRequestNaming(api.assess(flight().set("arrivalLongitude", -180.5)), "arrivalLongitude");
    }

    @Test
    void theLimitsThemselvesAreValidCoordinates() {
        assertThat(api.assess(flight().set("departureLatitude", 90)).status()).isEqualTo(200);
        assertThat(api.assess(flight().set("arrivalLatitude", -90)).status()).isEqualTo(200);
        assertThat(api.assess(flight().set("departureLongitude", -180)).status()).isEqualTo(200);
        assertThat(api.assess(flight().set("arrivalLongitude", 180)).status()).isEqualTo(200);
    }

    @Test
    void everyProblemIsReportedAtOnce() {
        Response response = api.assess(flight().set("flightNumber", " ").passengers(0)
                .set("departureLatitude", 500).without("takeOffTime"));

        assertBadRequestNaming(response, "flightNumber", "passengers", "departureLatitude", "takeOffTime");
    }

    @Test
    void anEmptyObjectReportsEveryField() {
        assertBadRequestNaming(api.post("{}"), "flightNumber", "takeOffTime", "passengers",
                "departureLatitude", "departureLongitude", "arrivalLatitude", "arrivalLongitude");
    }

    @Test
    void aValidButInfeasibleFlightIsStill200() {
        assertInfeasible(api.assess(eastbound(KM_8_062).passengers(200)), 1);
    }

    /** A 400 whose body names every invalid field by its JSON name. */
    static void assertBadRequestNaming(Response response, String... fields) {
        assertThat(response.status()).as(response.body()).isEqualTo(400);
        assertThat(response.body()).contains(fields);
    }
}
