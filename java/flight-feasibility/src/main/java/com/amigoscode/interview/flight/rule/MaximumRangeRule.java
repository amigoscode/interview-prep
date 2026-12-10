package com.amigoscode.interview.flight.rule;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * Task 2. "Flights with 150 passengers or fewer cannot exceed 12,000 km. Flights with more than 150
 * passengers cannot exceed 8,000 km."
 *
 * <p>Exactly 150 passengers is in the 12,000 km band ("150 or fewer"). "Cannot exceed" allows a
 * distance equal to the limit: only a distance strictly greater breaks the rule.
 */
@Component
@Order(100)
public class MaximumRangeRule implements FeasibilityRule {

    public static final String CODE = "MAX_RANGE_EXCEEDED";

    private final FlightRulesProperties.MaxRange limits;

    public MaximumRangeRule(FlightRulesProperties properties) {
        this.limits = properties.maxRange();
    }

    @Override
    public List<RuleViolation> evaluate(AssessedFlight flight) {
        double maxKm = flight.passengers() <= limits.passengerThreshold()
                ? limits.smallAircraftKm()
                : limits.largeAircraftKm();
        if (flight.distanceKm() > maxKm) {
            return List.of(RuleViolation.of(CODE, flight.distanceKm(), maxKm, flight.passengers()));
        }
        return List.of();
    }
}
