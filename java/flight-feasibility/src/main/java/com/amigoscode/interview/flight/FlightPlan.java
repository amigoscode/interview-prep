package com.amigoscode.interview.flight;

import java.time.LocalTime;
import java.util.Objects;

/**
 * A validated flight plan. Unlike {@link FlightPlanRequest} nothing here is nullable.
 *
 * <p>{@code takeOffTime} is the scheduled take-off as wall-clock time at the departure airport, the
 * way a timetable shows it. The brief gives no date and no zone, and this is the reading that makes
 * "must take off between 06:00 and 14:00" an operational rule (see SOLUTION.md for the
 * alternatives).
 */
public record FlightPlan(
        String flightNumber,
        LocalTime takeOffTime,
        int passengers,
        Coordinates departure,
        Coordinates arrival) {

    public FlightPlan {
        Objects.requireNonNull(flightNumber, "flightNumber");
        Objects.requireNonNull(takeOffTime, "takeOffTime");
        Objects.requireNonNull(departure, "departure");
        Objects.requireNonNull(arrival, "arrival");
        if (flightNumber.isBlank()) {
            throw new IllegalArgumentException("flightNumber must not be blank");
        }
        if (passengers < 1) {
            throw new IllegalArgumentException("passengers must be at least 1, was " + passengers);
        }
    }
}
