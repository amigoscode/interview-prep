package com.amigoscode.interview.flight.rule;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Task 6. "Flights travelling west must take off before 15:00, and not exceed 3,000 km."
 *
 * <p>Two conditions, so two codes: a flight that is both too late and too far gets both, and the
 * operator sees everything to fix in one go. "Before 15:00" is strict (15:00 itself is too late);
 * "not exceed 3,000 km" allows exactly 3,000. What counts as west is {@code FlightDirection}.
 */
@Component
@Order(300)
public class WestboundRule implements FeasibilityRule {

    public static final String TAKE_OFF_TOO_LATE = "WESTBOUND_TAKE_OFF_TOO_LATE";
    public static final String DISTANCE_EXCEEDED = "WESTBOUND_DISTANCE_EXCEEDED";

    private final FlightRulesProperties.Westbound limits;

    public WestboundRule(FlightRulesProperties properties) {
        this.limits = properties.westbound();
    }

    @Override
    public List<RuleViolation> evaluate(AssessedFlight flight) {
        if (!flight.westbound()) {
            return List.of();
        }
        List<RuleViolation> violations = new ArrayList<>(2);
        if (!flight.takeOffTime().isBefore(limits.takeOffBefore())) {
            violations.add(RuleViolation.of(TAKE_OFF_TOO_LATE, limits.takeOffBefore(), flight.takeOffTime()));
        }
        if (flight.distanceKm() > limits.maxDistanceKm()) {
            violations.add(RuleViolation.of(DISTANCE_EXCEEDED, limits.maxDistanceKm(), flight.distanceKm()));
        }
        return List.copyOf(violations);
    }
}
