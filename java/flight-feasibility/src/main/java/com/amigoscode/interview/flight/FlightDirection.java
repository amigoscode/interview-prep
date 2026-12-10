package com.amigoscode.interview.flight;

/**
 * Task 12. Which way a flight sets off along its great circle.
 *
 * <p>"Travelling west" means the shortest route from departure to arrival has a westward component:
 * the longitude difference, normalised into (-180, 180], is negative. That is exactly the sign of
 * the east-west part of the initial great-circle bearing, so the two hints in the task agree.
 *
 * <p>The naive test, {@code arrival.longitude() < departure.longitude()}, is wrong whenever the
 * route crosses the antimeridian: Tokyo (139.65) to Los Angeles (-118.24) has a smaller arrival
 * longitude but flies east over the Pacific.
 *
 * <p>Deliberate edge cases:
 * <ul>
 *   <li>Same meridian (due north or south): not westbound, there is no westward movement.</li>
 *   <li>Exactly 180 degrees apart: both ways round are the same length; normalising to +180 calls
 *       it east. Picked for determinism, not because it is more right.</li>
 *   <li>Either end at a pole: longitude is meaningless there (from a pole every direction is south,
 *       towards one every direction is north), so not westbound.</li>
 * </ul>
 */
public final class FlightDirection {

    private FlightDirection() {
    }

    public static boolean isWestbound(Coordinates departure, Coordinates arrival) {
        if (departure.isPole() || arrival.isPole()) {
            return false;
        }
        return normalisedLongitudeDelta(departure.longitude(), arrival.longitude()) < 0;
    }

    /** {@code to - from}, moved into (-180, 180] by adding or subtracting a full turn. */
    static double normalisedLongitudeDelta(double from, double to) {
        double delta = to - from;
        if (delta > 180) {
            delta -= 360;
        } else if (delta <= -180) {
            delta += 360;
        }
        return delta;
    }
}
