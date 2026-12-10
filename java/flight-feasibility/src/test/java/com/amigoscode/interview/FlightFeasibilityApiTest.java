package com.amigoscode.interview;

import com.amigoscode.interview.FlightApi.Flight;
import com.amigoscode.interview.FlightApi.Response;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.List;
import java.util.Map;

import static com.amigoscode.interview.FlightApi.KM_11_953;
import static com.amigoscode.interview.FlightApi.KM_12_065;
import static com.amigoscode.interview.FlightApi.KM_2_947;
import static com.amigoscode.interview.FlightApi.KM_3_058;
import static com.amigoscode.interview.FlightApi.KM_7_950;
import static com.amigoscode.interview.FlightApi.KM_8_062;
import static com.amigoscode.interview.FlightApi.KM_8_951;
import static com.amigoscode.interview.FlightApi.KM_9_062;
import static com.amigoscode.interview.FlightApi.eastbound;
import static com.amigoscode.interview.FlightApi.flight;
import static com.amigoscode.interview.FlightApi.westbound;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The brief's rules over real HTTP. Every flight here is at least 50 km and one minute away from a
 * limit, so these tests hold whichever way a boundary is read; the exact boundaries (what happens
 * at exactly 12,000 km or exactly 06:00) are pinned in the rule unit tests, where they can be hit.
 *
 * <p>Take-off times avoid 23:00-05:00 and eastbound flights over 10,000 km take off before 09:00,
 * so the tests still hold if one of Task 10's extra rules is switched on.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class FlightFeasibilityApiTest {

    static final double BARCELONA_LAT = 41.3851, BARCELONA_LON = 2.1734;
    static final double LONDON_LAT = 51.5074, LONDON_LON = -0.1278;
    static final double TOKYO_LAT = 35.6762, TOKYO_LON = 139.6503;
    static final double LOS_ANGELES_LAT = 34.0522, LOS_ANGELES_LON = -118.2437;

    @Value("${local.server.port}")
    int port;

    FlightApi api;

    @BeforeEach
    void setUp() {
        api = new FlightApi(port);
    }

    static void assertFeasible(Response response) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.feasible()).as(response.body()).isTrue();
        assertThat(response.feedback()).isEmpty();
    }

    static void assertInfeasible(Response response, int messages) {
        assertThat(response.status()).as(response.body()).isEqualTo(200);
        assertThat(response.feasible()).as(response.body()).isFalse();
        assertThat(response.feedback()).as(response.body()).hasSize(messages).allSatisfy(message -> assertThat(message).isNotBlank());
    }

    @Nested
    class Task2MaximumRange {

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

    @Nested
    class Task3Endpoint {

        @Test
        void theReadmeExampleIsFeasible() {
            Response response = api.assess(flight().set("takeOffTime", "10:30").passengers(180)
                    .from(BARCELONA_LAT, BARCELONA_LON).to(LONDON_LAT, LONDON_LON));

            assertFeasible(response);
            assertThat(response.contentType()).startsWith("application/json");
            assertThat(response.body()).contains("\"feedback\":[]");
        }

        @Test
        void anInfeasibleFlightIsStill200WithOneMessage() {
            assertInfeasible(api.assess(eastbound(KM_8_062).passengers(200)), 1);
        }

        @Test
        void theMessageShowsTheOffendingValues() {
            Response response = api.assess(eastbound(KM_8_062).passengers(200));

            assertThat(response.feedback().getFirst()).contains("8,061.6 km", "8,000 km", "200 passengers");
        }
    }

    @Nested
    class Task5LongDistanceTakeOffWindow {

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

    @Nested
    class Task6Westbound {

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

    @Nested
    class Task8Validation {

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
        void theErrorBodyIsAProblemDetailWithAMessagePerField() {
            Response response = api.assess(flight().set("flightNumber", " ").passengers(0));

            assertThat(response.contentType()).startsWith("application/problem+json");
            assertThat(response.<Integer>read("$.status")).isEqualTo(400);
            Map<String, String> errors = response.read("$.errors");
            assertThat(errors).containsOnlyKeys("flightNumber", "passengers");
        }

        @Test
        void aValidButInfeasibleFlightIsStill200() {
            assertInfeasible(api.assess(eastbound(KM_8_062).passengers(200)), 1);
        }

        static void assertBadRequestNaming(Response response, String... fields) {
            assertThat(response.status()).as(response.body()).isEqualTo(400);
            assertThat(response.body()).contains(fields);
        }
    }

    @Nested
    class Task9BadInput {

        @Test
        void anImpossibleTimeIs400NotA500() {
            Response response = api.assess(flight().set("takeOffTime", "25:99"));

            assertCleanBadRequest(response);
        }

        @Test
        void anImpossibleTimeNamesTheField() {
            Response response = api.assess(flight().set("takeOffTime", "25:99"));

            assertThat(response.<String>read("$.detail")).contains("takeOffTime");
            assertThat(response.<Map<String, String>>read("$.errors")).containsKey("takeOffTime");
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

        @Test
        void theParserMessageIsNotEchoed() {
            Response badValue = api.assess(flight().set("takeOffTime", "25:99"));
            Response truncated = api.post("{\"flightNumber\":\"IB2570\",\"takeOff");

            assertThat(badValue.body()).doesNotContain("jackson", "java.time", "Exception");
            assertThat(truncated.body()).doesNotContain("jackson", "parse error", "end-of-input", "Exception");
        }

        @Test
        void anInfeasibleFlightIsStill200() {
            assertInfeasible(api.assess(eastbound(KM_8_062).passengers(200)), 1);
        }

        @Test
        void aWrongContentTypeIs415() {
            Response response = api.post("x", "Content-Type", "text/plain");

            assertThat(response.status()).isEqualTo(415);
        }

        static void assertCleanBadRequest(Response response) {
            assertThat(response.status()).as(response.body()).isEqualTo(400);
            assertThat(response.contentType()).contains("json");
            assertThat(response.body()).doesNotContain("\tat ", "\"trace\"");
        }
    }

    @Nested
    class Task12TravellingWest {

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

    @Nested
    class Task13MachineReadableFeedback {

        static final Flight BREAKS_EVERY_RULE = westbound(KM_9_062).passengers(200).at("16:00");

        @Test
        void everyViolationHasAStableCodeInADeterministicOrder() {
            Response response = api.assess(BREAKS_EVERY_RULE);

            assertThat(response.<List<String>>read("$.violations[*].code")).containsExactly(
                    "MAX_RANGE_EXCEEDED",
                    "LONG_DISTANCE_TAKE_OFF_OUTSIDE_WINDOW",
                    "WESTBOUND_TAKE_OFF_TOO_LATE",
                    "WESTBOUND_DISTANCE_EXCEEDED");
        }

        @Test
        void theOrderIsTheSameOnEveryRequest() {
            String first = api.assess(BREAKS_EVERY_RULE).body();
            for (int i = 0; i < 5; i++) {
                assertThat(api.assess(BREAKS_EVERY_RULE).body()).isEqualTo(first);
            }
        }

        @Test
        void theChangeIsAdditiveFeedbackIsUnchanged() {
            Response response = api.assess(BREAKS_EVERY_RULE);

            assertThat(response.feedback()).hasSize(4);
            assertThat(response.feedback()).isEqualTo(response.<List<String>>read("$.violations[*].message"));
        }

        @Test
        void aFeasibleFlightHasNoViolations() {
            assertThat(api.assess(flight()).<List<Object>>read("$.violations")).isEmpty();
        }

        @Test
        void messagesFollowAcceptLanguageButCodesDoNot() {
            Response english = api.assess(BREAKS_EVERY_RULE);
            Response spanish = api.assess(BREAKS_EVERY_RULE, "Accept-Language", "es-ES");

            assertThat(spanish.<List<String>>read("$.violations[*].code"))
                    .isEqualTo(english.<List<String>>read("$.violations[*].code"));
            assertThat(spanish.feedback().get(2))
                    .isEqualTo("Los vuelos hacia el oeste deben despegar antes de las 15:00; este vuelo despega a las 16:00.");
            assertThat(english.feedback().get(2))
                    .isEqualTo("Westbound flights must take off before 15:00; this flight takes off at 16:00.");
        }

        @Test
        void anUnsupportedLanguageFallsBackToEnglish() {
            Response french = api.assess(BREAKS_EVERY_RULE, "Accept-Language", "fr");

            assertThat(french.feedback()).isEqualTo(api.assess(BREAKS_EVERY_RULE).feedback());
        }
    }
}
