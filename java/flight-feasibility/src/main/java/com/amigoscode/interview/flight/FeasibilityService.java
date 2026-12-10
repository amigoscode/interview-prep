package com.amigoscode.interview.flight;

import com.amigoscode.interview.flight.rule.AssessedFlight;
import com.amigoscode.interview.flight.rule.FeasibilityRule;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Tasks 3 and 7. Works out the distance once, runs every rule, and collects every violation: no
 * early return, so the operator sees all the problems at once.
 *
 * <p>This class names no concrete rule. Spring injects every {@link FeasibilityRule} bean, sorted by
 * {@code @Order}, so the feedback comes back in the same order on every request.
 */
@Service
public class FeasibilityService {

    private final HaversineDistanceCalculator distanceCalculator;
    private final List<FeasibilityRule> rules;

    public FeasibilityService(HaversineDistanceCalculator distanceCalculator, List<FeasibilityRule> rules) {
        this.distanceCalculator = distanceCalculator;
        this.rules = List.copyOf(rules);
    }

    public FeasibilityAssessment assess(FlightPlan plan) {
        double distanceKm = distanceCalculator.distanceKm(plan.departure(), plan.arrival());
        AssessedFlight flight = AssessedFlight.of(plan, distanceKm);
        return new FeasibilityAssessment(rules.stream()
                .flatMap(rule -> rule.evaluate(flight).stream())
                .toList());
    }
}
