package com.amigoscode.interview.flight.rule;

import com.amigoscode.interview.flight.FlightDirection;
import com.amigoscode.interview.flight.FlightPlan;

import java.time.LocalTime;
import java.util.Objects;

/**
 * The flight plan plus the facts derived from it once per request, so no rule recomputes the
 * distance.
 */
public record AssessedFlight(FlightPlan plan, double distanceKm, boolean westbound) {

    public AssessedFlight {
        Objects.requireNonNull(plan, "plan");
        if (!Double.isFinite(distanceKm) || distanceKm < 0) {
            throw new IllegalArgumentException("distanceKm must be a finite, non-negative number, was " + distanceKm);
        }
    }

    public static AssessedFlight of(FlightPlan plan, double distanceKm) {
        return new AssessedFlight(plan, distanceKm, FlightDirection.isWestbound(plan.departure(), plan.arrival()));
    }

    public int passengers() {
        return plan.passengers();
    }

    public LocalTime takeOffTime() {
        return plan.takeOffTime();
    }
}
