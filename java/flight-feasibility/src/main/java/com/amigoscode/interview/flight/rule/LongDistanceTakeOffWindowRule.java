package com.amigoscode.interview.flight.rule;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.util.List;

/**
 * Task 5. "Flights longer than 9,000 km must take off between 06:00 and 14:00."
 *
 * <p>"Longer than" is strict: a flight of exactly 9,000 km is not a long-distance flight. "Between"
 * includes both ends: 06:00 and 14:00 are allowed, 05:59 and 14:01 are not.
 */
@Component
@Order(200)
public class LongDistanceTakeOffWindowRule implements FeasibilityRule {

    public static final String CODE = "LONG_DISTANCE_TAKE_OFF_OUTSIDE_WINDOW";

    private final FlightRulesProperties.LongDistance limits;

    public LongDistanceTakeOffWindowRule(FlightRulesProperties properties) {
        this.limits = properties.longDistance();
    }

    @Override
    public List<RuleViolation> evaluate(AssessedFlight flight) {
        if (flight.distanceKm() <= limits.thresholdKm() || insideWindow(flight.takeOffTime())) {
            return List.of();
        }
        return List.of(RuleViolation.of(CODE, limits.thresholdKm(), limits.earliestTakeOff(),
                limits.latestTakeOff(), flight.distanceKm(), flight.takeOffTime()));
    }

    private boolean insideWindow(LocalTime time) {
        return !time.isBefore(limits.earliestTakeOff()) && !time.isAfter(limits.latestTakeOff());
    }
}
