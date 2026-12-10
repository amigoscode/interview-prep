package com.amigoscode.interview.flight;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;
import static org.assertj.core.api.Assertions.withinPercentage;

/**
 * Task 1: Calculate the Flight Distance. Run with: ./mvnw test -Dcheck=1
 *
 * <p>Calls {@code new HaversineDistanceCalculator().distanceKm(from, to)} with
 * {@code new Coordinates(latitude, longitude)}, both in this package. Earth radius 6,371 km;
 * distances must be within 0.1%.
 */
class Task1HaversineDistanceCheck {

    static final double EARTH_RADIUS_KM = 6_371.0;

    static final Coordinates BARCELONA = new Coordinates(41.3851, 2.1734);
    static final Coordinates LONDON = new Coordinates(51.5074, -0.1278);
    static final Coordinates SYDNEY = new Coordinates(-33.8688, 151.2093);

    final HaversineDistanceCalculator calculator = new HaversineDistanceCalculator();

    @Test
    void barcelonaToLondonIsAbout1139Km() {
        assertThat(calculator.distanceKm(BARCELONA, LONDON)).isCloseTo(1_139.1, withinPercentage(0.1));
    }

    @Test
    void barcelonaToSydneyIsAbout17180Km() {
        assertThat(calculator.distanceKm(BARCELONA, SYDNEY)).isCloseTo(17_180.2, withinPercentage(0.1));
    }

    @Test
    void theSamePointIsZeroKmApart() {
        assertThat(calculator.distanceKm(LONDON, LONDON)).isCloseTo(0.0, within(1e-9));
    }

    @Test
    void distanceIsTheSameBothWays() {
        assertThat(calculator.distanceKm(SYDNEY, BARCELONA))
                .isCloseTo(calculator.distanceKm(BARCELONA, SYDNEY), within(1e-6));
    }

    @Test
    void oneDegreeOfLongitudeOnTheEquatorIsRadiusTimesOneDegreeInRadians() {
        assertThat(calculator.distanceKm(new Coordinates(0, 0), new Coordinates(0, 1)))
                .isCloseTo(EARTH_RADIUS_KM * Math.toRadians(1), withinPercentage(0.1));
    }

    @Test
    void oneDegreeOfLatitudeIsTheSameAnywhereOnAMeridian() {
        double nearEquator = calculator.distanceKm(new Coordinates(0, 30), new Coordinates(1, 30));
        double nearPole = calculator.distanceKm(new Coordinates(88, 30), new Coordinates(89, 30));

        assertThat(nearPole).isCloseTo(nearEquator, withinPercentage(0.1));
    }

    /** Rounding can push the Haversine term a hair above 1 here, and asin of that is NaN. */
    @Test
    void antipodalPointsAreHalfTheCircumferenceApartAndNotNaN() {
        double halfCircumference = Math.PI * EARTH_RADIUS_KM;

        assertThat(calculator.distanceKm(new Coordinates(10, 20), new Coordinates(-10, -160)))
                .isCloseTo(halfCircumference, withinPercentage(0.1));
        assertThat(calculator.distanceKm(new Coordinates(90, 0), new Coordinates(-90, 0)))
                .isCloseTo(halfCircumference, withinPercentage(0.1));
    }

    @Test
    void crossingTheAntimeridianTakesTheShortWayRound() {
        // 179.5 E to 179.5 W is one degree apart, not 359.
        assertThat(calculator.distanceKm(new Coordinates(0, 179.5), new Coordinates(0, -179.5)))
                .isCloseTo(EARTH_RADIUS_KM * Math.toRadians(1), withinPercentage(0.1));
    }
}
