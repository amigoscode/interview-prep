package com.amigoscode.interview.flight;

/**
 * A point on the Earth in decimal degrees.
 *
 * <p>The HTTP layer validates the ranges too (Task 8), so a bad request is a {@code 400} with a field
 * name. This check is the last line of defence: a {@code Coordinates} that exists is always valid.
 */
public record Coordinates(double latitude, double longitude) {

    public Coordinates {
        if (!Double.isFinite(latitude) || latitude < -90 || latitude > 90) {
            throw new IllegalArgumentException("latitude must be between -90 and 90, was " + latitude);
        }
        if (!Double.isFinite(longitude) || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("longitude must be between -180 and 180, was " + longitude);
        }
    }

    /** At a pole every longitude is the same point, so "east" and "west" mean nothing there. */
    public boolean isPole() {
        return Math.abs(latitude) == 90;
    }
}
