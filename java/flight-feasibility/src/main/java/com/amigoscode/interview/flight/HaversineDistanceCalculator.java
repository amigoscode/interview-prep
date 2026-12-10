package com.amigoscode.interview.flight;

import org.springframework.stereotype.Component;

/**
 * Task 1. Great-circle distance with the Haversine formula, on a spherical Earth.
 *
 * <p>The Earth is an oblate spheroid, so a sphere is off by up to about 0.5% against the
 * ellipsoidal (Vincenty) distance, and a real flight never flies the exact great circle anyway
 * (airways, winds, holding). That error is far smaller than the gaps between the brief's limits,
 * so the brief's choice of Haversine is good enough here. It matters only for a flight within a
 * few kilometres of a limit, and no operator should plan to the last kilometre.
 */
@Component
public class HaversineDistanceCalculator {

    /** The Earth's mean radius (IUGG), in kilometres. */
    static final double EARTH_MEAN_RADIUS_KM = 6_371.0;

    public double distanceKm(Coordinates from, Coordinates to) {
        double fromLatitude = Math.toRadians(from.latitude());
        double toLatitude = Math.toRadians(to.latitude());
        double deltaLatitude = Math.toRadians(to.latitude() - from.latitude());
        double deltaLongitude = Math.toRadians(to.longitude() - from.longitude());

        double a = Math.pow(Math.sin(deltaLatitude / 2), 2)
                + Math.cos(fromLatitude) * Math.cos(toLatitude) * Math.pow(Math.sin(deltaLongitude / 2), 2);
        // Rounding can push a a hair above 1 for (nearly) antipodal points; asin(>1) is NaN.
        double centralAngle = 2 * Math.asin(Math.min(1.0, Math.sqrt(a)));
        return EARTH_MEAN_RADIUS_KM * centralAngle;
    }
}
