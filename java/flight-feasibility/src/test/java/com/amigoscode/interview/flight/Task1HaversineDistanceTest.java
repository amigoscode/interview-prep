package com.amigoscode.interview.flight;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

/** Task 1: the Haversine distance, against known distances. */
class Task1HaversineDistanceTest {

    static final Coordinates BARCELONA = new Coordinates(41.3851, 2.1734);
    static final Coordinates LONDON = new Coordinates(51.5074, -0.1278);
    static final Coordinates SYDNEY = new Coordinates(-33.8688, 151.2093);

    final HaversineDistanceCalculator calculator = new HaversineDistanceCalculator();

    @Test
    void barcelonaToLondonIsAbout1139Km() {
        assertThat(calculator.distanceKm(BARCELONA, LONDON)).isCloseTo(1_139.1, within(0.5));
    }

    @Test
    void barcelonaToSydneyIsAbout17180Km() {
        assertThat(calculator.distanceKm(BARCELONA, SYDNEY)).isCloseTo(17_180.2, within(0.5));
    }

    @Test
    void theSamePointIsZeroKmApart() {
        assertThat(calculator.distanceKm(LONDON, LONDON)).isZero();
    }

    @Test
    void distanceIsTheSameBothWays() {
        assertThat(calculator.distanceKm(SYDNEY, BARCELONA)).isEqualTo(calculator.distanceKm(BARCELONA, SYDNEY));
    }

    @Test
    void oneDegreeOfLongitudeOnTheEquatorIsRadiusTimesOneDegreeInRadians() {
        double expected = 6_371.0 * Math.toRadians(1);

        assertThat(calculator.distanceKm(new Coordinates(0, 0), new Coordinates(0, 1))).isCloseTo(expected, within(1e-9));
    }

    @Test
    void oneDegreeOfLatitudeIsTheSameAnywhereOnAMeridian() {
        double nearEquator = calculator.distanceKm(new Coordinates(0, 30), new Coordinates(1, 30));
        double nearPole = calculator.distanceKm(new Coordinates(88, 30), new Coordinates(89, 30));

        assertThat(nearPole).isCloseTo(nearEquator, within(1e-6));
    }

    @Test
    void antipodalPointsAreHalfTheCircumferenceApartAndNotNaN() {
        double halfCircumference = Math.PI * 6_371.0;

        // asin is ill-conditioned next to 1, so a few metres of rounding is expected here.
        assertThat(calculator.distanceKm(new Coordinates(10, 20), new Coordinates(-10, -160)))
                .isCloseTo(halfCircumference, within(0.01));
        assertThat(calculator.distanceKm(new Coordinates(90, 0), new Coordinates(-90, 0)))
                .isCloseTo(halfCircumference, within(1e-6));
    }

    @Test
    void crossingTheAntimeridianTakesTheShortWayRound() {
        // 179.5 E to 179.5 W is one degree apart, not 359.
        assertThat(calculator.distanceKm(new Coordinates(0, 179.5), new Coordinates(0, -179.5)))
                .isCloseTo(6_371.0 * Math.toRadians(1), within(1e-6));
    }

    @Test
    void coordinatesOutsideTheEarthAreRejected() {
        assertThatThrownBy(() -> new Coordinates(90.1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinates(-90.1, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinates(0, 180.1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinates(0, -180.1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinates(Double.NaN, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Coordinates(0, Double.POSITIVE_INFINITY)).isInstanceOf(IllegalArgumentException.class);
    }
}
