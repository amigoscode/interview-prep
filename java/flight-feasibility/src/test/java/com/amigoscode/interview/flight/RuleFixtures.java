package com.amigoscode.interview.flight;

import com.amigoscode.interview.flight.rule.AssessedFlight;

import java.time.LocalTime;

/** Builds an {@link AssessedFlight} with exactly the distance and direction a rule test needs. */
public final class RuleFixtures {

    private RuleFixtures() {
    }

    public static AssessedFlight flight(int passengers, double distanceKm, String takeOffTime, boolean westbound) {
        FlightPlan plan = new FlightPlan("IB2570", LocalTime.parse(takeOffTime), passengers,
                new Coordinates(0, 0), new Coordinates(0, westbound ? -1 : 1));
        return new AssessedFlight(plan, distanceKm, westbound);
    }

    public static AssessedFlight eastbound(int passengers, double distanceKm, String takeOffTime) {
        return flight(passengers, distanceKm, takeOffTime, false);
    }

    public static AssessedFlight westbound(int passengers, double distanceKm, String takeOffTime) {
        return flight(passengers, distanceKm, takeOffTime, true);
    }
}
