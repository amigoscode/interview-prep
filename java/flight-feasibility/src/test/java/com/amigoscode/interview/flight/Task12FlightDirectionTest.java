package com.amigoscode.interview.flight;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** Task 12: "travelling west" by the shortest way round, not by comparing raw longitudes. */
class Task12FlightDirectionTest {

    static final Coordinates BARCELONA = new Coordinates(41.3851, 2.1734);
    static final Coordinates LONDON = new Coordinates(51.5074, -0.1278);
    static final Coordinates TOKYO = new Coordinates(35.6762, 139.6503);
    static final Coordinates LOS_ANGELES = new Coordinates(34.0522, -118.2437);
    static final Coordinates NEW_YORK = new Coordinates(40.7128, -74.0060);

    @Test
    void tokyoToLosAngelesIsNotWestboundItCrossesThePacificEastwards() {
        assertThat(FlightDirection.isWestbound(TOKYO, LOS_ANGELES)).isFalse();
    }

    @Test
    void losAngelesToTokyoIsWestbound() {
        assertThat(FlightDirection.isWestbound(LOS_ANGELES, TOKYO)).isTrue();
    }

    @Test
    void barcelonaToLondonIsWestbound() {
        assertThat(FlightDirection.isWestbound(BARCELONA, LONDON)).isTrue();
        assertThat(FlightDirection.isWestbound(LONDON, BARCELONA)).isFalse();
    }

    @Test
    void londonToNewYorkIsWestbound() {
        assertThat(FlightDirection.isWestbound(LONDON, NEW_YORK)).isTrue();
    }

    @Test
    void dueNorthOrSouthIsNotWestbound() {
        assertThat(FlightDirection.isWestbound(BARCELONA, new Coordinates(10, BARCELONA.longitude()))).isFalse();
        assertThat(FlightDirection.isWestbound(new Coordinates(10, BARCELONA.longitude()), BARCELONA)).isFalse();
    }

    @Test
    void exactlyHalfwayRoundIsCalledEastForDeterminism() {
        assertThat(FlightDirection.isWestbound(new Coordinates(0, 0), new Coordinates(0, 180))).isFalse();
        assertThat(FlightDirection.isWestbound(new Coordinates(0, 90), new Coordinates(0, -90))).isFalse();
    }

    @Test
    void aFlightFromOrToAPoleIsNotWestbound() {
        assertThat(FlightDirection.isWestbound(new Coordinates(90, 50), new Coordinates(0, 10))).isFalse();
        assertThat(FlightDirection.isWestbound(new Coordinates(0, 10), new Coordinates(-90, -50))).isFalse();
    }

    @ParameterizedTest(name = "{0} -> {1} normalises to {2}")
    @CsvSource({
            "0,    10,    10",
            "10,   0,     -10",
            "170,  -170,  20",
            "-170, 170,   -20",
            "139.65, -118.24, 102.11",
            "-118.24, 139.65, -102.11",
            "0,    180,   180",
            "180,  0,     180",
            "-180, 180,   0",
            "180,  -180,  0"})
    void theLongitudeDifferenceIsNormalisedIntoMinus180To180(double from, double to, double expected) {
        double normalised = FlightDirection.normalisedLongitudeDelta(from, to);

        assertThat(normalised).isCloseTo(expected, within(1e-9));
        assertThat(normalised).isGreaterThan(-180).isLessThanOrEqualTo(180);
    }
}
